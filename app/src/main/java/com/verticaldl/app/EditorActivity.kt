package com.verticaldl.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Editor enxuto: recorte, formato de saída, texto, nitidez e fundo. */
class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE = "file"
        const val EXTRA_TITLE = "title"

        private val BACKGROUND_COLORS = listOf(
            Color.BLACK,
            Color.WHITE,
            Color.DKGRAY,
            Color.rgb(229, 57, 53),
            Color.rgb(255, 193, 7),
            Color.rgb(67, 160, 71),
            Color.rgb(30, 136, 229),
            Color.rgb(142, 36, 170),
            Color.rgb(236, 64, 122),
        )
    }

    private data class CropOption(val label: String, val ratio: Float?)

    private val cropOptions = listOf(
        CropOption("Original", null),
        CropOption("3:4 · retrato", 3f / 4f),
        CropOption("1:1 · quadrado", 1f),
        CropOption("4:3 · paisagem", 4f / 3f),
        CropOption("9:16 · vertical", 9f / 16f),
        CropOption("16:9 · horizontal", 16f / 9f),
    )

    private lateinit var file: File
    private lateinit var preview: ImageView
    private lateinit var txtProjectTitle: TextView
    private lateinit var txtStatus: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var btnExportar: MaterialButton
    private lateinit var spinnerFormato: Spinner
    private lateinit var spinnerRecorte: Spinner
    private lateinit var edtTexto: TextInputEditText
    private lateinit var sldTamanhoTexto: Slider
    private lateinit var txtNitidez: TextView
    private lateinit var sldNitidez: Slider
    private lateinit var rgTipoFundo: RadioGroup
    private lateinit var btnEscolherFoto: MaterialButton
    private lateinit var paletaCores: LinearLayout
    private lateinit var scrollCores: View
    private lateinit var rgCorTexto: RadioGroup

    private var sourceFrame: Bitmap? = null
    private var previewBitmap: Bitmap? = null
    private var backgroundBitmap: Bitmap? = null
    private var backgroundUri: Uri? = null
    private var durationMs = 0L
    private var hasAudio = true
    private var outputFormat = OutputFormat.VERTICAL_9_16
    private var crop = RectF(0f, 0f, 1f, 1f)
    private var backgroundMode = Fundo.COR
    private var backgroundColor = Color.BLACK
    private var busy = false
    private var photoLoading = false
    private var photoLoadId = 0

    private val pickBackground = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            if (backgroundBitmap == null) rgTipoFundo.check(R.id.rbFundoCor)
        } else {
            val photoAlreadySelected = rgTipoFundo.checkedRadioButtonId == R.id.rbFundoFoto
            backgroundUri = uri
            backgroundMode = Fundo.IMAGEM
            rgTipoFundo.check(R.id.rbFundoFoto)
            if (photoAlreadySelected) loadBackgroundForFormat(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        val path = intent.getStringExtra(EXTRA_FILE)
        if (path.isNullOrBlank() || !File(path).isFile) {
            toast("Vídeo não encontrado")
            finish()
            return
        }
        file = File(path)
        bindViews()
        val videoTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { file.nameWithoutExtension }
        txtProjectTitle.text = videoTitle.take(36)
        edtTexto.setText(videoTitle)
        btnExportar.isEnabled = false

        setupFormatos()
        setupPaleta()
        setupEventos()
        status("Lendo vídeo…")

        lifecycleScope.launch {
            try {
                val info = Engine.readInfo(file)
                durationMs = info.durationMs
                hasAudio = info.hasAudio
                sourceFrame = info.frames.getOrNull(info.frames.size / 2) ?: info.frames.firstOrNull()
                info.frames.filter { it !== sourceFrame }.forEach { it.recycle() }
                if (sourceFrame == null) error("Não consegui ler um quadro do vídeo.")
                aplicarRecorteSelecionado(spinnerRecorte.selectedItemPosition)
                btnExportar.isEnabled = true
                status("")
                atualizarPrevia()
            } catch (e: Exception) {
                status("Não consegui abrir o vídeo: ${e.message?.take(250)}")
            }
        }
    }

    private fun bindViews() {
        preview = findViewById(R.id.preview)
        txtProjectTitle = findViewById(R.id.txtProjectTitle)
        txtStatus = findViewById(R.id.txtStatus)
        progress = findViewById(R.id.progressExport)
        btnExportar = findViewById(R.id.btnExportar)
        spinnerFormato = findViewById(R.id.spinnerFormato)
        spinnerRecorte = findViewById(R.id.spinnerRecorte)
        edtTexto = findViewById(R.id.edtTexto)
        sldTamanhoTexto = findViewById(R.id.sldTamanhoTexto)
        txtNitidez = findViewById(R.id.txtNitidez)
        sldNitidez = findViewById(R.id.sldNitidez)
        rgTipoFundo = findViewById(R.id.rgTipoFundo)
        btnEscolherFoto = findViewById(R.id.btnEscolherFoto)
        paletaCores = findViewById(R.id.paletaCores)
        scrollCores = findViewById(R.id.scrollCores)
        rgCorTexto = findViewById(R.id.rgCorTexto)
    }

    private fun setupFormatos() {
        spinnerFormato.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            OutputFormat.values().map { it.label },
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        spinnerRecorte.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            cropOptions.map { it.label },
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        spinnerFormato.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val formats = OutputFormat.values()
                if (position !in formats.indices) return
                outputFormat = formats[position]
                val uri = backgroundUri
                if (backgroundMode == Fundo.IMAGEM && uri != null) loadBackgroundForFormat(uri)
                else atualizarPrevia()
            }
        }

        spinnerRecorte.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                aplicarRecorteSelecionado(position)
                atualizarPrevia()
            }
        }
    }

    private fun setupPaleta() {
        paletaCores.removeAllViews()
        BACKGROUND_COLORS.forEachIndexed { index, color ->
            val swatch = View(this).apply {
                contentDescription = "Cor de fundo ${index + 1}"
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginEnd = dp(9)
                }
                setOnClickListener {
                    backgroundColor = color
                    backgroundMode = Fundo.COR
                    rgTipoFundo.check(R.id.rbFundoCor)
                    pintarPaleta()
                    atualizarPrevia()
                }
            }
            paletaCores.addView(swatch)
        }
        pintarPaleta()
    }

    private fun setupEventos() {
        findViewById<MaterialButton>(R.id.btnFecharEditor).setOnClickListener { finish() }
        btnExportar.setOnClickListener { exportar() }
        btnEscolherFoto.setOnClickListener { abrirSeletorDeFoto() }

        rgTipoFundo.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == R.id.rbFundoFoto) {
                backgroundMode = Fundo.IMAGEM
                btnEscolherFoto.visibility = View.VISIBLE
                scrollCores.visibility = View.GONE
                val uri = backgroundUri
                if (uri == null) abrirSeletorDeFoto() else loadBackgroundForFormat(uri)
            } else {
                backgroundMode = Fundo.COR
                btnEscolherFoto.visibility = View.GONE
                scrollCores.visibility = View.VISIBLE
                atualizarPrevia()
            }
        }

        edtTexto.doAfterTextChanged { atualizarPrevia() }
        sldTamanhoTexto.addOnChangeListener { _, value, _ ->
            findViewById<TextView>(R.id.txtTamanhoTexto).text = "Tamanho do texto: ${value.toInt()}"
            atualizarPrevia()
        }
        sldNitidez.addOnChangeListener { _, value, _ ->
            txtNitidez.text = "Nitidez: ${value.toInt()}%"
            atualizarPrevia()
        }
        rgCorTexto.setOnCheckedChangeListener { _, _ -> atualizarPrevia() }
    }

    private fun abrirSeletorDeFoto() {
        pickBackground.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    private fun aplicarRecorteSelecionado(position: Int) {
        val frame = sourceFrame ?: return
        val ratio = cropOptions.getOrNull(position)?.ratio
        if (ratio == null) {
            crop.set(0f, 0f, 1f, 1f)
            return
        }
        val sourceRatio = frame.width.toFloat() / frame.height
        if (sourceRatio > ratio) {
            val width = (ratio / sourceRatio).coerceIn(0.01f, 1f)
            val left = (1f - width) / 2f
            crop.set(left, 0f, left + width, 1f)
        } else {
            val height = (sourceRatio / ratio).coerceIn(0.01f, 1f)
            val top = (1f - height) / 2f
            crop.set(0f, top, 1f, top + height)
        }
    }

    private fun loadBackgroundForFormat(uri: Uri) {
        val requestId = ++photoLoadId
        photoLoading = true
        btnExportar.isEnabled = false
        status("Ajustando a foto ao formato…")
        lifecycleScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    VideoLayout.loadCoverImage(applicationContext, uri, outputFormat.width, outputFormat.height)
                }
                if (requestId != photoLoadId || isFinishing) {
                    bitmap.recycle()
                    return@launch
                }
                backgroundBitmap?.recycle()
                backgroundBitmap = bitmap
                backgroundMode = Fundo.IMAGEM
                btnEscolherFoto.text = "Trocar foto do fundo"
                status("")
                atualizarPrevia()
            } catch (e: Exception) {
                status("Não consegui carregar a foto: ${e.message?.take(180)}")
                if (backgroundBitmap == null) {
                    backgroundMode = Fundo.COR
                    rgTipoFundo.check(R.id.rbFundoCor)
                }
            } finally {
                if (requestId == photoLoadId) {
                    photoLoading = false
                    btnExportar.isEnabled = sourceFrame != null && !busy
                }
            }
        }
    }

    private fun pintarPaleta() {
        for (index in 0 until paletaCores.childCount) {
            val view = paletaCores.getChildAt(index)
            val color = BACKGROUND_COLORS[index]
            view.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(color)
                val stroke = if (color == backgroundColor && backgroundMode == Fundo.COR) dp(3) else dp(1)
                val border = if (color == backgroundColor && backgroundMode == Fundo.COR) Color.CYAN else Color.GRAY
                setStroke(stroke, border)
            }
        }
    }

    private fun layoutConfig() = LayoutConfig(
        fundo = backgroundMode,
        cor = backgroundColor,
        imagem = backgroundBitmap,
        formato = outputFormat,
    )

    private fun editorEffects() = Ajustes(
        nitidez = sldNitidez.value / 100f,
        crop = RectF(crop),
    )

    private fun titleConfig(): TitleConfig {
        val color = when (rgCorTexto.checkedRadioButtonId) {
            R.id.rbTextoPreto -> CorTitulo.PRETO
            R.id.rbTextoAmarelo -> CorTitulo.AMARELO
            else -> CorTitulo.BRANCO
        }
        return TitleConfig(
            show = !edtTexto.text.isNullOrBlank(),
            text = edtTexto.text?.toString().orEmpty(),
            size = sldTamanhoTexto.value,
            posY = 0.06f,
            cor = color,
        )
    }

    private fun atualizarPrevia() {
        val source = sourceFrame ?: return
        val effects = editorEffects()
        val processed = try {
            Effects.previewFrame(source, effects, maxW = 720, maxH = 720)
        } catch (e: Exception) {
            status("Não consegui atualizar a prévia: ${e.message}")
            return
        }
        val title = titleConfig()
        val titleBitmap = TitleRenderer.render(title, outputFormat.width)
        val size = outputFormat.previewSize()
        val next = try {
            VideoLayout.preview(
                frame = processed,
                cfg = layoutConfig(),
                title = titleBitmap,
                titlePosY = title.posY,
                pw = size.first,
                ph = size.second,
                outW = outputFormat.width,
                outH = outputFormat.height,
            )
        } finally {
            processed.recycle()
            titleBitmap?.recycle()
        }
        preview.setImageBitmap(next)
        previewBitmap?.recycle()
        previewBitmap = next
        pintarPaleta()
    }

    private fun exportar() {
        if (busy) return
        if (photoLoading) return toast("Aguarde o ajuste da foto de fundo")
        val source = sourceFrame ?: return toast("Aguarde a leitura do vídeo terminar")
        if (backgroundMode == Fundo.IMAGEM && backgroundBitmap == null) {
            return toast("Escolha uma foto para o fundo")
        }
        val effects = editorEffects()
        setBusy(true)
        lifecycleScope.launch {
            try {
                val backgroundPath = if (backgroundMode == Fundo.IMAGEM) {
                    withContext(Dispatchers.IO) {
                        val folder = File(cacheDir, "export-requests").apply { mkdirs() }
                        val imageFile = File(folder, "background-${System.currentTimeMillis()}.jpg")
                        val saved = imageFile.outputStream().use { stream ->
                            backgroundBitmap!!.compress(Bitmap.CompressFormat.JPEG, 92, stream)
                        }
                        check(saved) { "Não consegui preparar a foto de fundo." }
                        imageFile.absolutePath
                    }
                } else ""

                val title = titleConfig()
                val request = Intent(this@EditorActivity, ExportActivity::class.java)
                    .putExtra(ExportActivity.EXTRA_INPUT, file.absolutePath)
                    .putExtra(ExportActivity.EXTRA_TITLE, title.text)
                    .putExtra(ExportActivity.EXTRA_TITLE_SIZE, title.size)
                    .putExtra(ExportActivity.EXTRA_TITLE_COLOR, title.cor.name)
                    .putExtra(ExportActivity.EXTRA_OUTPUT_FORMAT, outputFormat.name)
                    .putExtra(ExportActivity.EXTRA_CROP_LEFT, effects.crop.left)
                    .putExtra(ExportActivity.EXTRA_CROP_TOP, effects.crop.top)
                    .putExtra(ExportActivity.EXTRA_CROP_RIGHT, effects.crop.right)
                    .putExtra(ExportActivity.EXTRA_CROP_BOTTOM, effects.crop.bottom)
                    .putExtra(ExportActivity.EXTRA_SHARPNESS, effects.nitidez)
                    .putExtra(ExportActivity.EXTRA_BACKGROUND_MODE, backgroundMode.name)
                    .putExtra(ExportActivity.EXTRA_BACKGROUND_COLOR, backgroundColor)
                    .putExtra(ExportActivity.EXTRA_BACKGROUND_PATH, backgroundPath)
                startActivity(request)
            } catch (e: Exception) {
                status("Não consegui iniciar a exportação: ${e.message?.take(200)}")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        btnExportar.isEnabled = !value && !photoLoading && sourceFrame != null
        progress.visibility = if (value) View.VISIBLE else View.GONE
        if (value) progress.isIndeterminate = false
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
        txtStatus.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        photoLoadId++
        sourceFrame?.recycle()
        previewBitmap?.recycle()
        backgroundBitmap?.recycle()
    }
}
