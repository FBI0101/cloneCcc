package com.verticaldl.app

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

/** Tela inicial simples: baixar um vídeo do YouTube e abrir o editor. */
class MainActivity : AppCompatActivity() {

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
    private lateinit var btnMyVideos: MaterialButton
    private lateinit var btnTelegram: MaterialButton
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        editUrl = findViewById(R.id.editUrl)
        btnDownload = findViewById(R.id.btnBaixar)
        btnPaste = findViewById(R.id.btnColar)
        progress = findViewById(R.id.progress)
        txtStatus = findViewById(R.id.txtStatus)
        btnMyVideos = findViewById(R.id.btnMeusVideos)
        btnTelegram = findViewById(R.id.btnTelegram)
        findViewById<TextView>(R.id.txtAppVersion).text = "Versão ${packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()}"
        btnMyVideos.setOnClickListener { startActivity(Intent(this, LibraryActivity::class.java)) }
        btnTelegram.setOnClickListener { abrirTelegram() }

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

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
