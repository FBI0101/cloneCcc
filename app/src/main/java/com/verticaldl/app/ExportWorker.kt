package com.verticaldl.app

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Resultado da exportação executada pelo foreground service, independente da tela. */
data class ExportResult(val uri: Uri, val mime: String, val title: String)

object ExportWorker {
    suspend fun run(
        context: Context,
        request: Intent,
        onProgress: (Float) -> Unit,
        onStatus: (String) -> Unit,
    ): ExportResult {
        var backgroundBitmap: android.graphics.Bitmap? = null
        var backgroundFile: File? = null
        try {
            val input = File(request.getStringExtra(ExportActivity.EXTRA_INPUT).orEmpty())
            check(input.isFile) { "O vídeo original não foi encontrado." }
            val format = runCatching {
                OutputFormat.valueOf(request.getStringExtra(ExportActivity.EXTRA_OUTPUT_FORMAT).orEmpty())
            }.getOrDefault(OutputFormat.VERTICAL_9_16)
            val backgroundMode = runCatching {
                Fundo.valueOf(request.getStringExtra(ExportActivity.EXTRA_BACKGROUND_MODE).orEmpty())
            }.getOrDefault(Fundo.COR)
            val crop = RectF(
                request.getFloatExtra(ExportActivity.EXTRA_CROP_LEFT, 0f),
                request.getFloatExtra(ExportActivity.EXTRA_CROP_TOP, 0f),
                request.getFloatExtra(ExportActivity.EXTRA_CROP_RIGHT, 1f),
                request.getFloatExtra(ExportActivity.EXTRA_CROP_BOTTOM, 1f),
            )
            val sharpness = request.getFloatExtra(ExportActivity.EXTRA_SHARPNESS, 0f).coerceIn(0f, 1f)
            val brightness = request.getFloatExtra(ExportActivity.EXTRA_BRIGHTNESS, 0f).coerceIn(-0.25f, 0.25f)
            val contrast = request.getFloatExtra(ExportActivity.EXTRA_CONTRAST, 1f).coerceIn(0.5f, 1.5f)
            val saturation = request.getFloatExtra(ExportActivity.EXTRA_SATURATION, 1f).coerceIn(0f, 2f)
            val volume = request.getFloatExtra(ExportActivity.EXTRA_VOLUME, 1f).coerceIn(0f, 2f)
            val noiseReduction = request.getFloatExtra(ExportActivity.EXTRA_NOISE_REDUCTION, 0f).coerceIn(0f, 30f)
            val trimStart = request.getLongExtra(ExportActivity.EXTRA_TRIM_START, 0L).coerceAtLeast(0L)
            val trimEnd = request.getLongExtra(ExportActivity.EXTRA_TRIM_END, 0L).coerceAtLeast(0L)
            val preset = runCatching { Preset.valueOf(request.getStringExtra(ExportActivity.EXTRA_PRESET).orEmpty()) }
                .getOrDefault(Preset.ORIGINAL)
            val resolution = runCatching { OutputResolution.valueOf(request.getStringExtra(ExportActivity.EXTRA_RESOLUTION).orEmpty()) }
                .getOrDefault(OutputResolution.RAPIDA_720)
            val color = request.getIntExtra(ExportActivity.EXTRA_BACKGROUND_COLOR, android.graphics.Color.BLACK)
            val bgPath = request.getStringExtra(ExportActivity.EXTRA_BACKGROUND_PATH).orEmpty()
            backgroundFile = File(bgPath).takeIf { it.isFile }

            if (backgroundMode == Fundo.IMAGEM) {
                checkNotNull(backgroundFile) { "A foto de fundo não foi encontrada." }
                backgroundBitmap = withContext(Dispatchers.IO) {
                    BitmapFactory.decodeFile(backgroundFile.absolutePath)
                } ?: error("Não consegui abrir a foto de fundo.")
            }

            onStatus("Lendo o vídeo…")
            val info = Engine.readInfo(input)
            val frame = info.frames.firstOrNull() ?: error("Não consegui ler o vídeo.")
            val srcWidth = frame.width
            val srcHeight = frame.height
            info.frames.forEach { it.recycle() }

            val titleText = request.getStringExtra(ExportActivity.EXTRA_TITLE).orEmpty()
            val titleColor = runCatching {
                CorTitulo.valueOf(request.getStringExtra(ExportActivity.EXTRA_TITLE_COLOR).orEmpty())
            }.getOrDefault(CorTitulo.BRANCO)
            val title = TitleConfig(
                show = titleText.isNotBlank(),
                text = titleText,
                size = request.getFloatExtra(ExportActivity.EXTRA_TITLE_SIZE, 64f),
                fonte = TitleFont.fromName(request.getStringExtra(ExportActivity.EXTRA_TITLE_FONT)),
                posY = request.getFloatExtra(ExportActivity.EXTRA_TITLE_Y, 0.06f).coerceIn(0f, 1f),
                posX = request.getFloatExtra(ExportActivity.EXTRA_TITLE_X, 0.5f).coerceIn(0f, 1f),
                cor = titleColor,
                customColor = request.getIntExtra(ExportActivity.EXTRA_TEXT_COLOR, titleColor.texto),
            )
            val config = LayoutConfig(
                fundo = backgroundMode,
                cor = color,
                imagem = backgroundBitmap,
                formato = format,
                resolution = resolution,
            )
            val segmentText = request.getStringExtra(ExportActivity.EXTRA_TIMELINE_SEGMENTS).orEmpty()
            val segments = segmentText.split(';').mapNotNullIndexed { index, value ->
                val bounds = value.split(':')
                val start = bounds.getOrNull(0)?.toLongOrNull() ?: return@mapNotNullIndexed null
                val end = bounds.getOrNull(1)?.toLongOrNull() ?: return@mapNotNullIndexed null
                if (end <= start) null else TimelineSegment(
                    id = index.toLong() + 1L,
                    startMs = start,
                    endMs = end,
                    transitionAfter = SegmentTransition.fromName(bounds.getOrNull(2)),
                    transitionDurationMs = bounds.getOrNull(3)?.toLongOrNull()?.coerceIn(200L, 1200L) ?: 450L,
                )
            }.takeIf { it.size > 1 }
            val effects = Ajustes(
                preset = preset,
                brilho = brightness,
                contraste = contrast,
                saturacao = saturation,
                nitidez = sharpness,
                volume = volume,
                reducaoRuidoDb = noiseReduction,
                inicioMs = if (segments == null) trimStart else 0L,
                fimMs = if (segments == null) trimEnd else 0L,
                crop = crop,
            )
            val (croppedWidth, croppedHeight) = Effects.croppedSize(srcWidth, srcHeight, effects)
            onStatus("Exportando em ${resolution.label} · ${format.label}…")
            val outputDir = File(context.filesDir, "VerticalDL/exports/${System.currentTimeMillis()}").apply { mkdirs() }
            val shelfTitle = titleText.ifBlank { input.nameWithoutExtension }
            File(outputDir, "video.title").writeText(shelfTitle.take(180))
            val output = Engine.applyLayout(
                ctx = context.applicationContext,
                input = input,
                srcW = croppedWidth,
                srcH = croppedHeight,
                durationMs = info.durationMs,
                cfg = config,
                title = title,
                fx = effects,
                hasAudio = info.hasAudio,
                onProgress = onProgress,
                outputDir = outputDir,
                timelineSegments = segments,
            )
            outputDir.listFiles().orEmpty().filter { it != output.file && it.name != "video.title" }.forEach { it.delete() }
            onStatus("Salvando na galeria…")
            val uri = withContext(Dispatchers.IO) { Engine.saveToGallery(context.applicationContext, output.file) }
            return ExportResult(uri, Engine.mimeOf(output.file), shelfTitle)
        } finally {
            backgroundBitmap?.recycle()
            backgroundFile?.delete()
        }
    }

    private inline fun <T, R : Any> Iterable<T>.mapNotNullIndexed(transform: (Int, T) -> R?): List<R> =
        mapIndexedNotNull(transform)
}
