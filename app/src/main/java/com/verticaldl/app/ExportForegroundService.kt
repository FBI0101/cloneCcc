package com.verticaldl.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Mantém a exportação viva mesmo quando a Activity sai de primeiro plano. */
class ExportForegroundService : Service() {
    companion object {
        const val ACTION_START = "com.verticaldl.app.export.START"
        const val ACTION_CANCEL = "com.verticaldl.app.export.CANCEL"
        const val ACTION_QUERY = "com.verticaldl.app.export.QUERY"
        const val ACTION_ENABLE_BUBBLE = "com.verticaldl.app.export.ENABLE_BUBBLE"
        const val ACTION_HIDE_BUBBLE = "com.verticaldl.app.export.HIDE_BUBBLE"
        const val BROADCAST_UPDATE = "com.verticaldl.app.export.UPDATE"
        const val BROADCAST_FINISHED = "com.verticaldl.app.export.FINISHED"
        const val BROADCAST_FAILED = "com.verticaldl.app.export.FAILED"
        const val BROADCAST_CANCELLED = "com.verticaldl.app.export.CANCELLED"
        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_STATUS = "status"
        const val EXTRA_URI = "uri"
        const val EXTRA_MIME = "mime"
        const val EXTRA_TITLE = "title"
        const val EXTRA_BUBBLE_ENABLED = "bubble_enabled"
        private const val CHANNEL_ID = "video_export"
        private const val NOTIFICATION_ID = 4201
        private const val COMPLETION_NOTIFICATION_ID = 4204

        @Volatile private var currentProgress = 0
        @Volatile private var currentStatus = "Preparando exportação…"
        @Volatile private var isRunning = false
        @Volatile private var lastResultUri: String? = null
        @Volatile private var lastResultMime = "video/mp4"
        @Volatile private var lastResultTitle = ""
        @Volatile private var lastFailureMessage: String? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var exportJob: Job? = null
    private var manager: WindowManager? = null
    private var bubble: ProgressBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleEnabled = false
    private var lastRequest: Intent? = null
    @Volatile private var activeTaskId: String? = null
    @Volatile private var activeTaskTitle: String = ""
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startExport(intent, startId)
            ACTION_CANCEL -> cancelExport()
            ACTION_QUERY -> {
                restoreLastResult()
                if (exportJob?.isActive == true) {
                    sendUpdate()
                } else {
                    ExportTaskStore.recoverInterrupted(this)
                    if (ExportTaskStore.hasQueued(this)) {
                        startNextQueued(startId)
                    } else {
                        ExportTaskStore.latestCompleted(this)?.let { task ->
                            sendBroadcast(Intent(BROADCAST_FINISHED).setPackage(packageName).apply {
                                putExtra(ExportTaskStore.EXTRA_TASK_ID, task.id)
                                putExtra(EXTRA_URI, task.uri)
                                putExtra(EXTRA_MIME, task.mime)
                                putExtra(EXTRA_TITLE, task.title)
                                putExtra(EXTRA_BUBBLE_ENABLED, bubbleEnabled)
                            })
                        }
                        sendUpdate()
                        if (!bubbleEnabled) stopSelf(startId)
                    }
                }
            }
            ACTION_ENABLE_BUBBLE -> {
                bubbleEnabled = true
                if (Settings.canDrawOverlays(this)) {
                    showBubble()
                    if (lastResultUri != null && exportJob?.isActive != true) {
                        bubble?.setCompleted()
                        updateCompletedNotification(lastResultTitle)
                    }
                    sendUpdate()
                } else sendUpdate("Permissão para a bolha não foi autorizada.")
            }
            ACTION_HIDE_BUBBLE -> {
                bubbleEnabled = false
                hideBubble()
                if (exportJob?.isActive != true) {
                    if (ExportTaskStore.hasQueued(this)) startNextQueued(startId) else {
                        @Suppress("DEPRECATION")
                        stopForeground(true)
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startExport(request: Intent, startId: Int) {
        val task = ExportTaskStore.enqueue(this, Intent(request))
        if (exportJob?.isActive == true) {
            sendUpdate("${task.title} adicionada à fila")
            return
        }
        ExportTaskStore.recoverInterrupted(this)
        startNextQueued(startId)
    }

    private fun startNextQueued(startId: Int) {
        if (exportJob?.isActive == true) return
        val task = ExportTaskStore.claimNext(this)
        if (task == null) {
            isRunning = false
            if (bubbleEnabled && lastResultUri != null) {
                bubble?.setCompleted()
                runCatching { updateCompletedNotification(lastResultTitle) }
                sendUpdate()
            } else {
                hideBubble()
                @Suppress("DEPRECATION")
                stopForeground(true)
                stopSelf(startId)
            }
            return
        }
        val request = ExportTaskStore.restoreRequest(this, task)
        if (request == null) {
            val message = "Não foi possível recuperar os parâmetros desta exportação."
            ExportTaskStore.fail(this, task.id, message)
            sendBroadcast(Intent(BROADCAST_FAILED).setPackage(packageName).apply {
                putExtra(ExportTaskStore.EXTRA_TASK_ID, task.id)
                putExtra(EXTRA_STATUS, message)
            })
            startNextQueued(startId)
            return
        }

        activeTaskId = task.id
        activeTaskTitle = task.title
        currentProgress = 0
        currentStatus = "Preparando exportação…"
        lastFailureMessage = null
        isRunning = true
        bubble?.setProgress(0)
        val startupError = startForegroundSafely()
        if (startupError != null) {
            isRunning = false
            currentStatus = "Não foi possível iniciar a exportação (${startupError.javaClass.simpleName}): ${startupError.message.orEmpty().take(160)}"
            lastFailureMessage = currentStatus
            ExportTaskStore.fail(this, task.id, currentStatus)
            android.util.Log.e("VerticalDL", currentStatus, startupError)
            sendBroadcast(Intent(BROADCAST_FAILED).setPackage(packageName).apply {
                putExtra(ExportTaskStore.EXTRA_TASK_ID, task.id)
                putExtra(EXTRA_STATUS, currentStatus)
            })
            activeTaskId = null
            stopForeground(true)
            stopSelf(startId)
            return
        }

        exportJob = scope.launch {
            var taskCompleted = false
            try {
                val result = ExportWorker.run(
                    applicationContext,
                    request,
                    onProgress = { value ->
                        currentProgress = value.toInt().coerceIn(0, 100)
                        currentStatus = "Exportando…"
                        ExportTaskStore.updateProgress(this@ExportForegroundService, task.id, currentProgress, currentStatus)
                        updateNotification()
                        sendUpdate()
                        if (bubbleEnabled) updateBubble(currentProgress)
                    },
                    onStatus = { status ->
                        currentStatus = status
                        ExportTaskStore.updateProgress(this@ExportForegroundService, task.id, currentProgress, status)
                        updateNotification()
                        sendUpdate()
                    },
                )
                currentProgress = 100
                currentStatus = "Exportação concluída. Vídeo salvo na galeria."
                lastResultUri = result.uri.toString()
                lastResultMime = result.mime
                lastResultTitle = result.title
                taskCompleted = true
                ExportTaskStore.complete(this@ExportForegroundService, task.id, lastResultUri.orEmpty(), lastResultMime)
                getSharedPreferences("export_result", MODE_PRIVATE).edit()
                    .putString("uri", lastResultUri)
                    .putString("mime", lastResultMime)
                    .putString("title", lastResultTitle)
                    .apply()
                if (bubbleEnabled) {
                    bubble?.setCompleted()
                    runCatching { updateCompletedNotification(result.title) }
                } else {
                    runCatching { postCompletionNotification(result.title) }
                }
                sendBroadcast(Intent(BROADCAST_FINISHED).setPackage(packageName).apply {
                    putExtra(ExportTaskStore.EXTRA_TASK_ID, task.id)
                    putExtra(EXTRA_URI, result.uri.toString())
                    putExtra(EXTRA_MIME, result.mime)
                    putExtra(EXTRA_TITLE, result.title)
                    putExtra(EXTRA_BUBBLE_ENABLED, bubbleEnabled)
                })
            } catch (e: CancellationException) {
                currentStatus = "Exportação cancelada."
                isRunning = false
                ExportTaskStore.cancel(this@ExportForegroundService, task.id)
                sendBroadcast(Intent(BROADCAST_CANCELLED).setPackage(packageName).putExtra(ExportTaskStore.EXTRA_TASK_ID, task.id))
            } catch (e: Exception) {
                currentStatus = "Falha na exportação: ${Engine.friendlyError(e).take(240)}"
                isRunning = false
                ExportTaskStore.fail(this@ExportForegroundService, task.id, currentStatus)
                sendBroadcast(Intent(BROADCAST_FAILED).setPackage(packageName).apply {
                    putExtra(ExportTaskStore.EXTRA_TASK_ID, task.id)
                    putExtra(EXTRA_STATUS, currentStatus)
                })
            } finally {
                mainHandler.post {
                    exportJob = null
                    activeTaskId = null
                    isRunning = false
                    if (ExportTaskStore.hasQueued(this@ExportForegroundService)) {
                        startNextQueued(startId)
                    } else if (taskCompleted && bubbleEnabled) {
                        bubble?.setCompleted()
                        runCatching { updateCompletedNotification(lastResultTitle) }
                        sendUpdate()
                    } else {
                        hideBubble()
                        @Suppress("DEPRECATION")
                        stopForeground(true)
                        stopSelf(startId)
                    }
                }
            }
        }
    }

    private fun cancelExport() {
        if (exportJob?.isActive != true) return
        Media3FastExporter.cancelCurrent()
        FFmpegRunner.cancelCurrent()
        exportJob?.cancel(CancellationException("Cancelado pelo usuário"))
    }

    private fun foregroundType(): Int = when {
        Build.VERSION.SDK_INT >= 35 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        Build.VERSION.SDK_INT >= 29 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        else -> 0
    }

    private fun startForegroundSafely(): Exception? {
        val requestedType = foregroundType()
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), requestedType)
            null
        } catch (primary: Exception) {
            if (Build.VERSION.SDK_INT < 35 || requestedType == ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) {
                return primary
            }
            try {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
                android.util.Log.w("VerticalDL", "mediaProcessing recusado; usando dataSync como alternativa.", primary)
                null
            } catch (fallback: Exception) {
                fallback.addSuppressed(primary)
                fallback
            }
        }
    }

    private fun restoreLastResult() {
        if (lastResultUri != null) return
        val prefs = getSharedPreferences("export_result", MODE_PRIVATE)
        lastResultUri = prefs.getString("uri", null)
        lastResultMime = prefs.getString("mime", "video/mp4").orEmpty().ifBlank { "video/mp4" }
        lastResultTitle = prefs.getString("title", "").orEmpty()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Exportação de vídeo", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progresso e cancelamento de exportações"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notificationContentIntent(): PendingIntent {
        return PendingIntent.getActivity(this, 4202, exportScreenIntent(), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun exportScreenIntent(): Intent = Intent(this, ExportActivity::class.java).apply {
            putExtra(ExportActivity.EXTRA_REOPEN, true)
            activeTaskId?.let { putExtra(ExportTaskStore.EXTRA_TASK_ID, it) }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }

    private fun openExportScreen() {
        runCatching { startActivity(exportScreenIntent()) }
    }

    private fun buildNotification(): Notification {
        val cancel = PendingIntent.getService(
            this, 4203, Intent(this, ExportForegroundService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("${activeTaskTitle.ifBlank { "Exportando vídeo" }} · $currentProgress%")
            .setContentText(currentStatus)
            .setContentIntent(notificationContentIntent())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, currentProgress, false)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancelar", cancel)
            .build()
    }

    private fun updateNotification() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, buildNotification())
    }

    private fun postCompletionNotification(title: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
            COMPLETION_NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle("Exportação concluída")
                .setContentText("${title.take(80)} · vídeo salvo na galeria")
                .setContentIntent(notificationContentIntent())
                .setAutoCancel(true)
                .setProgress(0, 0, false)
                .addAction(android.R.drawable.ic_menu_share, "Compartilhar", notificationContentIntent())
                .build(),
        )
    }

    private fun updateCompletedNotification(title: String) {
        val closeBubble = PendingIntent.getService(
            this,
            4205,
            Intent(this, ExportForegroundService::class.java).setAction(ACTION_HIDE_BUBBLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_save)
                .setContentTitle("Exportação concluída")
                .setContentText("${title.take(60)} · toque para abrir as opções de envio")
                .setContentIntent(notificationContentIntent())
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .setProgress(0, 0, false)
                .addAction(android.R.drawable.ic_menu_share, "Compartilhar", notificationContentIntent())
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Fechar bolha", closeBubble)
                .build(),
        )
    }

    private fun sendUpdate(status: String? = null) {
        sendBroadcast(Intent(BROADCAST_UPDATE).setPackage(packageName).apply {
            putExtra(EXTRA_PROGRESS, currentProgress)
            putExtra(EXTRA_STATUS, status ?: currentStatus)
            putExtra(ExportTaskStore.EXTRA_TASK_ID, activeTaskId)
            putExtra(EXTRA_TITLE, activeTaskTitle)
            putExtra("running", isRunning)
            putExtra(EXTRA_BUBBLE_ENABLED, bubbleEnabled)
        })
    }

    private fun showBubble() {
        if (!Settings.canDrawOverlays(this) || bubble != null) return
        val view = ProgressBubbleView(this, currentProgress, ::moveBubbleBy, ::openExportScreen).apply {
            if (lastResultUri != null) setCompleted()
        }
        val savedPosition = getSharedPreferences("bubble_position", MODE_PRIVATE)
        val screen = resources.displayMetrics
        val maxX = (screen.widthPixels - dp(88)).coerceAtLeast(0)
        val maxY = (screen.heightPixels - dp(104)).coerceAtLeast(0)
        val params = WindowManager.LayoutParams(
            dp(88), dp(104),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = savedPosition.getInt("x", dp(18)).coerceIn(0, maxX)
            y = savedPosition.getInt("y", dp(140)).coerceIn(0, maxY)
        }
        runCatching {
            manager?.addView(view, params)
            bubble = view
            bubbleParams = params
        }
    }

    private fun hideBubble() {
        bubble?.let { view -> runCatching { manager?.removeView(view) } }
        bubble = null
        bubbleParams = null
    }

    private fun updateBubble(progress: Int) { bubble?.setProgress(progress) }

    private fun moveBubbleBy(deltaX: Float, deltaY: Float) {
        val view = bubble ?: return
        val params = bubbleParams ?: return
        val screen = resources.displayMetrics
        val viewWidth = view.width.takeIf { it > 0 } ?: params.width
        val viewHeight = view.height.takeIf { it > 0 } ?: params.height
        params.x = (params.x - deltaX.roundToInt()).coerceIn(0, (screen.widthPixels - viewWidth).coerceAtLeast(0))
        params.y = (params.y + deltaY.roundToInt()).coerceIn(0, (screen.heightPixels - viewHeight).coerceAtLeast(0))
        runCatching { manager?.updateViewLayout(view, params) }
        getSharedPreferences("bubble_position", MODE_PRIVATE).edit()
            .putInt("x", params.x)
            .putInt("y", params.y)
            .apply()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onTimeout(startId: Int, fgsType: Int) {
        cancelExport()
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // A exportação é do usuário e continua; sua notificação fornece estado e cancelamento.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        hideBubble()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

private class ProgressBubbleView(
    context: android.content.Context,
    initialProgress: Int,
    private val onDrag: (Float, Float) -> Unit,
    private val onTap: () -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xEE17171D.toInt() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4B4B53.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f * density }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF12C7D8.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f * density; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 14f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val statusText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9DEBF0.toInt(); textAlign = Paint.Align.CENTER; textSize = 10f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private var progress = initialProgress.coerceIn(0, 100)
    private var completed = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    fun setProgress(value: Int) { completed = false; progress = value.coerceIn(0, 100); postInvalidate() }
    fun setCompleted() { completed = true; progress = 100; postInvalidate() }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width.toFloat(), height.toFloat() - 16f * density).coerceAtLeast(0f)
        val cx = width / 2f
        val cy = size / 2f
        val radius = size * 0.40f
        canvas.drawCircle(cx, cy, size * 0.49f, fill)
        val bounds = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(bounds, -90f, 360f, false, track)
        canvas.drawArc(bounds, -90f, 3.6f * progress, false, arc)
        canvas.drawText(if (completed) "✓" else String.format(Locale.US, "%d%%", progress), cx, cy + text.textSize * 0.35f, text)
        canvas.drawText(if (completed) "Concluído" else "Exportando", cx, height - 2f * density, statusText)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastX = downX
                lastY = downY
                dragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val rawX = event.rawX
                val rawY = event.rawY
                val totalX = rawX - downX
                val totalY = rawY - downY
                if (!dragging && kotlin.math.abs(totalX) + kotlin.math.abs(totalY) > touchSlop) {
                    dragging = true
                    onDrag(totalX, totalY)
                } else if (dragging) {
                    onDrag(rawX - lastX, rawY - lastY)
                }
                lastX = rawX
                lastY = rawY
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging && kotlin.math.abs(event.rawX - downX) + kotlin.math.abs(event.rawY - downY) <= touchSlop) onTap()
                dragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }
        }
        return true
    }
}
