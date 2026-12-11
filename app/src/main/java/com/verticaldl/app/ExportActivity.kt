package com.verticaldl.app

import android.graphics.BitmapFactory
import android.graphics.RectF
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Página de progresso e cancelamento da exportação de vídeo. */
class ExportActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INPUT = "export_input"
        const val EXTRA_TITLE = "export_title"
        const val EXTRA_TITLE_SIZE = "export_title_size"
        const val EXTRA_TITLE_COLOR = "export_title_color"
        const val EXTRA_TITLE_X = "export_title_x"
        const val EXTRA_TITLE_Y = "export_title_y"
        const val EXTRA_OUTPUT_FORMAT = "export_output_format"
        const val EXTRA_CROP_LEFT = "export_crop_left"
        const val EXTRA_CROP_TOP = "export_crop_top"
        const val EXTRA_CROP_RIGHT = "export_crop_right"
        const val EXTRA_CROP_BOTTOM = "export_crop_bottom"
        const val EXTRA_SHARPNESS = "export_sharpness"
        const val EXTRA_BACKGROUND_MODE = "export_background_mode"
        const val EXTRA_BACKGROUND_COLOR = "export_background_color"
        const val EXTRA_BACKGROUND_PATH = "export_background_path"
        const val EXTRA_BRIGHTNESS = "export_brightness"
        const val EXTRA_CONTRAST = "export_contrast"
        const val EXTRA_SATURATION = "export_saturation"
        const val EXTRA_PRESET = "export_preset"
        const val EXTRA_TEXT_COLOR = "export_custom_text_color"
        const val EXTRA_RESOLUTION = "export_resolution"
    }

    private lateinit var txtStatus: TextView
    private lateinit var txtPercent: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var btnCancel: MaterialButton
    private var exportRunning = true
    private var userCancelled = false
    private var backgroundBitmap: android.graphics.Bitmap? = null
    private var backgroundFile: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_export)

        txtStatus = findViewById(R.id.txtExportStatus)
        txtPercent = findViewById(R.id.txtExportPercent)
        progress = findViewById(R.id.progressExportPage)
        btnCancel = findViewById(R.id.btnCancelarExportacao)
        FFmpegRunner.resetCancellation()
        btnCancel.setOnClickListener { cancelarExportacao() }

        lifecycleScope.launch { runExport() }
    }

    private suspend fun runExport() {
        try {
            val input = File(intent.getStringExtra(EXTRA_INPUT).orEmpty())
            check(input.isFile) { "O vídeo original não foi encontrado." }
            val format = runCatching {
                OutputFormat.valueOf(intent.getStringExtra(EXTRA_OUTPUT_FORMAT).orEmpty())
            }.getOrDefault(OutputFormat.VERTICAL_9_16)
            val backgroundMode = runCatching {
                Fundo.valueOf(intent.getStringExtra(EXTRA_BACKGROUND_MODE).orEmpty())
            }.getOrDefault(Fundo.COR)
            val crop = RectF(
                intent.getFloatExtra(EXTRA_CROP_LEFT, 0f),
                intent.getFloatExtra(EXTRA_CROP_TOP, 0f),
                intent.getFloatExtra(EXTRA_CROP_RIGHT, 1f),
                intent.getFloatExtra(EXTRA_CROP_BOTTOM, 1f),
            )
            val sharpness = intent.getFloatExtra(EXTRA_SHARPNESS, 0f).coerceIn(0f, 1f)
            val brightness = intent.getFloatExtra(EXTRA_BRIGHTNESS, 0f).coerceIn(-0.25f, 0.25f)
            val contrast = intent.getFloatExtra(EXTRA_CONTRAST, 1f).coerceIn(0.5f, 1.5f)
            val saturation = intent.getFloatExtra(EXTRA_SATURATION, 1f).coerceIn(0f, 2f)
            val preset = runCatching { Preset.valueOf(intent.getStringExtra(EXTRA_PRESET).orEmpty()) }.getOrDefault(Preset.ORIGINAL)
            val resolution = runCatching { OutputResolution.valueOf(intent.getStringExtra(EXTRA_RESOLUTION).orEmpty()) }.getOrDefault(OutputResolution.RAPIDA_720)
            val color = intent.getIntExtra(EXTRA_BACKGROUND_COLOR, android.graphics.Color.BLACK)
            val bgPath = intent.getStringExtra(EXTRA_BACKGROUND_PATH).orEmpty()

            if (backgroundMode == Fundo.IMAGEM) {
                backgroundFile = File(bgPath).takeIf { it.isFile }
                    ?: error("A foto de fundo não foi encontrada.")
                backgroundBitmap = withContext(Dispatchers.IO) {
                    BitmapFactory.decodeFile(backgroundFile!!.absolutePath)
                } ?: error("Não consegui abrir a foto de fundo.")
            }

            txtStatus.text = "Lendo o vídeo…"
            val info = Engine.readInfo(input)
            val frame = info.frames.firstOrNull() ?: error("Não consegui ler o vídeo.")
            val srcWidth = frame.width
            val srcHeight = frame.height
            info.frames.forEach { it.recycle() }
            if (userCancelled) throw CancellationException("Exportação cancelada")

            val effects = Ajustes(preset = preset, brilho = brightness, contraste = contrast, saturacao = saturation, nitidez = sharpness, crop = crop)
            val (croppedWidth, croppedHeight) = Effects.croppedSize(srcWidth, srcHeight, effects)
            val titleColor = runCatching {
                CorTitulo.valueOf(intent.getStringExtra(EXTRA_TITLE_COLOR).orEmpty())
            }.getOrDefault(CorTitulo.BRANCO)
            val titleText = intent.getStringExtra(EXTRA_TITLE).orEmpty()
            val title = TitleConfig(
                show = titleText.isNotBlank(),
                text = titleText,
                size = intent.getFloatExtra(EXTRA_TITLE_SIZE, 64f),
                posY = intent.getFloatExtra(EXTRA_TITLE_Y, 0.06f).coerceIn(0f, 1f),
                posX = intent.getFloatExtra(EXTRA_TITLE_X, 0.5f).coerceIn(0f, 1f),
                cor = titleColor,
                customColor = intent.getIntExtra(EXTRA_TEXT_COLOR, titleColor.texto),
            )
            val config = LayoutConfig(
                fundo = backgroundMode,
                cor = color,
                imagem = backgroundBitmap,
                formato = format,
                resolution = resolution,
            )

            txtStatus.text = "Exportando em ${resolution.label} · ${format.label}…"
            progress.isIndeterminate = false
            progress.setProgressCompat(0, false)
            val outputDir = File(filesDir, "VerticalDL/exports/${System.currentTimeMillis()}").apply { mkdirs() }
            val shelfTitle = titleText.ifBlank { input.nameWithoutExtension }
            File(outputDir, "video.title").writeText(shelfTitle.take(180))
            val output = Engine.applyLayout(
                ctx = applicationContext,
                input = input,
                srcW = croppedWidth,
                srcH = croppedHeight,
                durationMs = info.durationMs,
                cfg = config,
                title = title,
                fx = effects,
                hasAudio = info.hasAudio,
                onProgress = { value ->
                    runOnUiThread {
                        progress.setProgressCompat(value.toInt().coerceIn(0, 100), true)
                        txtPercent.text = "${value.toInt().coerceIn(0, 100)}%"
                        if (!userCancelled) txtStatus.text = "Exportando em ${resolution.label} · ${format.label}…"
                    }
                },
                outputDir = outputDir,
            )
            outputDir.listFiles().orEmpty().filter { it != output.file && it.name != "video.title" }.forEach { it.delete() }
            if (userCancelled) throw CancellationException("Exportação cancelada")

            btnCancel.isEnabled = false
            txtStatus.text = "Salvando na galeria…"
            withContext(Dispatchers.IO) {
                Engine.saveToGallery(applicationContext, output.file)
            }
            progress.setProgressCompat(100, true)
            txtPercent.text = "100%"
            txtStatus.text = "Exportação concluída. Vídeo salvo na galeria."
            btnCancel.text = "Concluir"
            btnCancel.isEnabled = true
            btnCancel.setOnClickListener { finish() }
        } catch (e: CancellationException) {
            txtStatus.text = "Exportação cancelada."
            txtPercent.text = "Cancelado"
            btnCancel.text = "Voltar ao editor"
            btnCancel.isEnabled = true
            btnCancel.setOnClickListener { finish() }
        } catch (e: Exception) {
            txtStatus.text = "Falha na exportação: ${Engine.friendlyError(e).take(240)}"
            txtPercent.text = "Falhou"
            btnCancel.text = "Voltar ao editor"
            btnCancel.isEnabled = true
            btnCancel.setOnClickListener { finish() }
        } finally {
            exportRunning = false
            backgroundBitmap?.recycle()
            backgroundBitmap = null
            backgroundFile?.delete()
            backgroundFile = null
        }
    }

    private fun cancelarExportacao() {
        if (!exportRunning) {
            finish()
            return
        }
        if (userCancelled) return
        userCancelled = true
        btnCancel.isEnabled = false
        btnCancel.text = "Cancelando…"
        txtStatus.text = "Interrompendo a exportação…"
        FFmpegRunner.cancelCurrent()
    }

    override fun onDestroy() {
        if (exportRunning) {
            userCancelled = true
            FFmpegRunner.cancelCurrent()
        }
        backgroundBitmap?.recycle()
        super.onDestroy()
    }
}
