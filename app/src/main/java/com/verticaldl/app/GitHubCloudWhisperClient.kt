package com.verticaldl.app

import android.util.Base64
import android.util.Base64OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FilterOutputStream
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.UUID

internal data class CloudWhisperSubmission(
    val jobId: String,
    val branch: String,
    val actionsUrl: String,
)

/** Upload mínimo para GitHub Contents API e disparo do workflow_dispatch via repository_dispatch. */
internal object GitHubCloudWhisperClient {
    private const val OWNER = "FBI0101"
    private const val REPO = "cloneCcc"
    private const val API = "https://api.github.com"
    private const val MAX_AUDIO_BYTES = 20_000_000L
    private const val API_VERSION = "2022-11-28"

    suspend fun submit(
        token: String,
        audioFile: File,
        clipDurationSeconds: Int,
        onProgress: (String) -> Unit,
    ): CloudWhisperSubmission = withContext(Dispatchers.IO) {
        require(audioFile.isFile && audioFile.length() in 1..MAX_AUDIO_BYTES) {
            "O áudio precisa ter entre 1 byte e 20 MB depois da compressão."
        }
        require(clipDurationSeconds in setOf(15, 30, 45, 50, 60, 90, 120)) {
            "Duração de corte não suportada."
        }
        val jobId = "${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
        val branch = "cloud-inputs-$jobId"
        val path = "cloud-audio/$jobId.m4a"
        var branchCreated = false
        var dispatched = false
        try {
            onProgress("Preparando envio seguro do pedido…")
            val baseRef = requestJson("GET", "/repos/$OWNER/$REPO/git/ref/heads/main", token)
            val baseSha = baseRef.getJSONObject("object").getString("sha")

            onProgress("Criando branch temporária…")
            requestJson(
                "POST",
                "/repos/$OWNER/$REPO/git/refs",
                token,
                JSONObject().put("ref", "refs/heads/$branch").put("sha", baseSha),
            )
            branchCreated = true

            onProgress("Enviando áudio compactado ao GitHub…")
            uploadFile(token, branch, path, jobId, audioFile)

            onProgress("Iniciando Whisper no runner do GitHub…")
            val payload = JSONObject()
                .put("job_id", jobId)
                .put("audio_ref", branch)
                .put("audio_path", path)
                .put("clip_duration_seconds", clipDurationSeconds)
            val dispatchBody = JSONObject()
                .put("event_type", "cloud_whisper_audio")
                .put("client_payload", payload)
            val response = request("POST", "/repos/$OWNER/$REPO/dispatches", token, dispatchBody)
            check(response.code == 204) { "O GitHub não aceitou o início do workflow (HTTP ${response.code})." }
            dispatched = true
            CloudWhisperSubmission(
                jobId = jobId,
                branch = branch,
                actionsUrl = "https://github.com/$OWNER/$REPO/actions",
            )
        } catch (error: Exception) {
            if (branchCreated && !dispatched) runCatching { deleteBranch(token, branch) }
            throw error
        }
    }

    private fun uploadFile(token: String, branch: String, path: String, jobId: String, file: File) {
        val connection = openConnection("PUT", "/repos/$OWNER/$REPO/contents/$path", token)
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.doOutput = true
        connection.setChunkedStreamingMode(64 * 1024)
        try {
            connection.outputStream.use { output ->
                val prefix = "{\"message\":\"Temporary Cloud Whisper audio $jobId\",\"branch\":\"$branch\",\"content\":\""
                val prefix = "{\"message\":\"Temporary Cloud Whisper audio $jobId\",\"branch\":\"$branch\",\"content\":\""
                output.write(prefix.toByteArray(StandardCharsets.UTF_8))
                val nonClosing = object : FilterOutputStream(output) {
                    override fun close() { flush() }
                }
                Base64OutputStream(nonClosing, Base64.NO_WRAP).use { encoded ->
                    file.inputStream().use { input -> input.copyTo(encoded, 64 * 1024) }
                }
                output.write("\"}".toByteArray(StandardCharsets.UTF_8))
                output.flush()
            }
            val (code, responseBody) = readResponse(connection)
            check(code in 200..299) { apiError(code, responseBody) }
        } finally {
            connection.disconnect()
        }
    }

    private fun requestJson(method: String, path: String, token: String, body: JSONObject? = null): JSONObject {
        val response = request(method, path, token, body)
        check(response.code in 200..299) { apiError(response.code, response.body) }
        return if (response.body.isBlank()) JSONObject() else JSONObject(response.body)
    }

    private fun request(method: String, path: String, token: String, body: JSONObject? = null): HttpResponse {
        val connection = openConnection(method, path, token)
        try {
            if (body != null) {
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray(StandardCharsets.UTF_8)) }
            }
            val (code, responseBody) = readResponse(connection)
            return HttpResponse(code, responseBody)
        } finally {
            connection.disconnect()
        }
    }

    private fun openConnection(method: String, path: String, token: String): HttpURLConnection =
        (URL(API + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 90_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-GitHub-Api-Version", API_VERSION)
        }

    private fun readResponse(connection: HttpURLConnection): Pair<Int, String> {
        val code = connection.responseCode
        val stream = if (code in 200..399) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        return code to body
    }

    private fun deleteBranch(token: String, branch: String) {
        val response = request("DELETE", "/repos/$OWNER/$REPO/git/refs/heads/$branch", token)
        check(response.code in 200..299 || response.code == 404) { apiError(response.code, response.body) }
    }

    private fun apiError(code: Int, body: String): String {
        val message = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
        return when (code) {
            401, 403 -> "GitHub recusou o token ou suas permissões. Confirme Contents: Read and write no repositório FBI0101/cloneCcc."
            404 -> "Repositório ou branch não encontrado. Confira o acesso do token ao FBI0101/cloneCcc."
            409, 422 -> "O GitHub recusou o envio (HTTP $code). Aguarde um pouco e tente novamente."
            else -> "Erro do GitHub (HTTP $code)${message.takeIf(String::isNotBlank)?.let { ": $it" }.orEmpty()}"
        }
    }

    private data class HttpResponse(val code: Int, val body: String)
}
