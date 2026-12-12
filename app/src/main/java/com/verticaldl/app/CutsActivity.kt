package com.verticaldl.app

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import java.io.File

/** Cria vários clipes localmente, dividindo o vídeo em intervalos de duração escolhida. */
class CutsActivity : AppCompatActivity() {
    private lateinit var editUrl: TextInputEditText
    private lateinit var editTitle: TextInputEditText
    private lateinit var durationSpinner: Spinner
    private lateinit var templateSpinner: Spinner
    private lateinit var progress: LinearProgressIndicator
    private lateinit var statusText: TextView
    private lateinit var createButton: MaterialButton
    private lateinit var cloudWhisperButton: MaterialButton
    private lateinit var useWhisperCheckBox: com.google.android.material.checkbox.MaterialCheckBox
    private lateinit var whisperModelButton: MaterialButton
    private lateinit var templates: List<EditorTemplate>

    private val durationsSeconds = listOf(15, 30, 45, 50, 60, 90, 120)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cuts)

        editUrl = findViewById(R.id.cutsUrl)
        editTitle = findViewById(R.id.cutsTitle)
        durationSpinner = findViewById(R.id.cutsDuration)
        templateSpinner = findViewById(R.id.cutsTemplate)
        progress = findViewById(R.id.cutsProgress)
        statusText = findViewById(R.id.cutsStatus)
        createButton = findViewById(R.id.btnCreateCuts)
        cloudWhisperButton = findViewById(R.id.btnCloudWhisper)
        useWhisperCheckBox = findViewById(R.id.cutsUseWhisper)
        whisperModelButton = findViewById(R.id.btnWhisperModel)
        updateWhisperModelButton()

        durationSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            durationsSeconds.map { "$it segundos por vídeo" },
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        durationSpinner.setSelection(1)

        templates = EditorTemplateStore.list(this)
        val templateLabels = listOf("Sem template") + templates.map { it.name }
        templateSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            templateLabels,
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        findViewById<MaterialButton>(R.id.btnPasteCuts).setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            val value = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            val url = extractYoutubeUrl(value)
            if (url == null) toast("Copie um link compatível antes de colar") else editUrl.setText(url)
        }
        createButton.setOnClickListener { createCuts() }
        cloudWhisperButton.setOnClickListener { startCloudWhisper() }
        whisperModelButton.setOnClickListener { onWhisperModelButtonClicked() }
        findViewById<MaterialButton>(R.id.btnBackCuts).setOnClickListener { finish() }
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNavigationCuts)
            .setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.nav_home, R.id.nav_download -> {
                        startActivity(Intent(this, MainActivity::class.java).apply {
                            putExtra(MainActivity.EXTRA_FOCUS_DOWNLOAD, item.itemId == R.id.nav_download)
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        })
                        finish()
                        true
                    }
                    R.id.nav_cuts -> true
                    R.id.nav_settings -> {
                        showSettings()
                        true
                    }
                    else -> false
                }
            }
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNavigationCuts)
            .selectedItemId = R.id.nav_cuts
    }

    private fun startCloudWhisper() {
        val token = CloudWhisperTokenStore.read(this)
        if (token.isNullOrBlank()) {
            promptCloudToken { confirmCloudTransfer(it) }
        } else {
            confirmCloudTransfer(token)
        }
    }

    private fun promptCloudToken(onReady: (String) -> Unit) {
        val tokenInput = TextInputEditText(this).apply {
            hint = "github_pat_…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            maxLines = 1
        }
        AlertDialog.Builder(this)
            .setTitle("Token GitHub dedicado")
            .setMessage(
                "Crie um fine-grained token limitado ao repositório FBI0101/cloneCcc com Contents: Read and write. " +
                    "O token será cifrado neste aparelho pelo Android Keystore e não será embutido no APK."
            )
            .setView(tokenInput)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar e continuar") { _, _ ->
                val value = tokenInput.text?.toString()?.trim().orEmpty()
                if (value.isBlank()) {
                    toast("Cole o token dedicado do GitHub")
                } else {
                    runCatching { CloudWhisperTokenStore.save(this, value) }
                        .onSuccess { confirmCloudTransfer(value) }
                        .onFailure { toast("Não foi possível proteger o token neste aparelho") }
                }
            }
            .show()
    }

    private fun confirmCloudTransfer(token: String) {
        AlertDialog.Builder(this)
            .setTitle("Enviar áudio temporário ao GitHub?")
            .setMessage(
                "O VerticalDL baixará o vídeo neste aparelho e enviará somente o áudio AAC compactado (até 30 min/20 MB) " +
                    "para uma branch temporária pública. O Actions tentará apagar essa branch ao terminar; qualquer pessoa " +
                    "poderá acessar o áudio enquanto a branch existir. Transcrição e sugestões ficam públicas por 7 dias."
            )
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Trocar token") { _, _ -> promptCloudToken { confirmCloudTransfer(it) } }
            .setPositiveButton("Baixar e enviar") { _, _ -> runCloudWhisper(token) }
            .show()
    }

    private fun runCloudWhisper(token: String) {
        val url = extractYoutubeUrl(editUrl.text?.toString().orEmpty())
            ?: return toast("Cole um link válido do YouTube")
        val clipSeconds = durationSpinner.selectedItemPosition.takeIf { it in durationsSeconds.indices }
            ?.let { durationsSeconds[it] } ?: 30
        setBusy(true)
        lifecycleScope.launch {
            var audioFile: File? = null
            try {
                statusText.text = "Baixando o vídeo neste aparelho…"
                val download = Engine.download(applicationContext, url) { value ->
                    runOnUiThread {
                        progress.isIndeterminate = false
                        progress.setProgressCompat((value * 0.25f).toInt().coerceIn(0, 25), true)
                        statusText.text = "Baixando vídeo… ${value.toInt()}%"
                    }
                }
                val info = Engine.readInfo(download.file)
                check(info.hasAudio) { "O vídeo não contém faixa de áudio." }
                check(info.durationMs in 1..1_800_000L) { "Para este teste, o vídeo precisa ter até 30 minutos." }

                val compressedAudio = File(cacheDir, "cloud-whisper-${System.currentTimeMillis()}.m4a")
                audioFile = compressedAudio
                statusText.text = "Extraindo e compactando somente o áudio…"
                FFmpegRunner.resetCancellation()
                withContext(Dispatchers.IO) {
                    runInterruptible {
                        FFmpegRunner.run(
                            applicationContext,
                            listOf(
                                "-i", download.file.absolutePath,
                                "-vn", "-ac", "1", "-ar", "16000",
                                "-c:a", "aac", "-b:a", "48k", "-movflags", "+faststart",
                                compressedAudio.absolutePath,
                            ),
                            info.durationMs,
                        ) { value ->
                            runOnUiThread {
                                progress.isIndeterminate = false
                                progress.setProgressCompat((25 + value * 0.25f).toInt().coerceIn(25, 50), true)
                                statusText.text = "Compactando áudio… ${value.toInt()}%"
                            }
                        }
                    }
                }
                check(compressedAudio.length() in 1..20_000_000L) {
                    "O áudio compactado excedeu 20 MB; tente um vídeo mais curto."
                }

                val submission = GitHubCloudWhisperClient.submit(token, compressedAudio, clipSeconds) { stage ->
                    runOnUiThread {
                        progress.isIndeterminate = false
                        progress.setProgressCompat(65, true)
                        statusText.text = stage
                    }
                }
                progress.setProgressCompat(100, true)
                statusText.text = "Whisper iniciado no GitHub. ID do teste: ${submission.jobId}."
                AlertDialog.Builder(this@CutsActivity)
                    .setTitle("Teste Whisper enviado")
                    .setMessage(
                        "O runner do GitHub vai transcrever o áudio e gerar sugestões de cortes de $clipSeconds segundos. " +
                            "Abra GitHub Actions para acompanhar a execução e baixar o resultado público. ID: ${submission.jobId}."
                    )
                    .setNegativeButton("Fechar", null)
                    .setPositiveButton("Abrir GitHub Actions") { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(submission.actionsUrl)))
                    }
                    .show()
            } catch (cancelled: CancellationException) {
                FFmpegRunner.cancelCurrent()
                statusText.text = "Envio para Whisper cancelado."
            } catch (error: Exception) {
                val detail = (error.message ?: error.toString()).trim().take(260)
                statusText.text = "Falha no teste do GitHub: $detail"
                toast("Não foi possível iniciar Whisper no GitHub")
            } finally {
                FFmpegRunner.resetCancellation()
                withContext(Dispatchers.IO) { audioFile?.delete() }
                setBusy(false)
            }
        }
    }

    private fun createCuts() {
        val url = extractYoutubeUrl(editUrl.text?.toString().orEmpty())
            ?: return toast("Cole um link válido do YouTube")
        val useWhisper = useWhisperCheckBox.isChecked
        val seconds = durationSpinner.selectedItemPosition.takeIf { it in durationsSeconds.indices }
            ?.let { durationsSeconds[it] } ?: 30
        val template = templates.getOrNull(templateSpinner.selectedItemPosition - 1)

        if (useWhisper && !WhisperModelStore.hasModel(this)) {
            AlertDialog.Builder(this)
                .setTitle("Baixar modelo local")
                .setMessage("O modelo Whisper base tem aproximadamente 142 MiB. O download é gratuito; depois, a análise de áudio acontece neste aparelho. Quer baixá-lo agora?")
                .setNegativeButton("Agora não", null)
                .setPositiveButton("Baixar modelo") { _, _ -> downloadWhisperModel() }
                .show()
            return
        }

        setBusy(true)
        lifecycleScope.launch {
            var batchDir: File? = null
            var background: android.graphics.Bitmap? = null
            try {
                statusText.text = "Baixando o vídeo para este aparelho…"
                val download = Engine.download(applicationContext, url) { value ->
                    runOnUiThread {
                        progress.isIndeterminate = false
                        progress.setProgressCompat((value * 0.25f).toInt().coerceIn(0, 25), true)
                        statusText.text = "Baixando vídeo… ${value.toInt()}%"
                    }
                }
                statusText.text = "Lendo duração e preparando os cortes…"
                val info = Engine.readInfo(download.file)
                val frame = info.frames.getOrNull(info.frames.size / 2) ?: info.frames.firstOrNull()
                    ?: error("Não consegui ler o vídeo.")
                val chunkMs = seconds * 1000L
                val fixedParts = generateSequence(0L) { previous -> previous + chunkMs }
                    .mapNotNull { start ->
                        if (start >= info.durationMs) null
                        else (start to minOf(start + chunkMs, info.durationMs)).takeIf { it.second - it.first >= 1000L }
                    }
                    .take(61)
                    .toList()
                if (fixedParts.isEmpty()) error("O vídeo não tem duração suficiente para criar cortes.")
                if (fixedParts.size > 60) error("Este vídeo geraria mais de 60 clipes. Escolha uma duração maior por clipe.")

                var parts = fixedParts
                var usedWhisperSuggestions = false
                if (useWhisper) {
                    statusText.text = "Analisando fala localmente; o áudio não sai do celular…"
                    var aiSuggestions: List<SuggestedCut> = emptyList()
                    val choice: CutChoice = try {
                        val transcript = LocalWhisperTranscriber.transcribe(
                            applicationContext,
                            download.file,
                            info.durationMs,
                        ) { stage, percent ->
                            runOnUiThread {
                                progress.isIndeterminate = false
                                progress.setProgressCompat((25 + percent * 0.15f).toInt().coerceIn(25, 40), true)
                                statusText.text = stage
                            }
                        }
                        aiSuggestions = LocalCutSuggestions.suggest(info.durationMs, chunkMs, transcript)
                        if (aiSuggestions.isEmpty()) {
                            showAnalysisFallbackDialog("Não encontrei fala suficiente para sugerir cortes.")
                        } else {
                            showSuggestionsDialog(aiSuggestions, fixedParts.size)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        showAnalysisFallbackDialog("A análise local não terminou: ${Engine.friendlyError(error).take(180)}")
                    }
                    when (choice) {
                        CutChoice.SUGGESTED -> {
                            // A sugestão mantém a ordem cronológica e não sobrepõe os trechos.
                            if (aiSuggestions.isNotEmpty()) {
                                parts = aiSuggestions.map { it.startMs to it.endMs }
                                usedWhisperSuggestions = true
                            }
                        }
                        CutChoice.REGULAR -> parts = fixedParts
                        CutChoice.CANCEL -> return@launch
                    }
                }

                val config = template?.let { buildTemplateConfig(it, frame.width, frame.height) }
                if (template != null && template.backgroundMode == Fundo.IMAGEM.name) {
                    val photo = EditorTemplateStore.photoFile(this@CutsActivity, template)
                    if (photo != null && config != null) {
                        background = withContext(Dispatchers.IO) {
                            VideoLayout.loadCoverImage(photo, config.formato.width, config.formato.height)
                        }
                    }
                }
                val layout = (config ?: LayoutConfig()).copy(imagem = background)
                val effects = template?.let { buildTemplateEffects(it, frame.width, frame.height) } ?: Ajustes()
                val titleBase = editTitle.text?.toString()?.trim().orEmpty().ifBlank {
                    download.title.trim().ifBlank { "Vídeo" }
                }
                val batchId = System.currentTimeMillis()
                batchDir = File(cacheDir, "cuts-$batchId")
                val total = parts.size
                val renderBase = if (usedWhisperSuggestions) 40 else 25
                parts.forEachIndexed { index, range ->
                    val partNumber = index + 1
                    val partTitle = "$titleBase · Parte $partNumber"
                    val title = TitleConfig(
                        show = true,
                        text = partTitle,
                        size = template?.titleSize ?: 64f,
                        posX = template?.titlePosX ?: 0.5f,
                        posY = template?.titlePosY ?: 0.06f,
                        customColor = template?.textColor ?: Color.WHITE,
                        fonte = template?.let { TitleFont.fromName(it.titleFont) } ?: TitleFont.PADRAO,
                    )
                    val clipFx = effects.copy(inicioMs = range.first, fimMs = range.second)
                    val partDir = File(batchDir, "parte-${partNumber.toString().padStart(2, '0')}")
                    val rendered = Engine.applyLayout(
                        ctx = applicationContext,
                        input = download.file,
                        srcW = frame.width,
                        srcH = frame.height,
                        durationMs = info.durationMs,
                        cfg = layout,
                        title = title,
                        fx = clipFx,
                        hasAudio = info.hasAudio,
                        onProgress = { value ->
                            val overall = renderBase + (((index + value / 100f) / total) * (100 - renderBase)).toInt()
                            runOnUiThread {
                                progress.isIndeterminate = false
                                progress.setProgressCompat(overall.coerceIn(0, 100), true)
                                statusText.text = "Gerando clipe $partNumber de $total… ${value.toInt()}%"
                            }
                        },
                        outputDir = partDir,
                    )
                    statusText.text = "Salvando clipe $partNumber de $total na galeria…"
                    withContext(Dispatchers.IO) {
                        Engine.saveToGallery(applicationContext, rendered.file, partTitle)
                        partDir.deleteRecursively()
                    }
                }
                statusText.text = "$total vídeos criados e salvos na galeria${if (usedWhisperSuggestions) " com sugestões locais" else ""}. Os títulos incluem o nome do vídeo e o número de cada parte."
                progress.setProgressCompat(100, true)
            } catch (cancelled: CancellationException) {
                statusText.text = "Operação cancelada."
            } catch (e: Exception) {
                statusText.text = "Não foi possível criar os cortes: ${Engine.friendlyError(e).take(260)}"
                toast("Falha ao gerar os cortes")
            } finally {
                background?.recycle()
                withContext(Dispatchers.IO) { batchDir?.deleteRecursively() }
                setBusy(false)
            }
        }
    }

    private enum class CutChoice { SUGGESTED, REGULAR, CANCEL }

    private suspend fun showSuggestionsDialog(suggestions: List<SuggestedCut>, regularCount: Int): CutChoice =
        suspendCancellableCoroutine { continuation ->
            val preview = suggestions.take(5).mapIndexed { index, cut ->
                "${index + 1}. ${formatTime(cut.startMs)}–${formatTime(cut.endMs)}\n${cut.excerpt}"
            }.joinToString("\n\n")
            val message = buildString {
                append("Whisper transcreveu o áudio no aparelho e sugeriu ${suggestions.size} trecho(s) sem sobreposição.\n\n")
                append(preview)
                if (suggestions.size > 5) append("\n\n… e mais ${suggestions.size - 5} trecho(s).")
                append("\n\nA classificação é heurística (fala, frases e palavras de destaque), não uma avaliação garantida do contexto.")
            }
            val dialog = AlertDialog.Builder(this)
                .setTitle("Sugestões locais de cortes")
                .setMessage(message)
                .setPositiveButton("Usar sugestões") { _, _ -> if (continuation.isActive) continuation.resume(CutChoice.SUGGESTED) }
                .setNeutralButton("Cortes regulares ($regularCount)") { _, _ -> if (continuation.isActive) continuation.resume(CutChoice.REGULAR) }
                .setNegativeButton("Cancelar") { _, _ -> if (continuation.isActive) continuation.resume(CutChoice.CANCEL) }
                .create()
            dialog.setOnCancelListener { if (continuation.isActive) continuation.resume(CutChoice.CANCEL) }
            continuation.invokeOnCancellation { dialog.dismiss() }
            dialog.show()
        }

    private suspend fun showAnalysisFallbackDialog(reason: String): CutChoice = suspendCancellableCoroutine { continuation ->
        val dialog = AlertDialog.Builder(this)
            .setTitle("Análise local indisponível")
            .setMessage("$reason\n\nVocê ainda pode criar os cortes regulares, divididos pela duração escolhida.")
            .setPositiveButton("Usar cortes regulares") { _, _ -> if (continuation.isActive) continuation.resume(CutChoice.REGULAR) }
            .setNegativeButton("Cancelar") { _, _ -> if (continuation.isActive) continuation.resume(CutChoice.CANCEL) }
            .create()
        dialog.setOnCancelListener { if (continuation.isActive) continuation.resume(CutChoice.CANCEL) }
        continuation.invokeOnCancellation { dialog.dismiss() }
        dialog.show()
    }

    private fun formatTime(milliseconds: Long): String {
        val totalSeconds = (milliseconds / 1000L).coerceAtLeast(0L)
        return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
    }

    private fun onWhisperModelButtonClicked() {
        if (!WhisperModelStore.hasModel(this)) {
            downloadWhisperModel()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Apagar modelo Whisper?")
            .setMessage("O modelo ocupa cerca de 142 MiB. Apagá-lo libera espaço; será necessário baixá-lo novamente para usar as sugestões locais.")
            .setNegativeButton("Manter") { _, _ -> }
            .setPositiveButton("Apagar modelo") { _, _ ->
                WhisperModelStore.deleteModel(this)
                updateWhisperModelButton()
                statusText.text = "Modelo local removido. A divisão regular continua disponível."
            }
            .show()
    }

    private fun updateWhisperModelButton() {
        whisperModelButton.text = if (WhisperModelStore.hasModel(this)) {
            "Apagar modelo baixado (~142 MiB)"
        } else {
            "Baixar modelo local (~142 MiB)"
        }
    }

    private fun downloadWhisperModel() {
        if (WhisperModelStore.hasModel(this)) return updateWhisperModelButton()
        setBusy(true)
        lifecycleScope.launch {
            try {
                statusText.text = "Baixando modelo Whisper base; pode levar alguns minutos…"
                WhisperModelStore.download(applicationContext) { value ->
                    runOnUiThread {
                        progress.isIndeterminate = false
                        progress.setProgressCompat(value.toInt().coerceIn(0, 100), true)
                        statusText.text = "Baixando modelo local… ${value.toInt()}%"
                    }
                }
                statusText.text = "Modelo local pronto. O áudio continua sendo analisado neste aparelho."
                toast("Modelo Whisper pronto")
            } catch (cancelled: CancellationException) {
                statusText.text = "Download do modelo cancelado."
            } catch (error: Exception) {
                statusText.text = "Não foi possível baixar o modelo: ${Engine.friendlyError(error).take(240)}"
                toast("Falha ao baixar o modelo")
            } finally {
                updateWhisperModelButton()
                setBusy(false)
            }
        }
    }

    private fun buildTemplateConfig(template: EditorTemplate, @Suppress("UNUSED_PARAMETER") srcW: Int, @Suppress("UNUSED_PARAMETER") srcH: Int): LayoutConfig {
        val format = runCatching { OutputFormat.valueOf(template.outputFormat) }
            .getOrDefault(OutputFormat.VERTICAL_9_16)
        val savedBackground = runCatching { Fundo.valueOf(template.backgroundMode) }.getOrDefault(Fundo.COR)
        val mode = if (savedBackground == Fundo.TRANSPARENTE ||
            (savedBackground == Fundo.IMAGEM && EditorTemplateStore.photoFile(this, template) == null)
        ) Fundo.COR else savedBackground
        return LayoutConfig(
            fundo = mode,
            cor = template.backgroundColor,
            formato = format,
            resolution = runCatching { OutputResolution.valueOf(template.resolution) }
                .getOrDefault(OutputResolution.RAPIDA_720),
        )
    }

    private fun buildTemplateEffects(template: EditorTemplate, srcW: Int, srcH: Int): Ajustes {
        val crop = if (template.cropPresetIndex == 6) {
            RectF(
                template.cropLeft.coerceIn(0f, 0.99f),
                template.cropTop.coerceIn(0f, 0.99f),
                template.cropRight.coerceIn(template.cropLeft + 0.01f, 1f),
                template.cropBottom.coerceIn(template.cropTop + 0.01f, 1f),
            )
        } else {
            val ratio = when (template.cropPresetIndex) {
                1 -> 3f / 4f
                2 -> 1f
                3 -> 4f / 3f
                4 -> 9f / 16f
                5 -> 16f / 9f
                else -> null
            }
            if (ratio == null) RectF(0f, 0f, 1f, 1f) else {
                val sourceRatio = srcW.toFloat() / srcH.coerceAtLeast(1)
                if (sourceRatio > ratio) {
                    val width = ratio / sourceRatio
                    val left = (1f - width) / 2f
                    RectF(left, 0f, left + width, 1f)
                } else {
                    val height = sourceRatio / ratio
                    val top = (1f - height) / 2f
                    RectF(0f, top, 1f, top + height)
                }
            }
        }
        return Ajustes(
            preset = runCatching { Preset.valueOf(template.preset) }.getOrDefault(Preset.ORIGINAL),
            brilho = template.brightnessSlider / 100f,
            contraste = template.contrastSlider / 100f,
            saturacao = template.saturationSlider / 100f,
            nitidez = template.sharpness / 100f,
            crop = crop,
        )
    }

    private fun extractYoutubeUrl(text: String): String? {
        val candidate = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
            .find(text)?.value?.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'') ?: return null
        val host = runCatching { Uri.parse(candidate).host?.lowercase() }.getOrNull() ?: return null
        return candidate.takeIf {
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
        }
    }

    private fun setBusy(busy: Boolean) {
        createButton.isEnabled = !busy
        cloudWhisperButton.isEnabled = !busy
        findViewById<MaterialButton>(R.id.btnPasteCuts).isEnabled = !busy
        editUrl.isEnabled = !busy
        editTitle.isEnabled = !busy
        durationSpinner.isEnabled = !busy
        templateSpinner.isEnabled = !busy
        useWhisperCheckBox.isEnabled = !busy
        whisperModelButton.isEnabled = !busy
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) {
            progress.isIndeterminate = true
            progress.setProgressCompat(0, false)
        }
    }

    private fun showSettings() {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        AlertDialog.Builder(this)
            .setTitle("Configurações")
            .setMessage("VerticalDL $version\n\nOs cortes regulares continuam disponíveis. O Whisper local é opcional e usa o modelo base no aparelho. O teste GitHub envia áudio compactado para processamento público temporário.")
            .setNeutralButton("Apagar token GitHub") { _, _ ->
                CloudWhisperTokenStore.clear(this)
                toast("Token removido deste aparelho")
            }
            .setPositiveButton("Entendi", null)
            .show()
    }

    private fun status(message: String) { statusText.text = message }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
