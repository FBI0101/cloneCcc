package com.verticaldl.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Download (yt-dlp), processamento (FFmpeg) e salvar na galeria. */
object Engine {

    private val initLock = Mutex()
    private var ready = false

    /** Extrai yt-dlp/python/ffmpeg na 1ª execução (demora alguns segundos só da 1ª vez). */
    suspend fun ensureReady(ctx: Context) = withContext(Dispatchers.IO) {
        initLock.withLock {
            if (!ready) {
                YoutubeDL.getInstance().init(ctx)
                FFmpeg.getInstance().init(ctx)
                ready = true
            }
        }
    }

    // ---------------- Saúde do yt-dlp ----------------

    /** Impede que a atualização do yt-dlp aconteça ao mesmo tempo que um download. */
    private val ytLock = Mutex()

    private fun ytDlpWorks(): Boolean = runCatching {
        val req = YoutubeDLRequest(emptyList<String>()).apply { addOption("--version") }
        YoutubeDL.getInstance().execute(req).exitCode == 0
    }.getOrDefault(false)

    /** Versão do yt-dlp que vem dentro da biblioteca youtubedl-android 0.18.1. */
    private const val LIB_YTDLP = "2025.11.12"

    private fun ytDlpDir(ctx: Context) = File(ctx.noBackupFilesDir, "youtubedl-android/yt-dlp")
    private fun libPrefs(ctx: Context) = ctx.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)

    fun installedVersion(ctx: Context): String = YoutubeDL.getInstance().version(ctx) ?: LIB_YTDLP

    /**
     * O GitHub Actions baixa o yt-dlp mais novo para dentro do APK a cada compilação
     * (assets/yt-dlp). Se ele for mais novo que o instalado, instala.
     */
    private fun installBundled(ctx: Context): Boolean {
        val bundled = runCatching {
            ctx.assets.open("yt-dlp.version").bufferedReader().use { it.readText().trim() }
        }.getOrNull()
        if (bundled.isNullOrBlank() || bundled <= installedVersion(ctx)) return false
        val dir = ytDlpDir(ctx).apply { mkdirs() }
        val tmp = File(dir, "yt-dlp.tmp")
        val bin = File(dir, "yt-dlp")
        ctx.assets.open("yt-dlp").use { input -> tmp.outputStream().use { input.copyTo(it) } }
        bin.delete()
        if (!tmp.renameTo(bin)) error("Falha ao instalar o yt-dlp")
        libPrefs(ctx).edit()
            .putString("dlpVersion", bundled)
            .putString("dlpVersionName", "yt-dlp $bundled")
            .commit()
        return true
    }

    /**
     * Roda ao abrir o app: instala o yt-dlp mais novo que veio no APK, confere,
     * tenta atualizar pela internet e confere de novo. Se algo quebrar, conserta.
     */
    suspend fun checkAndUpdate(ctx: Context): String = withContext(Dispatchers.IO) {
        ytLock.withLock {
            runCatching { ensureReady(ctx) }
            runCatching { installBundled(ctx) }
            if (!ytDlpWorks()) repairYtDlp(ctx)
            runCatching { YoutubeDL.getInstance().updateYoutubeDL(ctx, YoutubeDL.UpdateChannel.STABLE) }
            if (!ytDlpWorks()) repairYtDlp(ctx)
            installedVersion(ctx)
        }
    }

    private fun isCorrupted(e: Throwable): Boolean {
        val msg = e.message.orEmpty() + e.cause?.message.orEmpty()
        return msg.contains("ZipImportError") || msg.contains("bad local file", ignoreCase = true) ||
            msg.contains("zipimport", ignoreCase = true)
    }

    /** Apaga o yt-dlp danificado e reinstala: primeiro o do APK, senão o da biblioteca. */
    private suspend fun repairYtDlp(ctx: Context) {
        fun reset() {
            ytDlpDir(ctx).deleteRecursively()
            libPrefs(ctx).edit().remove("dlpVersion").remove("dlpVersionName").commit()
            // init() não roda de novo depois da 1ª vez, então reinstala direto
            YoutubeDL.getInstance().init_ytdlp(ctx, ytDlpDir(ctx))
        }
        ensureReady(ctx)
        reset()
        if (runCatching { installBundled(ctx) }.getOrDefault(false) && !ytDlpWorks()) reset()
    }

    /** Transforma a saída do yt-dlp numa mensagem curta, mostrando a linha de ERRO real. */
    fun friendlyError(e: Throwable): String {
        val raw = (e.message ?: e.toString()).trim()
        val errs = raw.lines().map { it.trim() }.filter { it.startsWith("ERROR") }
        val main = errs.joinToString("\n").ifBlank {
            raw.lines().filter { it.isNotBlank() && !it.trim().startsWith("WARNING") }.takeLast(3).joinToString("\n")
        }.ifBlank { raw.takeLast(400) }
        val dica = when {
            main.contains("Sign in to confirm", true) || main.contains("not a bot", true) ->
                "O YouTube pediu verificação anti-robô. Tente de novo em alguns minutos ou troque de rede (Wi-Fi/dados)."
            main.contains("Private video", true) -> "Vídeo privado."
            main.contains("Video unavailable", true) -> "Vídeo indisponível ou removido."
            main.contains("Unsupported URL", true) -> "Esse site/link não é suportado."
            main.contains("age", true) && main.contains("confirm", true) -> "Vídeo com restrição de idade (precisa de login)."
            main.contains("HTTP Error 403", true) -> "O site bloqueou o download (403). Tente de novo em alguns minutos."
            else -> null
        }
        return (if (dica != null) "$dica\n\n" else "") + main.take(600)
    }

    fun cleanCache(ctx: Context) {
        File(ctx.cacheDir, "dl").deleteRecursively()
    }

    // ---------------- Download ----------------

    class Download(val file: File, val title: String)

    suspend fun download(ctx: Context, url: String, onProgress: (Float) -> Unit): Download =
        withContext(Dispatchers.IO) {
            ytLock.withLock {
                try {
                    downloadOnce(ctx, url, onProgress)
                } catch (e: Exception) {
                    if (!isCorrupted(e)) throw e
                    // yt-dlp danificado: restaura a versão do app e tenta de novo uma vez
                    repairYtDlp(ctx)
                    try {
                        downloadOnce(ctx, url, onProgress)
                    } catch (e2: Exception) {
                        if (isCorrupted(e2)) {
                            error("O componente de download está danificado. Vá em Configurações › Apps › VerticalDL › Armazenamento › Limpar dados e abra o app de novo.")
                        }
                        throw e2
                    }
                }
            }
        }

    private suspend fun downloadOnce(ctx: Context, url: String, onProgress: (Float) -> Unit): Download =
        withContext(Dispatchers.IO) {
            ensureReady(ctx)
            val dir = File(ctx.cacheDir, "dl/${System.currentTimeMillis()}").apply { mkdirs() }
            val req = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-update")
                addOption("-f", "bv*[height<=1080]+ba/b[height<=1080]/bv*+ba/b")
                addOption("-S", "vcodec:h264,ext:mp4:m4a")   // prefere H.264/MP4 (abre em qualquer lugar)
                addOption("--merge-output-format", "mp4")
                addOption("--write-info-json")   // traz o título do vídeo
                addOption("-o", "${dir.absolutePath}/video.%(ext)s")
            }
            YoutubeDL.getInstance().execute(req, processId = null) { progress, _, _ ->
                onProgress(progress.coerceIn(0f, 100f))
            }
            val title = runCatching {
                JSONObject(File(dir, "video.info.json").readText()).optString("title")
            }.getOrDefault("")
            val file = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".json") }
                ?.maxByOrNull { it.length() }
                ?: error("O download terminou, mas o arquivo não foi encontrado.")
            Download(file, title)
        }

    // ---------------- Frames ----------------

    class VideoInfo(val frames: List<Bitmap>, val durationMs: Long, val hasAudio: Boolean)

    /** Lê duração, áudio e 3 frames (início/meio/fim) dentro do trecho [startMs, endMs]. */
    suspend fun readInfo(file: File, startMs: Long = 0L, endMs: Long = 0L): VideoInfo = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.absolutePath)
            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val hasAudio = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val a = startMs.coerceIn(0L, dur)
            val b = if (endMs <= 0L || endMs > dur) dur else endMs
            val span = (b - a).coerceAtLeast(0L)
            val frames = listOf(0.05, 0.5, 0.95).mapNotNull { f ->
                val us = ((a + span * f) * 1000).toLong()
                r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 540, 960)
                    ?: r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 540, 960)
            }
            if (frames.isEmpty()) error("Não consegui ler os frames do vídeo.")
            VideoInfo(frames, dur, hasAudio)
        } finally {
            r.release()
        }
    }

    // ---------------- Layout 9:16 ----------------

    /** note = aviso para mostrar ao usuário (ex.: transparência indisponível). */
    class Output(val file: File, val note: String?)

    /**
     * srcW/srcH = tamanho do vídeo já rotacionado (o mesmo dos frames).
     * Usamos a proporção do frame, então o tamanho exato não importa.
     */
    suspend fun applyLayout(
        ctx: Context,
        input: File,
        srcW: Int,
        srcH: Int,
        durationMs: Long,
        cfg: LayoutConfig,
        title: TitleConfig,
        fx: Ajustes,
        hasAudio: Boolean,
        onProgress: (Float) -> Unit,
        outputDir: File? = null,
        previewMode: Boolean = false,
    ): Output = withContext(Dispatchers.IO) {
        ensureReady(ctx)
        val dir = (outputDir ?: input.parentFile ?: error("Pasta do vídeo não encontrada.")).apply { mkdirs() }
        // duração real do resultado (corte + velocidade), para a barra de progresso
        val outMs = (fx.duracaoMs(durationMs) / fx.velocidade).toLong()
        val audioOut = hasAudio && !fx.semSom
        val renderW = if (previewMode) 480 else VideoLayout.OUT_W
        val renderH = if (previewMode) 854 else VideoLayout.OUT_H

        // Título vira um PNG transparente 1080px de largura, sobreposto pelo FFmpeg
        val titleBmp = TitleRenderer.render(title)
        val titleY = titleBmp?.let { TitleRenderer.y(it.height, title.posY) }
        val titlePng = titleBmp?.let { bmp ->
            File(dir, "titulo.png").also { f ->
                f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
            }
        }

        // Foto de fundo (já recortada em 1080x1920)
        val bgJpg = if (cfg.fundo == Fundo.IMAGEM && cfg.imagem != null) {
            File(dir, "fundo.jpg").also { f ->
                f.outputStream().use { cfg.imagem.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
        } else null

        fun build(c: LayoutConfig, out: File, codec: List<String>): List<String> {
            val args = (Effects.trimArgs(fx, durationMs) + listOf("-i", input.absolutePath)).toMutableList()
            var next = 1
            var bgIdx: Int? = null
            if (c.fundo == Fundo.IMAGEM && bgJpg != null) {
                args += listOf("-loop", "1", "-framerate", "30", "-i", bgJpg.absolutePath)
                bgIdx = next++
            }
            var titleIdx: Int? = null
            if (titlePng != null) {
                args += listOf("-i", titlePng.absolutePath)
                titleIdx = next++
            }
            val filter = VideoLayout.ffmpegFilter(
                srcW, srcH, c, bgIdx, titleIdx, titleY, fx, hasAudio,
                totalDurationMs = durationMs, outW = renderW, outH = renderH,
            )
            val maps = if (audioOut) listOf("-map", "[v]", "-map", "[a]") else listOf("-map", "[v]", "-an")
            return args + listOf("-filter_complex", filter) + maps + codec + listOf(out.absolutePath)
        }

        val audioBitrate = if (previewMode) "64k" else "128k"
        val aac = (if (audioOut) listOf("-c:a", "aac", "-b:a", audioBitrate) else emptyList()) +
            listOf("-movflags", "+faststart")
        val mp4Codecs = if (previewMode) listOf(
            listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "30") + aac,
            // se o ffmpeg embutido não tiver x264, usa mpeg4 (sempre disponível)
            listOf("-c:v", "mpeg4", "-q:v", "7") + aac,
        ) else listOf(
            // Preset ultrafast reduz o tempo de codificação sem reduzir resolução
            // nem alterar o CRF de qualidade; o arquivo pode ficar maior.
            listOf("-c:v", "libx264", "-preset", "ultrafast", "-crf", "23") + aac,
            listOf("-c:v", "mpeg4", "-q:v", "3") + aac,
        )

        fun runMp4(c: LayoutConfig): File {
            val out = File(dir, "vertical.mp4")
            var last: Exception? = null
            for (codec in mp4Codecs) {
                try {
                    FFmpegRunner.run(ctx, build(c, out, codec), outMs, onProgress)
                    return out
                } catch (e: Exception) {
                    last = e
                }
            }
            throw last ?: IllegalStateException("Falha ao gerar o vídeo")
        }

        if (cfg.fundo == Fundo.TRANSPARENTE) {
            val out = File(dir, "vertical.webm")
            val vp9 = listOf(
                "-c:v", "libvpx-vp9", "-pix_fmt", "yuva420p", "-b:v", "0", "-crf", "32",
                "-deadline", "realtime", "-cpu-used", "8", "-row-mt", "1",
            ) + (if (audioOut) listOf("-c:a", "libopus", "-b:a", audioBitrate) else emptyList())
            try {
                FFmpegRunner.run(ctx, build(cfg, out, vp9), outMs, onProgress)
                Output(out, "Salvo em WebM com fundo transparente (para usar em editores).")
            } catch (e: Exception) {
                val f = runMp4(cfg.copy(fundo = Fundo.COR, cor = VideoLayout.CHROMA_GREEN))
                Output(f, "Este celular não gera vídeo transparente. Saiu com fundo verde (chroma key) para remover no editor.")
            }
        } else {
            Output(runMp4(cfg), null)
        }
    }

    // ---------------- Galeria ----------------

    fun mimeOf(file: File) = if (file.extension.equals("webm", true)) "video/webm" else "video/mp4"

    /** Salva em Movies/VerticalDL. Não precisa de permissão no Android 10+. */
    fun saveToGallery(ctx: Context, file: File): Uri {
        val ext = file.extension.ifBlank { "mp4" }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "VerticalDL_${System.currentTimeMillis()}.$ext")
            put(MediaStore.Video.Media.MIME_TYPE, mimeOf(file))
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/VerticalDL")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: error("Não consegui criar o arquivo na galeria.")
        resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }
}
