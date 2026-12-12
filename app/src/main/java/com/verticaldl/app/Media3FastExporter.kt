package com.verticaldl.app

import android.content.Context
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Crop
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Caminho acelerado para exportações básicas. O Transformer aplica crop e título
 * na GPU e usa os encoders MediaCodec disponíveis no aparelho. Recursos não
 * suportados neste caminho continuam sendo renderizados pela engine FFmpeg.
 */
@OptIn(UnstableApi::class)
object Media3FastExporter {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var activeTransformer: Transformer? = null

    @Volatile
    private var cancelRequested = false

    fun resetCancellation() {
        cancelRequested = false
        activeTransformer = null
    }

    fun cancelCurrent() {
        cancelRequested = true
        mainHandler.post { runCatching { activeTransformer?.cancel() } }
    }

    fun canHandle(
        cfg: LayoutConfig,
        fx: Ajustes,
        previewMode: Boolean,
        timelineSegments: List<TimelineSegment>?,
    ): Boolean {
        // O Transformer aplica o texto em bitmap; efeitos FFmpeg e fundos que
        // exigem composição de camadas continuam no caminho completo da engine.
        return !previewMode && timelineSegments == null &&
            cfg.fundo == Fundo.COR && cfg.cor == Color.BLACK &&
            !fx.temCor && fx.nitidez <= 0.01f && fx.velocidade == 1f && fx.volume == 1f && fx.reducaoRuidoDb <= 0.1f &&
            !fx.espelhar && fx.transicaoEntradaMs == 0L && fx.transicaoSaidaMs == 0L
    }

    suspend fun export(
        context: Context,
        input: File,
        output: File,
        durationMs: Long,
        outputWidth: Int,
        outputHeight: Int,
        fx: Ajustes,
        title: TitleConfig,
        onProgress: (Float) -> Unit,
    ) {
        if (cancelRequested) throw CancellationException("Exportação cancelada")
        output.parentFile?.mkdirs()
        val titleBitmap = TitleRenderer.render(title, outputWidth, context)
        try {
            val videoEffects = mutableListOf<androidx.media3.common.Effect>()
            if (fx.temCrop) {
                val crop = RectF(fx.crop)
                videoEffects += Crop(
                    crop.left * 2f - 1f,
                    crop.right * 2f - 1f,
                    1f - crop.bottom * 2f,
                    1f - crop.top * 2f,
                )
            }
            videoEffects += Presentation.createForWidthAndHeight(
                outputWidth,
                outputHeight,
                Presentation.LAYOUT_SCALE_TO_FIT,
            )
            if (titleBitmap != null) {
                val titleY = TitleRenderer.y(titleBitmap.height, title.posY, outputHeight)
                val settings = OverlaySettings.Builder()
                    .setScale(1f, (titleBitmap.height.toFloat() / outputHeight).coerceIn(0.001f, 1f))
                    .setOverlayFrameAnchor(0f, 1f)
                    .setBackgroundFrameAnchor(0f, 1f - 2f * titleY / outputHeight)
                    .build()
                videoEffects += OverlayEffect(
                    com.google.common.collect.ImmutableList.of(
                        BitmapOverlay.createStaticBitmapOverlay(titleBitmap, settings),
                    ),
                )
            }

            val item = MediaItem.Builder()
                .setUri(Uri.fromFile(input))
                .apply {
                    val endMs = if (fx.fimMs <= 0L || fx.fimMs > durationMs) durationMs else fx.fimMs
                    if (fx.inicioMs > 0L || endMs < durationMs - 50L) {
                        setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(fx.inicioMs.coerceAtLeast(0L))
                                .setEndPositionMs(endMs)
                                .build(),
                        )
                    }
                }
                .build()
            val editedItem = EditedMediaItem.Builder(item)
                .setEffects(Effects(emptyList(), videoEffects))
                .build()

            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    if (cancelRequested) {
                        continuation.resumeWithException(CancellationException("Exportação cancelada"))
                        return@suspendCancellableCoroutine
                    }
                    var progressRunnable: Runnable? = null
                    lateinit var transformer: Transformer
                    val listener = object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            progressRunnable?.let(mainHandler::removeCallbacks)
                            if (activeTransformer === transformer) activeTransformer = null
                            if (cancelRequested) {
                                if (continuation.isActive) continuation.resumeWithException(CancellationException("Exportação cancelada"))
                            } else if (continuation.isActive) {
                                onProgress(100f)
                                continuation.resume(Unit)
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            progressRunnable?.let(mainHandler::removeCallbacks)
                            if (activeTransformer === transformer) activeTransformer = null
                            if (continuation.isActive) {
                                val error = if (cancelRequested) CancellationException("Exportação cancelada") else exportException
                                continuation.resumeWithException(error)
                            }
                        }
                    }
                    transformer = try {
                        Transformer.Builder(context)
                            .setVideoMimeType(MimeTypes.VIDEO_H264)
                            .addListener(listener)
                            .build()
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                        return@suspendCancellableCoroutine
                    }
                    activeTransformer = transformer
                    continuation.invokeOnCancellation {
                        mainHandler.post { runCatching { transformer.cancel() } }
                    }
                    val holder = ProgressHolder()
                    progressRunnable = object : Runnable {
                        override fun run() {
                            if (!continuation.isActive) return
                            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                                onProgress(holder.progress.toFloat())
                            }
                            mainHandler.postDelayed(this, 300L)
                        }
                    }.also { mainHandler.post(it) }
                    try {
                        transformer.start(editedItem, output.absolutePath)
                    } catch (error: Exception) {
                        progressRunnable?.let(mainHandler::removeCallbacks)
                        if (activeTransformer === transformer) activeTransformer = null
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            }
        } finally {
            titleBitmap?.takeIf { !it.isRecycled }?.recycle()
        }
    }
}
