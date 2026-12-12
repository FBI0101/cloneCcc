package com.verticaldl.app

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Download manual do modelo oficial convertido para whisper.cpp; os pesos nunca entram no APK. */
object WhisperModelStore {
    const val MODEL_BYTES_ESTIMATE = 142L * 1024L * 1024L
    private const val MIN_VALID_BYTES = 100L * 1024L * 1024L
    private const val MIN_FREE_BYTES = 240L * 1024L * 1024L
    private const val MODEL_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin?download=true"
    private const val MODEL_NAME = "ggml-base.bin"

    fun modelFile(context: Context): File = File(File(context.noBackupFilesDir, "whisper-models"), MODEL_NAME)

    fun hasModel(context: Context): Boolean = modelFile(context).let { it.isFile && it.length() >= MIN_VALID_BYTES }

    fun deleteModel(context: Context): Boolean {
        val file = modelFile(context)
        val partial = File(file.parentFile, "$MODEL_NAME.part")
        partial.delete()
        return !file.exists() || file.delete()
    }

    suspend fun download(context: Context, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        if (hasModel(context)) return@withContext modelFile(context)
        val downloadContext = currentCoroutineContext()
        val target = modelFile(context)
        val folder = target.parentFile ?: error("Não consegui preparar o armazenamento do modelo.")
        if (!folder.exists() && !folder.mkdirs()) error("Não consegui criar a pasta privada do modelo.")
        val freeBytes = StatFs(folder.absolutePath).availableBytes
        if (freeBytes < MIN_FREE_BYTES) {
            error("Libere pelo menos 240 MB no armazenamento interno para baixar o modelo Whisper.")
        }

        val partial = File(folder, "$MODEL_NAME.part")
        partial.delete()
        var connection: HttpURLConnection? = null
        var completed = false
        try {
            connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "VerticalDL-local-whisper")
            }
            connection.connect()
            if (connection.responseCode !in 200..299) error("Download do modelo falhou (HTTP ${connection.responseCode}).")
            val expectedBytes = connection.contentLengthLong
            if (expectedBytes > 0L && freeBytes < expectedBytes + 50L * 1024L * 1024L) {
                error("Não há espaço livre suficiente para baixar e validar o modelo.")
            }
            var downloaded = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        downloadContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (expectedBytes > 0L) onProgress((downloaded * 100f / expectedBytes).coerceIn(0f, 100f))
                    }
                    output.fd.sync()
                }
            }
            if (downloaded < MIN_VALID_BYTES || (expectedBytes > 0 && downloaded != expectedBytes)) {
                error("O arquivo do modelo veio incompleto; tente baixar novamente.")
            }
            if (target.exists() && !target.delete()) error("Não consegui substituir o modelo anterior.")
            if (!partial.renameTo(target)) error("Não consegui finalizar a instalação do modelo.")
            completed = true
            onProgress(100f)
            target
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            connection?.disconnect()
            if (!completed) partial.delete()
        }
    }
}
