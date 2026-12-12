package com.verticaldl.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.util.UUID

/** Painel de progresso; a exportação pertence ao foreground service, não à Activity. */
class ExportActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_INPUT = "export_input"
        const val EXTRA_TITLE = "export_title"
        const val EXTRA_TITLE_FONT = "export_title_font"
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
        const val EXTRA_VOLUME = "export_volume"
        const val EXTRA_NOISE_REDUCTION = "export_noise_reduction"
        const val EXTRA_TRIM_START = "export_trim_start"
        const val EXTRA_TRIM_END = "export_trim_end"
        const val EXTRA_TIMELINE_SEGMENTS = "export_timeline_segments"
        const val EXTRA_PRESET = "export_preset"
        const val EXTRA_TEXT_COLOR = "export_custom_text_color"
        const val EXTRA_RESOLUTION = "export_resolution"
        const val EXTRA_REOPEN = "export_reopen"
    }

    private lateinit var txtStatus: TextView
    private lateinit var txtPercent: TextView
    private lateinit var txtTitle: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnHome: MaterialButton
    private lateinit var btnBackground: MaterialButton
    private lateinit var btnBubble: MaterialButton
    private lateinit var btnShare: MaterialButton
    private lateinit var btnViewVideo: MaterialButton
    private lateinit var btnDone: MaterialButton
    private var receiverRegistered = false
    private var userCancelled = false
    private var exportedUri: Uri? = null
    private var exportedMime = "video/mp4"
    private var pendingOverlaySettings = false
    private var bubbleEnabled = false
    private var currentTaskId: String? = null
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ExportForegroundService.BROADCAST_UPDATE -> {
                    val value = intent.getIntExtra(ExportForegroundService.EXTRA_PROGRESS, 0).coerceIn(0, 100)
                    val running = intent.getBooleanExtra("running", true)
                    intent.getStringExtra(ExportTaskStore.EXTRA_TASK_ID)?.let { currentTaskId = it }
                    bubbleEnabled = intent.getBooleanExtra(ExportForegroundService.EXTRA_BUBBLE_ENABLED, bubbleEnabled)
                    btnBubble.text = if (bubbleEnabled) "Bolha ativa · toque para ocultar" else "Ativar círculo flutuante (%)"
                    btnBackground.visibility = if (running) View.VISIBLE else View.GONE
                    if (running) {
                        userCancelled = false
                        btnCancel.isEnabled = true
                        progress.visibility = View.VISIBLE
                        txtPercent.visibility = View.VISIBLE
                        btnCancel.visibility = View.VISIBLE
                        btnCancel.text = "Cancelar exportação atual"
                        btnCancel.setOnClickListener { cancelExport() }
                        btnShare.visibility = View.GONE
                        btnViewVideo.visibility = View.GONE
                        btnDone.visibility = View.GONE
                        progress.isIndeterminate = false
                        progress.setProgressCompat(value, true)
                        txtPercent.text = "$value%"
                        txtTitle.text = intent.getStringExtra(ExportForegroundService.EXTRA_TITLE).orEmpty().ifBlank { "Exportando seu vídeo" }
                        txtStatus.text = intent.getStringExtra(ExportForegroundService.EXTRA_STATUS).orEmpty()
                    }
                }
                ExportForegroundService.BROADCAST_FINISHED -> {
                    if (intent.getStringExtra(ExportTaskStore.EXTRA_TASK_ID) == currentTaskId) {
                        exportedUri = intent.getStringExtra(ExportForegroundService.EXTRA_URI)?.let(Uri::parse)
                        exportedMime = intent.getStringExtra(ExportForegroundService.EXTRA_MIME).orEmpty().ifBlank { "video/mp4" }
                        bubbleEnabled = intent.getBooleanExtra(ExportForegroundService.EXTRA_BUBBLE_ENABLED, bubbleEnabled)
                        showFinished()
                    }
                }
                ExportForegroundService.BROADCAST_FAILED -> {
                    if (intent.getStringExtra(ExportTaskStore.EXTRA_TASK_ID) == currentTaskId) {
                        showFailure(intent.getStringExtra(ExportForegroundService.EXTRA_STATUS).orEmpty())
                    }
                }
                ExportForegroundService.BROADCAST_CANCELLED -> {
                    if (intent.getStringExtra(ExportTaskStore.EXTRA_TASK_ID) == currentTaskId) showCancelled()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_export)
        txtStatus = findViewById(R.id.txtExportStatus)
        txtPercent = findViewById(R.id.txtExportPercent)
        txtTitle = findViewById(R.id.txtExportTitle)
        progress = findViewById(R.id.progressExportPage)
        btnCancel = findViewById(R.id.btnCancelarExportacao)
        btnHome = findViewById(R.id.btnExportHome)
        btnBackground = findViewById(R.id.btnExportBackground)
        btnBubble = findViewById(R.id.btnExportBubble)
        btnShare = findViewById(R.id.btnShareExport)
        btnViewVideo = findViewById(R.id.btnViewExportedVideo)
        btnDone = findViewById(R.id.btnFinishExport)
        currentTaskId = intent.getStringExtra(ExportTaskStore.EXTRA_TASK_ID)

        btnCancel.setOnClickListener { cancelExport() }
        btnHome.setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        btnBackground.setOnClickListener { moveTaskToBack(true) }
        btnBubble.setOnClickListener { toggleBubble() }
        btnShare.setOnClickListener { showShareOptions() }
        btnViewVideo.setOnClickListener { openExportedVideo() }
        btnDone.setOnClickListener { finish() }

        if (savedInstanceState == null && !intent.getBooleanExtra(EXTRA_REOPEN, false)) {
            startExportRequest(intent)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REOPEN, false)) {
            currentTaskId = intent.getStringExtra(ExportTaskStore.EXTRA_TASK_ID) ?: currentTaskId
            ContextCompat.startForegroundService(this, Intent(this, ExportForegroundService::class.java).setAction(ExportForegroundService.ACTION_QUERY))
        } else {
            startExportRequest(intent)
        }
    }

    private fun startExportRequest(request: Intent) {
        val id = request.getStringExtra(ExportTaskStore.EXTRA_TASK_ID).orEmpty().ifBlank { UUID.randomUUID().toString() }
        currentTaskId = id
        val serviceIntent = Intent(this, ExportForegroundService::class.java).apply {
            action = ExportForegroundService.ACTION_START
            putExtras(request)
            putExtra(ExportTaskStore.EXTRA_TASK_ID, id)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(ExportForegroundService.BROADCAST_UPDATE)
            addAction(ExportForegroundService.BROADCAST_FINISHED)
            addAction(ExportForegroundService.BROADCAST_FAILED)
            addAction(ExportForegroundService.BROADCAST_CANCELLED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        ContextCompat.startForegroundService(this, Intent(this, ExportForegroundService::class.java).setAction(ExportForegroundService.ACTION_QUERY))
    }

    override fun onResume() {
        super.onResume()
        if (pendingOverlaySettings) {
            pendingOverlaySettings = false
            if (Settings.canDrawOverlays(this)) {
                bubbleEnabled = true
                btnBubble.text = "Bolha ativa · toque para ocultar"
                startService(Intent(this, ExportForegroundService::class.java).setAction(ExportForegroundService.ACTION_ENABLE_BUBBLE))
            }
        }
    }

    private fun toggleBubble() {
        if (bubbleEnabled) {
            bubbleEnabled = false
            btnBubble.text = "Ativar círculo flutuante (%)"
            if (exportedUri != null) btnBubble.visibility = View.GONE
            startService(Intent(this, ExportForegroundService::class.java).setAction(ExportForegroundService.ACTION_HIDE_BUBBLE))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            pendingOverlaySettings = true
            Toast.makeText(this, "Permita ‘Exibir sobre outros apps’ para mostrar o círculo de progresso.", Toast.LENGTH_LONG).show()
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }.onFailure { pendingOverlaySettings = false }
            return
        }
        bubbleEnabled = true
        btnBubble.text = "Bolha ativa · toque para ocultar"
        startService(Intent(this, ExportForegroundService::class.java).setAction(ExportForegroundService.ACTION_ENABLE_BUBBLE))
    }

    private fun cancelExport() {
        userCancelled = true
        btnCancel.isEnabled = false
        btnCancel.text = "Cancelando…"
        txtStatus.text = "Interrompendo a exportação…"
        startService(Intent(this, ExportForegroundService::class.java).setAction(ExportForegroundService.ACTION_CANCEL))
    }

    private fun showFinished() {
        progress.setProgressCompat(100, true)
        txtPercent.text = "100%"
        txtStatus.text = "Exportação concluída. Vídeo salvo na galeria."
        txtTitle.text = "Vídeo pronto!"
        progress.visibility = View.GONE
        txtPercent.visibility = View.GONE
        btnCancel.visibility = View.GONE
        btnBackground.visibility = View.GONE
        btnBubble.visibility = if (bubbleEnabled) View.VISIBLE else View.GONE
        btnBubble.text = if (bubbleEnabled) "Desativar círculo flutuante (%)" else "Ativar círculo flutuante (%)"
        btnShare.visibility = View.VISIBLE
        btnViewVideo.visibility = View.VISIBLE
        btnDone.visibility = View.VISIBLE
    }

    private fun showFailure(message: String) {
        txtStatus.text = message.ifBlank { "Falha na exportação." }
        txtPercent.text = "Falhou"
        btnCancel.text = "Voltar ao editor"
        btnCancel.isEnabled = true
        btnCancel.setOnClickListener { finish() }
        btnBackground.visibility = View.GONE
        btnBubble.visibility = View.GONE
    }

    private fun showCancelled() {
        txtStatus.text = "Exportação cancelada."
        txtPercent.text = "Cancelado"
        btnCancel.text = "Voltar ao editor"
        btnCancel.isEnabled = true
        btnCancel.setOnClickListener { finish() }
        btnBackground.visibility = View.GONE
        btnBubble.visibility = View.GONE
    }

    private fun showShareOptions() {
        val uri = exportedUri ?: return
        ShareHelper.show(this, uri, exportedMime, "Vídeo pronto! Compartilhar em:")
    }

    private fun openExportedVideo() {
        val uri = exportedUri ?: return
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, exportedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(viewIntent, "Ver vídeo salvo na galeria")) }
            .onFailure { Toast.makeText(this, "Não encontrei um app para reproduzir este vídeo.", Toast.LENGTH_LONG).show() }
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(receiver)
            receiverRegistered = false
        }
        super.onStop()
    }
}
