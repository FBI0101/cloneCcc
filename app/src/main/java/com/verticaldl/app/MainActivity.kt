package com.verticaldl.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

/** Tela inicial simples: baixar um vídeo do YouTube e abrir o editor. */
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FOCUS_DOWNLOAD = "focus_download"
    }

    private val notificationPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        promptOverlayPermissionOnce()
    }

    private lateinit var editUrl: TextInputEditText
    private lateinit var btnDownload: MaterialButton
    private lateinit var btnPaste: MaterialButton
    private lateinit var progress: LinearProgressIndicator
    private lateinit var txtStatus: TextView
    private lateinit var exportTasksList: LinearLayout
    private lateinit var txtExportQueueEmpty: TextView
    private lateinit var btnMyVideos: MaterialButton
    private lateinit var btnTelegram: MaterialButton
    private var busy = false
    private var exportReceiverRegistered = false
    private val taskRows = mutableMapOf<String, ExportTaskRow>()
    private data class ExportTaskRow(
        val card: MaterialCardView,
        val title: TextView,
        val status: TextView,
        val progress: LinearProgressIndicator,
        val favorite: MaterialButton,
        val share: MaterialButton,
    )
    private val exportReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (::exportTasksList.isInitialized) refreshExportTasks()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        editUrl = findViewById(R.id.editUrl)
        btnDownload = findViewById(R.id.btnBaixar)
        btnPaste = findViewById(R.id.btnColar)
        progress = findViewById(R.id.progress)
        txtStatus = findViewById(R.id.txtStatus)
        exportTasksList = findViewById(R.id.exportTasksList)
        txtExportQueueEmpty = findViewById(R.id.txtExportQueueEmpty)
        btnMyVideos = findViewById(R.id.btnMeusVideos)
        btnTelegram = findViewById(R.id.btnTelegram)
        findViewById<TextView>(R.id.txtAppVersion).text = "Versão ${packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()}"
        btnMyVideos.setOnClickListener { startActivity(Intent(this, LibraryActivity::class.java)) }
        btnTelegram.setOnClickListener { abrirTelegram() }
        val navigation = findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNavigation)
        navigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_home -> true
                R.id.nav_download -> { editUrl.requestFocus(); true }
                R.id.nav_cuts -> { startActivity(Intent(this, CutsActivity::class.java)); true }
                R.id.nav_settings -> { showSettings(); true }
                else -> false
            }
        }
        navigation.selectedItemId = R.id.nav_home

        btnPaste.setOnClickListener {
            val clipboard = getSystemService(ClipboardManager::class.java)
            val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            val url = extractYoutubeUrl(text)
            if (url == null) toast("Copie primeiro um link do YouTube") else editUrl.setText(url)
        }
        btnDownload.setOnClickListener { downloadVideo() }

        if (savedInstanceState == null) Engine.cleanCache(applicationContext)
        status("Cole um link do YouTube para começar.")
        if (savedInstanceState == null) requestStartupPermissions()

        lifecycleScope.launch {
            runCatching { Engine.ensureReady(applicationContext) }
                .onFailure { status("O downloader não iniciou: ${it.message}") }
        }
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(ExportForegroundService.BROADCAST_UPDATE)
            addAction(ExportForegroundService.BROADCAST_FINISHED)
            addAction(ExportForegroundService.BROADCAST_FAILED)
            addAction(ExportForegroundService.BROADCAST_CANCELLED)
        }
        ContextCompat.registerReceiver(this, exportReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        exportReceiverRegistered = true
        refreshExportTasks()
    }

    override fun onResume() {
        super.onResume()
        findViewById<com.google.android.material.bottomnavigation.BottomNavigationView>(R.id.bottomNavigation)
            .selectedItemId = R.id.nav_home
        if (::exportTasksList.isInitialized) refreshExportTasks()
    }

    override fun onStop() {
        if (exportReceiverRegistered) {
            unregisterReceiver(exportReceiver)
            exportReceiverRegistered = false
        }
        super.onStop()
    }

    private fun requestStartupPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            promptOverlayPermissionOnce()
        }
    }

    private fun promptOverlayPermissionOnce() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) return
        val prefs = getSharedPreferences("startup_permissions", MODE_PRIVATE)
        if (prefs.getBoolean("overlay_prompted", false)) return
        AlertDialog.Builder(this)
            .setTitle("Ativar círculo de progresso")
            .setMessage("Para mostrar a bolha percentual enquanto você usa outros apps, permita que o VerticalDL apareça sobre outros apps. Isso é opcional; a exportação funciona sem a bolha.")
            .setPositiveButton("Abrir configurações") { _, _ ->
                prefs.edit().putBoolean("overlay_prompted", true).apply()
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }.onFailure { toast("Não foi possível abrir a configuração da bolha") }
            }
            .setNegativeButton("Agora não") { _, _ ->
                prefs.edit().putBoolean("overlay_prompted", true).apply()
            }
            .setOnCancelListener {
                prefs.edit().putBoolean("overlay_prompted", true).apply()
            }
            .show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FOCUS_DOWNLOAD, false) && ::editUrl.isInitialized) editUrl.requestFocus()
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val url = extractYoutubeUrl(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()) ?: return
        editUrl.setText(url)
        downloadVideo()
    }

    private fun extractYoutubeUrl(text: String): String? {
        val candidate = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
            .find(text)?.value?.trimEnd('.', ',', ';', ')', ']', '}', '"', '\'') ?: return null
        val host = runCatching { Uri.parse(candidate).host?.lowercase() }.getOrNull() ?: return null
        val isYoutube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")
        return candidate.takeIf { isYoutube }
    }

    private fun downloadVideo() {
        if (busy) return
        val url = extractYoutubeUrl(editUrl.text?.toString().orEmpty())
            ?: return toast("Cole um link válido do YouTube")

        setBusy(true)
        lifecycleScope.launch {
            try {
                status("Preparando o download...")
                Engine.ensureReady(applicationContext)
                val result = Engine.download(applicationContext, url) { value ->
                    runOnUiThread { setProgress(value, "Baixando... ${value.toInt()}%") }
                }
                status("Download concluído. Abrindo o editor...")
                startActivity(
                    Intent(this@MainActivity, EditorActivity::class.java)
                        .putExtra(EditorActivity.EXTRA_FILE, result.file.absolutePath)
                        .putExtra(EditorActivity.EXTRA_TITLE, result.title),
                )
            } catch (e: Exception) {
                status("Não foi possível baixar: ${Engine.friendlyError(e)}")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        btnDownload.isEnabled = !value
        btnPaste.isEnabled = !value
        progress.visibility = if (value) View.VISIBLE else View.GONE
        if (value) progress.isIndeterminate = true
    }

    private fun setProgress(value: Float, message: String) {
        if (value > 0f) {
            progress.isIndeterminate = false
            progress.setProgressCompat(value.toInt(), true)
        }
        status(message)
    }

    private fun status(message: String) {
        txtStatus.text = message
    }

    private fun abrirTelegram() {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/verticaldl"))) }
            .onFailure { toast("Não foi possível abrir o Telegram") }
    }

    private fun showSettings() {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        AlertDialog.Builder(this)
            .setTitle("Configurações")
            .setMessage("VerticalDL $version\n\nOs cortes locais dividem o vídeo pela duração escolhida e acrescentam o título de cada parte. Não há análise semântica por IA nesta versão.")
            .setPositiveButton("Entendi", null)
            .show()
    }

    private fun refreshExportTasks() {
        if (!::exportTasksList.isInitialized) return
        val tasks = ExportTaskStore.list(this)
        val ids = tasks.mapTo(mutableSetOf()) { it.id }
        taskRows.keys.filterNot { it in ids }.toList().forEach { id ->
            taskRows.remove(id)?.let { row -> (row.card.parent as? LinearLayout)?.removeView(row.card) }
        }
        txtExportQueueEmpty.visibility = if (tasks.isEmpty()) View.VISIBLE else View.GONE
        if (tasks.isEmpty()) txtExportQueueEmpty.text = "As tarefas aparecerão aqui. Você pode continuar usando o app enquanto exporta."

        tasks.forEachIndexed { index, task ->
            val row = taskRows.getOrPut(task.id) { createExportTaskRow(task.id) }
            row.title.text = task.title
            row.status.text = when (task.status) {
                ExportTaskStore.RUNNING -> "Exportando · ${task.progress}%${task.message.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}"
                ExportTaskStore.QUEUED -> "Na fila · aguardando exportação"
                ExportTaskStore.COMPLETED -> "Concluído · salvo na galeria"
                ExportTaskStore.FAILED -> "Falhou · ${task.message}"
                else -> "Cancelado"
            }
            row.status.setTextColor(when (task.status) {
                ExportTaskStore.RUNNING -> 0xFF087F8C.toInt()
                ExportTaskStore.COMPLETED -> 0xFF248548.toInt()
                ExportTaskStore.FAILED -> 0xFFB42318.toInt()
                else -> 0xFF64748B.toInt()
            })
            row.progress.visibility = if (task.status == ExportTaskStore.RUNNING || task.status == ExportTaskStore.QUEUED) View.VISIBLE else View.GONE
            row.progress.setProgressCompat(task.progress, false)
            row.favorite.text = if (task.favorite) "♥" else "♡"
            row.favorite.setTextColor(if (task.favorite) 0xFFD21F3C.toInt() else 0xFF64748B.toInt())
            row.favorite.backgroundTintList = ColorStateList.valueOf(if (task.favorite) 0xFFFFE4E8.toInt() else 0xFFF1F5F9.toInt())
            row.share.visibility = if (task.status == ExportTaskStore.COMPLETED && task.uri.isNotBlank()) View.VISIBLE else View.GONE
            val oldIndex = exportTasksList.indexOfChild(row.card)
            if (oldIndex != index) {
                if (oldIndex >= 0) exportTasksList.removeView(row.card)
                exportTasksList.addView(row.card, index)
            }
        }
    }

    private fun createExportTaskRow(taskId: String): ExportTaskRow {
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(0xFFFFFFFF.toInt())
            strokeWidth = dp(1)
            strokeColor = 0xFFE2E9F3.toInt()
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(10) }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
        }
        val title = TextView(this).apply {
            setTextColor(0xFF17243A.toInt())
            textSize = 15f
            maxLines = 2
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val status = TextView(this).apply {
            setTextColor(0xFF64748B.toInt())
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
        }
        val progress = LinearProgressIndicator(this).apply {
            max = 100
            setPadding(0, dp(6), 0, 0)
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val favorite = MaterialButton(this).apply {
            text = "♡"
            textSize = 19f
            minWidth = dp(48)
            minimumWidth = dp(48)
            insetTop = 0
            insetBottom = 0
        }
        favorite.setOnClickListener {
            ExportTaskStore.toggleFavorite(this@MainActivity, taskId)
            refreshExportTasks()
        }
        val share = MaterialButton(this).apply {
            text = "Compartilhar"
            minWidth = dp(124)
            minimumWidth = dp(124)
            insetTop = 0
            insetBottom = 0
        }
        share.setOnClickListener {
            val task = ExportTaskStore.get(this@MainActivity, taskId) ?: return@setOnClickListener
            if (task.uri.isNotBlank()) ShareHelper.show(this@MainActivity, Uri.parse(task.uri), task.mime, "Compartilhar ${task.title} em:")
        }
        actions.addView(favorite)
        actions.addView(share)
        content.addView(title)
        content.addView(status)
        content.addView(progress)
        content.addView(actions)
        card.addView(content)
        return ExportTaskRow(card, title, status, progress, favorite, share)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
