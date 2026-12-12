package com.verticaldl.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Persistência leve da fila para a Home continuar mostrando os trabalhos em segundo plano. */
data class ExportTask(
    val id: String,
    val title: String,
    val status: String,
    val progress: Int,
    val message: String,
    val uri: String,
    val mime: String,
    val favorite: Boolean,
    val createdAt: Long,
    val requestJson: String,
)

object ExportTaskStore {
    const val EXTRA_TASK_ID = "export_task_id"
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"

    private const val PREFS = "export_task_queue"
    private const val KEY_TASKS = "tasks"
    private val lock = Any()

    fun enqueue(context: Context, request: Intent): ExportTask = synchronized(lock) {
        val id = request.getStringExtra(EXTRA_TASK_ID).orEmpty().ifBlank { UUID.randomUUID().toString() }
        request.putExtra(EXTRA_TASK_ID, id)
        val existing = read(context).firstOrNull { it.id == id }
        if (existing != null) return@synchronized existing
        val input = request.getStringExtra(ExportActivity.EXTRA_INPUT).orEmpty()
        val title = request.getStringExtra(ExportActivity.EXTRA_TITLE).orEmpty().ifBlank {
            File(input).nameWithoutExtension.ifBlank { "Vídeo" }
        }.take(180)
        val task = ExportTask(
            id = id,
            title = title,
            status = QUEUED,
            progress = 0,
            message = "Aguardando na fila",
            uri = "",
            mime = "video/mp4",
            favorite = false,
            createdAt = System.currentTimeMillis(),
            requestJson = encodeExtras(request.extras),
        )
        write(context, read(context) + task, commit = true)
        task
    }

    /** Marca uma tarefa como ativa antes de devolver os parâmetros ao serviço. */
    fun claimNext(context: Context): ExportTask? = synchronized(lock) {
        val tasks = read(context)
        val next = tasks.filter { it.status == QUEUED }.minByOrNull { it.createdAt } ?: return@synchronized null
        val running = next.copy(status = RUNNING, progress = 0, message = "Preparando exportação…")
        write(context, tasks.map { if (it.id == next.id) running else it }, commit = true)
        running
    }

    fun restoreRequest(context: Context, task: ExportTask): Intent? = runCatching {
        val encoded = JSONObject(task.requestJson)
        val extras = Bundle()
        val keys = encoded.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val item = encoded.optJSONObject(key) ?: continue
            val value = item.opt("value")
            when (item.optString("type")) {
                "string" -> extras.putString(key, value as? String ?: "")
                "int" -> extras.putInt(key, (value as? Number)?.toInt() ?: 0)
                "long" -> extras.putLong(key, (value as? Number)?.toLong() ?: 0L)
                "float" -> extras.putFloat(key, (value as? Number)?.toFloat() ?: 0f)
                "double" -> extras.putDouble(key, (value as? Number)?.toDouble() ?: 0.0)
                "boolean" -> extras.putBoolean(key, value as? Boolean ?: false)
            }
        }
        Intent(context, ExportForegroundService::class.java)
            .setAction(ExportForegroundService.ACTION_START)
            .putExtras(extras)
    }.getOrNull()

    fun list(context: Context): List<ExportTask> = synchronized(lock) {
        read(context).sortedWith(
            compareBy<ExportTask> { statusOrder(it.status) }
                .thenBy { if (it.status == QUEUED || it.status == RUNNING) it.createdAt else -it.createdAt },
        )
    }

    fun get(context: Context, id: String?): ExportTask? {
        if (id.isNullOrBlank()) return null
        return synchronized(lock) { read(context).firstOrNull { it.id == id } }
    }

    fun updateProgress(context: Context, id: String, progress: Int, message: String) = update(context, id) {
        it.copy(status = RUNNING, progress = progress.coerceIn(0, 100), message = message.take(240))
    }

    fun complete(context: Context, id: String, uri: String, mime: String) = update(context, id) {
        it.copy(status = COMPLETED, progress = 100, message = "Concluído", uri = uri, mime = mime.ifBlank { "video/mp4" })
    }

    fun fail(context: Context, id: String, message: String) = update(context, id) {
        it.copy(status = FAILED, message = message.take(240))
    }

    fun cancel(context: Context, id: String) = update(context, id) {
        it.copy(status = CANCELLED, message = "Cancelado")
    }

    fun toggleFavorite(context: Context, id: String): Boolean = synchronized(lock) {
        val tasks = read(context)
        val task = tasks.firstOrNull { it.id == id } ?: return@synchronized false
        val liked = !task.favorite
        write(context, tasks.map { if (it.id == id) it.copy(favorite = liked) else it })
        liked
    }

    /** Se o processo foi encerrado, o trabalho incompleto volta à fila e recomeça do início. */
    fun recoverInterrupted(context: Context) = synchronized(lock) {
        val tasks = read(context)
        if (tasks.none { it.status == RUNNING }) return@synchronized
        write(context, tasks.map {
            if (it.status == RUNNING) it.copy(status = QUEUED, progress = 0, message = "Retomando na fila") else it
        }, commit = true)
    }

    fun hasQueued(context: Context): Boolean = synchronized(lock) { read(context).any { it.status == QUEUED } }

    fun latestCompleted(context: Context): ExportTask? = synchronized(lock) {
        read(context).filter { it.status == COMPLETED }.maxByOrNull { it.createdAt }
    }

    private inline fun update(context: Context, id: String, transform: (ExportTask) -> ExportTask) = synchronized(lock) {
        val tasks = read(context)
        if (tasks.none { it.id == id }) return@synchronized
        write(context, tasks.map { if (it.id == id) transform(it) else it })
    }

    private fun statusOrder(status: String): Int = when (status) {
        RUNNING -> 0
        QUEUED -> 1
        COMPLETED -> 2
        FAILED -> 3
        else -> 4
    }

    private fun encodeExtras(bundle: Bundle?): String {
        val encoded = JSONObject()
        if (bundle == null) return encoded.toString()
        bundle.keySet().forEach { key ->
            val value = bundle.get(key) ?: return@forEach
            val type = when (value) {
                is String -> "string"
                is Int -> "int"
                is Long -> "long"
                is Float -> "float"
                is Double -> "double"
                is Boolean -> "boolean"
                else -> return@forEach
            }
            encoded.put(key, JSONObject().put("type", type).put("value", value))
        }
        return encoded.toString()
    }

    private fun read(context: Context): List<ExportTask> = runCatching {
        val json = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TASKS, "[]"))
        (0 until json.length()).mapNotNull { index ->
            val item = json.optJSONObject(index) ?: return@mapNotNull null
            ExportTask(
                id = item.optString("id"),
                title = item.optString("title", "Vídeo"),
                status = item.optString("status", QUEUED),
                progress = item.optInt("progress", 0).coerceIn(0, 100),
                message = item.optString("message"),
                uri = item.optString("uri"),
                mime = item.optString("mime", "video/mp4"),
                favorite = item.optBoolean("favorite", false),
                createdAt = item.optLong("createdAt", 0L),
                requestJson = item.optString("requestJson", "{}"),
            ).takeIf { it.id.isNotBlank() }
        }
    }.getOrDefault(emptyList())

    private fun write(context: Context, tasks: List<ExportTask>, commit: Boolean = false) {
        val json = JSONArray()
        tasks.forEach { task ->
            json.put(JSONObject()
                .put("id", task.id)
                .put("title", task.title)
                .put("status", task.status)
                .put("progress", task.progress)
                .put("message", task.message)
                .put("uri", task.uri)
                .put("mime", task.mime)
                .put("favorite", task.favorite)
                .put("createdAt", task.createdAt)
                .put("requestJson", task.requestJson))
        }
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TASKS, json.toString())
        if (commit) edit.commit() else edit.apply()
    }
}
