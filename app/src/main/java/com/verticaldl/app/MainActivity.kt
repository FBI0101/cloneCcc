package com.verticaldl.app

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Tela inicial: recebe links, escolhe o tamanho dos clipes e abre a biblioteca. */
class MainActivity : AppCompatActivity() {

    private lateinit var editUrl: TextInputEditText
    private lateinit var editDuracao: TextInputEditText
    private lateinit var layoutDuracaoCustom: View
    private lateinit var spinnerDuracao: android.widget.Spinner
    private lateinit var rgModo: RadioGroup
    private lateinit var boxOpcoesClipes: View
    private lateinit var btnBaixar: MaterialButton
    private lateinit var btnColar: MaterialButton
    private lateinit var btnBiblioteca: MaterialButton
    private lateinit var btnNovoProjeto: MaterialButton
    private lateinit var progress: LinearProgressIndicator
    private lateinit var txtStatus: TextView

    private var busy = false

    private val escolherVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(::importarVideo)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        editUrl = findViewById(R.id.editUrl)
        editDuracao = findViewById(R.id.editDuracao)
        layoutDuracaoCustom = findViewById(R.id.layoutDuracaoCustom)
        spinnerDuracao = findViewById(R.id.spinnerDuracao)
        rgModo = findViewById(R.id.rgModo)
        boxOpcoesClipes = findViewById(R.id.boxOpcoesClipes)
        btnBaixar = findViewById(R.id.btnBaixar)
        btnColar = findViewById(R.id.btnColar)
        btnBiblioteca = findViewById(R.id.btnBiblioteca)
        btnNovoProjeto = findViewById(R.id.btnNovoProjeto)
        progress = findViewById(R.id.progress)
        txtStatus = findViewById(R.id.txtStatus)
        txtStatus.setTextIsSelectable(true)

        spinnerDuracao.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("30 segundos", "50 segundos", "Personalizado"),
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spinnerDuracao.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                layoutDuracaoCustom.visibility = if (position == 2) View.VISIBLE else View.GONE
            }
        }
        editDuracao.setText("60")

        btnColar.setOnClickListener {
            val cm = getSystemService(ClipboardManager::class.java)
            val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            extractUrl(txt)?.let { editUrl.setText(it) } ?: toast("Nenhum link na área de transferência")
        }
        rgModo.setOnCheckedChangeListener { _, checkedId ->
            val clips = checkedId == R.id.rbModoClipes
            boxOpcoesClipes.visibility = if (clips) View.VISIBLE else View.GONE
            btnBaixar.text = if (clips) "Baixar e dividir em clipes" else "Baixar vídeo inteiro e editar"
        }
        rgModo.check(R.id.rbModoOriginal)
        btnBaixar.setOnClickListener { iniciar() }
        btnBiblioteca.setOnClickListener { abrirBiblioteca() }
        btnNovoProjeto.setOnClickListener { escolherVideo.launch("video/*") }
        findViewById<MaterialButton>(R.id.navInicio).setOnClickListener {
            findViewById<ScrollView>(R.id.homeScroll).smoothScrollTo(0, 0)
        }
        findViewById<MaterialButton>(R.id.navBiblioteca).setOnClickListener { abrirBiblioteca() }

        if (savedInstanceState == null) Engine.cleanCache(applicationContext)
        atualizarBotaoBiblioteca()

        lifecycleScope.launch {
            status("Preparando o downloader...")
            runCatching { Engine.ensureReady(applicationContext) }
                .onFailure { status("Erro ao iniciar: ${it.message}") }
            status("Verificando atualização do yt-dlp...")
            val v = runCatching { Engine.checkAndUpdate(applicationContext) }.getOrNull()
            if (!busy) status("Pronto. Cole um link ou compartilhe um vídeo para cá." + (v?.let { "\n(yt-dlp $it)" } ?: ""))
        }

        handleShare(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::btnBiblioteca.isInitialized) atualizarBotaoBiblioteca()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND) {
            val url = extractUrl(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()) ?: return
            editUrl.setText(url)
            iniciar()
        }
    }

    private fun extractUrl(text: String): String? = Regex("""https?://\S+""").find(text)?.value

    private fun duracaoEscolhidaSegundos(): Int? = when (spinnerDuracao.selectedItemPosition) {
        0 -> 30
        1 -> 50
        else -> editDuracao.text?.toString()?.trim()?.toIntOrNull()?.takeIf { it in 5..600 }
    }

    private fun iniciar() {
        if (busy) return
        val url = extractUrl(editUrl.text?.toString().orEmpty())
            ?: return toast("Cole um link válido")
        val separarEmClipes = rgModo.checkedRadioButtonId == R.id.rbModoClipes
        val duracao = if (separarEmClipes) duracaoEscolhidaSegundos() else null
        if (separarEmClipes && duracao == null) {
            return toast("Informe uma duração entre 5 e 600 segundos")
        }

        setBusy(true)
        lifecycleScope.launch {
            try {
                status("Baixando o vídeo...")
                val dl = Engine.download(applicationContext, url) { p ->
                    runOnUiThread { setProgress(p, "Baixando... ${p.toInt()}%") }
                }
                if (separarEmClipes) {
                    status("Criando clipes de até ${duracao}s...")
                    val clips = ClipLibrary.splitAndSave(applicationContext, dl.file, dl.title, duracao!!) { p ->
                        runOnUiThread { setProgress(p, "Criando clipes... ${p.toInt()}%") }
                    }
                    atualizarBotaoBiblioteca()
                    status("${clips.size} clipe(s) salvo(s) na biblioteca.")
                    startActivity(Intent(this@MainActivity, LibraryActivity::class.java))
                } else {
                    status("Download concluído. Abrindo editor...")
                    startActivity(
                        Intent(this@MainActivity, EditorActivity::class.java)
                            .putExtra(EditorActivity.EXTRA_FILE, dl.file.absolutePath)
                            .putExtra(EditorActivity.EXTRA_TITLE, dl.title)
                    )
                    status("Pronto. Cole outro link quando quiser.")
                }
            } catch (e: Exception) {
                status("Erro: " + Engine.friendlyError(e))
            } finally {
                setBusy(false)
            }
        }
    }

    private fun abrirBiblioteca() {
        startActivity(Intent(this, LibraryActivity::class.java))
    }

    private fun importarVideo(uri: Uri) {
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            try {
                status("Importando vídeo...")
                val title = nomeDoVideo(uri)
                val file = withContext(Dispatchers.IO) {
                    val ext = MimeTypeMap.getSingleton()
                        .getExtensionFromMimeType(contentResolver.getType(uri)) ?: "mp4"
                    val folder = File(filesDir, "VerticalDL/imported").apply { mkdirs() }
                    val destination = File(folder, "project_${System.currentTimeMillis()}.$ext")
                    val input = contentResolver.openInputStream(uri) ?: error("Não consegui abrir este vídeo.")
                    input.use { source -> destination.outputStream().use { source.copyTo(it) } }
                    destination
                }
                startActivity(Intent(this@MainActivity, EditorActivity::class.java)
                    .putExtra(EditorActivity.EXTRA_FILE, file.absolutePath)
                    .putExtra(EditorActivity.EXTRA_TITLE, title))
            } catch (e: Exception) {
                status("Não consegui importar o vídeo: ${e.message}")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun nomeDoVideo(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.substringBeforeLast('.') else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Novo projeto"

    private fun atualizarBotaoBiblioteca() {
        btnBiblioteca.text = "Biblioteca (${ClipLibrary.list(applicationContext).size})"
    }

    private fun setBusy(b: Boolean) {
        busy = b
        btnBaixar.isEnabled = !b
        btnColar.isEnabled = !b
        btnNovoProjeto.isEnabled = !b
        progress.visibility = if (b) View.VISIBLE else View.INVISIBLE
        if (b) progress.isIndeterminate = true
    }

    private fun setProgress(p: Float, msg: String) {
        if (p > 0f) {
            progress.isIndeterminate = false
            progress.setProgressCompat(p.toInt(), true)
        }
        txtStatus.text = msg
    }

    private fun status(msg: String) { txtStatus.text = msg }
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
