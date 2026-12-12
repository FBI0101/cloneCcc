package com.verticaldl.app

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri as AndroidUri
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.MotionEvent
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import java.io.File

/** Editor enxuto: recorte, formato de saída, texto, nitidez e fundo. */
class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE = "file"
        const val EXTRA_TITLE = "title"

        private val TEXT_COLORS = listOf(Color.WHITE, Color.BLACK, Color.YELLOW, Color.RED, Color.rgb(255, 112, 67), Color.rgb(255, 193, 7), Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.rgb(255, 105, 180))
        private const val TELEGRAM_URL = "https://t.me/verticaldl"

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

    private data class CropOption(val label: String, val ratio: Float?, val manual: Boolean = false)

    private val cropOptions = listOf(
        CropOption("Original", null),
        CropOption("3:4 · retrato", 3f / 4f),
        CropOption("1:1 · quadrado", 1f),
        CropOption("4:3 · paisagem", 4f / 3f),
        CropOption("9:16 · vertical", 9f / 16f),
        CropOption("16:9 · horizontal", 16f / 9f),
        CropOption("Livre · arraste para ajustar", null, manual = true),
    )

    private lateinit var file: File
    private lateinit var preview: ImageView
    private lateinit var txtProjectTitle: TextView
    private lateinit var txtStatus: TextView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var btnExportar: MaterialButton
    private lateinit var btnTemplates: MaterialButton
    private lateinit var spinnerFormato: Spinner
    private lateinit var spinnerRecorte: Spinner
    private lateinit var spinnerFonte: Spinner
    private lateinit var spinnerFiltro: Spinner
    private lateinit var spinnerResolucao: Spinner
    private lateinit var paletaTexto: LinearLayout
    private lateinit var edtTexto: TextInputEditText
    private lateinit var timeline: TimelineStripView
    private lateinit var txtTimelinePosition: TextView
    private lateinit var spinnerTransicaoTimeline: Spinner
    private lateinit var sldDuracaoTransicao: Slider
    private lateinit var txtDuracaoTransicao: TextView
    private lateinit var txtTransicaoTimelineHint: TextView
    private lateinit var sldTamanhoTexto: Slider
    private lateinit var txtNitidez: TextView
    private lateinit var sldNitidez: Slider
    private lateinit var rgTipoFundo: RadioGroup
    private lateinit var btnEscolherFoto: MaterialButton
    private lateinit var paletaCores: LinearLayout
    private lateinit var scrollCores: View

    private var sourceFrame: Bitmap? = null
    private var seekPreviewFrame: Bitmap? = null
    private var seekPreviewJob: Job? = null
    private var seekPreviewRequestId = 0
    private var timelineFrames: List<Bitmap> = emptyList()
    private val timelineSegments = mutableListOf<TimelineSegment>()
    private val undoTimeline = ArrayDeque<List<TimelineSegment>>()
    private val redoTimeline = ArrayDeque<List<TimelineSegment>>()
    private var selectedSegmentId: Long? = null
    private var timelineEdited = false
    private var nextSegmentId = 2L
    private var previewBitmap: Bitmap? = null
    private var backgroundBitmap: Bitmap? = null
    private var backgroundUri: Uri? = null
    private var durationMs = 0L
    private var hasAudio = true
    private var outputFormat = OutputFormat.VERTICAL_9_16
    private var crop = RectF(0f, 0f, 1f, 1f)
    private var cropPresetIndex = 0
    private var backgroundMode = Fundo.COR
    private var backgroundColor = Color.BLACK
    private var templatePhotoFile: File? = null
    private var textColor = Color.WHITE
    private var titleFont = TitleFont.PADRAO
    private var selectedPreset = Preset.ORIGINAL
    private var outputResolution = OutputResolution.RAPIDA_720
    private var titlePosX = 0.5f
    private var titlePosY = 0.06f
    private var titleDragStartX = 0f
    private var titleDragStartY = 0f
    private var titleDragStartPosX = 0.5f
    private var titleDragStartPosY = 0.06f
    private var busy = false
    private var photoLoading = false
    private var photoLoadId = 0
    private var applyingTemplate = false
    private var applyingTimelineControls = false
    private var formatSpinnerListener: AdapterView.OnItemSelectedListener? = null
    private var cropSpinnerListener: AdapterView.OnItemSelectedListener? = null
    private var filterSpinnerListener: AdapterView.OnItemSelectedListener? = null
    private var resolutionSpinnerListener: AdapterView.OnItemSelectedListener? = null
    private var fontSpinnerListener: AdapterView.OnItemSelectedListener? = null
    private var transitionSpinnerListener: AdapterView.OnItemSelectedListener? = null

    private val pickBackground = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            if (backgroundBitmap == null) rgTipoFundo.check(R.id.rbFundoCor)
        } else {
            val photoAlreadySelected = rgTipoFundo.checkedRadioButtonId == R.id.rbFundoFoto
            backgroundUri = uri
            templatePhotoFile = null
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
        btnTemplates.isEnabled = false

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
                timelineFrames = info.frames
                if (sourceFrame == null) error("Não consegui ler um quadro do vídeo.")
                timelineSegments.clear()
                timelineSegments += TimelineSegment(1L, 0L, durationMs)
                selectedSegmentId = 1L
                undoTimeline.clear()
                redoTimeline.clear()
                timeline.durationMs = durationMs
                timeline.frames = timelineFrames
                updateTimeline()
                aplicarRecorteSelecionado(spinnerRecorte.selectedItemPosition)
                btnExportar.isEnabled = true
                btnTemplates.isEnabled = true
                status("")
                seekPreviewAt(0L)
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
        btnTemplates = findViewById(R.id.btnTemplates)
        spinnerFormato = findViewById(R.id.spinnerFormato)
        spinnerRecorte = findViewById(R.id.spinnerRecorte)
        spinnerFonte = findViewById(R.id.spinnerFonteTitulo)
        edtTexto = findViewById(R.id.edtTexto)
        sldTamanhoTexto = findViewById(R.id.sldTamanhoTexto)
        txtNitidez = findViewById(R.id.txtNitidez)
        sldNitidez = findViewById(R.id.sldNitidez)
        rgTipoFundo = findViewById(R.id.rgTipoFundo)
        btnEscolherFoto = findViewById(R.id.btnEscolherFoto)
        paletaCores = findViewById(R.id.paletaCores)
        scrollCores = findViewById(R.id.scrollCores)
        spinnerFiltro = findViewById(R.id.spinnerFiltro)
        spinnerResolucao = findViewById(R.id.spinnerResolucao)
        paletaTexto = findViewById(R.id.paletaTexto)
        timeline = findViewById(R.id.timelineEditor)
        txtTimelinePosition = findViewById(R.id.txtTimelinePosition)
        spinnerTransicaoTimeline = findViewById(R.id.spinnerTransicaoTimeline)
        sldDuracaoTransicao = findViewById(R.id.sldDuracaoTransicao)
        txtDuracaoTransicao = findViewById(R.id.txtDuracaoTransicao)
        txtTransicaoTimelineHint = findViewById(R.id.txtTransicaoTimelineHint)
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
        spinnerFiltro.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, Preset.values().map { it.nome })
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spinnerResolucao.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, OutputResolution.values().map { it.label })
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spinnerResolucao.setSelection(0)
        spinnerTransicaoTimeline.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            SegmentTransition.values().map { it.label },
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        spinnerFonte.adapter = object : ArrayAdapter<TitleFont>(this, android.R.layout.simple_spinner_item, TitleFont.values()) {
            private fun fontView(position: Int, recycled: View?): View {
                val font = getItem(position) ?: TitleFont.PADRAO
                val label = (recycled as? TextView) ?: TextView(this@EditorActivity).apply {
                    textSize = 16f
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                label.text = font.label
                label.typeface = font.resolve(this@EditorActivity)
                label.setTextColor(Color.WHITE)
                return label
            }

            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                fontView(position, convertView)

            override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                fontView(position, convertView).apply { setBackgroundColor(0xFF25252D.toInt()) }
        }
        spinnerFonte.setSelection(TitleFont.values().indexOf(titleFont), false)

        formatSpinnerListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingTemplate) return
                val formats = OutputFormat.values()
                if (position !in formats.indices) return
                outputFormat = formats[position]
                val uri = backgroundUri
                when {
                    backgroundMode != Fundo.IMAGEM -> atualizarPrevia()
                    uri != null -> loadBackgroundForFormat(uri)
                    templatePhotoFile != null -> loadBackgroundFromTemplate(templatePhotoFile!!)
                    else -> atualizarPrevia()
                }
            }
        }
        spinnerFormato.onItemSelectedListener = formatSpinnerListener

        cropSpinnerListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingTemplate) return
                val option = cropOptions.getOrNull(position) ?: return
                cropPresetIndex = position
                if (option.manual && sourceFrame != null) abrirRecorteLivre()
                else {
                    aplicarRecorteSelecionado(position)
                    atualizarPrevia()
                }
            }
        }
        spinnerRecorte.onItemSelectedListener = cropSpinnerListener
        filterSpinnerListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingTemplate) return
                selectedPreset = Preset.values().getOrElse(position) { Preset.ORIGINAL }
                atualizarPrevia()
            }
        }
        spinnerFiltro.onItemSelectedListener = filterSpinnerListener
        resolutionSpinnerListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingTemplate) return
                outputResolution = OutputResolution.values().getOrElse(position) { OutputResolution.RAPIDA_720 }
                findViewById<TextView>(R.id.txtNotaResolucao).text = outputResolution.note
            }
        }
        spinnerResolucao.onItemSelectedListener = resolutionSpinnerListener

        fontSpinnerListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingTemplate) return
                titleFont = TitleFont.values().getOrElse(position) { TitleFont.PADRAO }
                atualizarPrevia()
            }
        }
        spinnerFonte.onItemSelectedListener = fontSpinnerListener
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
        paletaTexto.removeAllViews()
        TEXT_COLORS.forEachIndexed { index, color ->
            val swatch = View(this).apply {
                contentDescription = "Cor de texto ${index + 1}"
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(9) }
                setOnClickListener { textColor = color; pintarPaletaTexto(); atualizarPrevia() }
            }
            paletaTexto.addView(swatch)
        }
        pintarPaletaTexto()
    }

    private fun setupEventos() {
        findViewById<MaterialButton>(R.id.btnFecharEditor).setOnClickListener { finish() }
        btnExportar.setOnClickListener { exportar() }
        btnTemplates.setOnClickListener { abrirTemplates() }
        btnEscolherFoto.setOnClickListener { abrirSeletorDeFoto() }
        findViewById<MaterialButton>(R.id.btnRecorteLivre).setOnClickListener { abrirRecorteLivre() }
        timeline.onSeekPosition = { timeMs ->
            selectedSegmentId = timelineSegments.firstOrNull { timeMs >= it.startMs && timeMs <= it.endMs }?.id
            timeline.selectedSegmentId = selectedSegmentId
            txtTimelinePosition.text = "Ponto: ${formatTime(timeMs)} · ${timelineSegments.size} trecho(s)"
            seekPreviewAt(timeMs)
            updateTransitionControls()
        }
        timeline.onSegmentSelected = { segment ->
            selectedSegmentId = segment.id
            timeline.selectedSegmentId = segment.id
            updateTransitionControls()
        }
        findViewById<MaterialButton>(R.id.btnTrimAntes).setOnClickListener { trimBeforePlayhead() }
        findViewById<MaterialButton>(R.id.btnTrimDepois).setOnClickListener { trimAfterPlayhead() }
        findViewById<MaterialButton>(R.id.btnSplitTimeline).setOnClickListener { splitAtPlayhead() }
        findViewById<MaterialButton>(R.id.btnRemoveSegment).setOnClickListener { removeSelectedSegment() }
        findViewById<MaterialButton>(R.id.btnZoomTimelineIn).setOnClickListener { timeline.zoomBy(1.5f) }
        findViewById<MaterialButton>(R.id.btnZoomTimelineOut).setOnClickListener { timeline.zoomBy(1f / 1.5f) }
        findViewById<MaterialButton>(R.id.btnUndoTimeline).setOnClickListener { undoTimelineEdit() }
        findViewById<MaterialButton>(R.id.btnRedoTimeline).setOnClickListener { redoTimelineEdit() }

        transitionSpinnerListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (applyingTimelineControls) return
                val transition = SegmentTransition.values().getOrElse(position) { SegmentTransition.NONE }
                setTransitionForSelectedClip(transition, sldDuracaoTransicao.value.toLong())
            }
        }
        spinnerTransicaoTimeline.onItemSelectedListener = transitionSpinnerListener
        txtDuracaoTransicao.text = "Duração: ${sldDuracaoTransicao.value.toInt()} ms"
        sldDuracaoTransicao.addOnChangeListener { _, value, fromUser ->
            txtDuracaoTransicao.text = "Duração: ${value.toInt()} ms"
            if (fromUser && !applyingTimelineControls) {
                val transition = SegmentTransition.values().getOrElse(spinnerTransicaoTimeline.selectedItemPosition) { SegmentTransition.NONE }
                if (transition != SegmentTransition.NONE) setTransitionForSelectedClip(transition, value.toLong(), recordUndo = false)
            }
        }
        sldDuracaoTransicao.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                val index = timelineSegments.indexOfFirst { it.id == selectedSegmentId }
                if (index in 0 until timelineSegments.lastIndex) saveTimelineUndo()
            }
            override fun onStopTrackingTouch(slider: Slider) = Unit
        })

        rgTipoFundo.setOnCheckedChangeListener { _, checkedId ->
            if (applyingTemplate) return@setOnCheckedChangeListener
            when (checkedId) {
                R.id.rbFundoFoto -> {
                    backgroundMode = Fundo.IMAGEM
                    btnEscolherFoto.visibility = View.VISIBLE
                    scrollCores.visibility = View.GONE
                    val uri = backgroundUri
                    when {
                        uri != null -> loadBackgroundForFormat(uri)
                        templatePhotoFile != null -> loadBackgroundFromTemplate(templatePhotoFile!!)
                        else -> abrirSeletorDeFoto()
                    }
                }
                R.id.rbFundoDesfocado -> {
                    backgroundMode = Fundo.DESFOCADO
                    btnEscolherFoto.visibility = View.GONE
                    scrollCores.visibility = View.GONE
                    atualizarPrevia()
                }
                else -> {
                    backgroundMode = Fundo.COR
                    btnEscolherFoto.visibility = View.GONE
                    scrollCores.visibility = View.VISIBLE
                    atualizarPrevia()
                }
            }
        }

        edtTexto.doAfterTextChanged { if (!applyingTemplate) atualizarPrevia() }
        sldTamanhoTexto.addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            findViewById<TextView>(R.id.txtTamanhoTexto).text = "Tamanho do texto: ${value.toInt()}"
            atualizarPrevia()
        }
        sldNitidez.addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            txtNitidez.text = "Nitidez: ${value.toInt()}%"
            atualizarPrevia()
        }
        val brightness = findViewById<Slider>(R.id.sldBrilho)
        brightness.addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            findViewById<TextView>(R.id.txtBrilho).text = "Brilho: ${value.toInt()}"
            atualizarPrevia()
        }
        val saturation = findViewById<Slider>(R.id.sldSaturacao)
        saturation.addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            findViewById<TextView>(R.id.txtSaturacao).text = "Saturação: ${value.toInt()}%"
            atualizarPrevia()
        }
        findViewById<Slider>(R.id.sldVolume).addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            findViewById<TextView>(R.id.txtVolume).text = "Volume: ${value.toInt()}%"
        }
        findViewById<Slider>(R.id.sldReducaoRuido).addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            findViewById<TextView>(R.id.txtReducaoRuido).text = if (value < 0.5f) "Redução de ruído: desligada" else "Redução de ruído: ${value.toInt()} dB"
        }
        val contrast = findViewById<Slider>(R.id.sldContraste)
        contrast.addOnChangeListener { _, value, _ ->
            if (applyingTemplate) return@addOnChangeListener
            findViewById<TextView>(R.id.txtContraste).text = "Contraste: ${value.toInt()}%"
            atualizarPrevia()
        }
        findViewById<MaterialButton>(R.id.btnTelegramEditor).setOnClickListener {
            runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, AndroidUri.parse(TELEGRAM_URL))) }
                .onFailure { toast("Não foi possível abrir o Telegram") }
        }
        preview.setOnTouchListener { _, event -> moverTextoNaPrevia(event) }
    }

    private fun moverTextoNaPrevia(event: MotionEvent): Boolean {
        if (edtTexto.text.isNullOrBlank()) return false
        val outputSize = outputFormat.previewSize()
        val contentW = (preview.width - preview.paddingLeft - preview.paddingRight).coerceAtLeast(1)
        val contentH = (preview.height - preview.paddingTop - preview.paddingBottom).coerceAtLeast(1)
        val scale = minOf(contentW.toFloat() / outputSize.first, contentH.toFloat() / outputSize.second)
        val shownW = outputSize.first * scale
        val shownH = outputSize.second * scale
        val left = preview.paddingLeft + (contentW - shownW) / 2f
        val top = preview.paddingTop + (contentH - shownH) / 2f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x !in left..(left + shownW) || event.y !in top..(top + shownH)) return false
                titleDragStartX = event.x
                titleDragStartY = event.y
                titleDragStartPosX = titlePosX
                titleDragStartPosY = titlePosY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                titlePosX = (titleDragStartPosX + (event.x - titleDragStartX) / shownW).coerceIn(0f, 1f)
                titlePosY = (titleDragStartPosY + (event.y - titleDragStartY) / shownH).coerceIn(0f, 1f)
                atualizarPrevia()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return false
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

    private fun abrirRecorteLivre() {
        val frame = sourceFrame ?: return
        val view = CropView(this).apply {
            bitmap = frame
            setCrop(crop)
            minimumHeight = dp(300)
        }
        AlertDialog.Builder(this)
            .setTitle("Recorte livre")
            .setMessage("Arraste o quadro para mover e os cantos para redimensionar.")
            .setView(view, dp(12), dp(4), dp(12), dp(4))
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Aplicar") { _, _ ->
                crop.set(view.crop)
                cropPresetIndex = cropOptions.lastIndex
                setSpinnerSelection(spinnerRecorte, cropPresetIndex, cropSpinnerListener)
                atualizarPrevia()
            }
            .show()
            .also { dialog -> dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94f).toInt(), dp(480)) }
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

    private fun loadBackgroundFromTemplate(file: File) {
        val requestId = ++photoLoadId
        photoLoading = true
        btnExportar.isEnabled = false
        status("Ajustando a foto do template…")
        lifecycleScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    VideoLayout.loadCoverImage(file, outputFormat.width, outputFormat.height)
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
                status("Não consegui abrir a foto do template: ${e.message?.take(160)}")
                backgroundMode = Fundo.COR
                templatePhotoFile = null
                rgTipoFundo.check(R.id.rbFundoCor)
            } finally {
                if (requestId == photoLoadId) {
                    photoLoading = false
                    btnExportar.isEnabled = sourceFrame != null && !busy
                }
            }
        }
    }

    private fun abrirTemplates() {
        val templates = EditorTemplateStore.list(this)
        val rows = listOf("＋ Salvar configurações atuais") + templates.map { it.name }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Templates de edição")
            .setItems(rows.toTypedArray()) { _, index ->
                if (index == 0) pedirNomeTemplate() else aplicarTemplate(templates[index - 1])
            }
            .setNegativeButton("Fechar", null)
        if (templates.isNotEmpty()) {
            dialog.setNeutralButton("Excluir") { _, _ -> excluirTemplate(templates) }
        }
        dialog.show()
    }

    private fun pedirNomeTemplate() {
        val input = EditText(this).apply {
            hint = "Nome do template"
            setSingleLine(true)
            setText("Meu template")
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle("Salvar configurações")
            .setMessage("Formato, recorte, nitidez, fundo e texto serão guardados neste aparelho.")
            .setView(input)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Salvar") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty().take(40)
                if (name.isBlank()) toast("Digite um nome para o template") else salvarTemplate(name)
            }
            .show()
    }

    private fun salvarTemplate(name: String) {
        if (photoLoading) return toast("Aguarde a foto de fundo terminar de carregar")
        val template = EditorTemplate(
            name = name,
            outputFormat = outputFormat.name,
            cropPresetIndex = cropPresetIndex,
            cropLeft = crop.left,
            cropTop = crop.top,
            cropRight = crop.right,
            cropBottom = crop.bottom,
            preset = selectedPreset.name,
            sharpness = sldNitidez.value,
            brightnessSlider = findViewById<Slider>(R.id.sldBrilho).value,
            saturationSlider = findViewById<Slider>(R.id.sldSaturacao).value,
            contrastSlider = findViewById<Slider>(R.id.sldContraste).value,
            resolution = outputResolution.name,
            backgroundMode = backgroundMode.name,
            backgroundColor = backgroundColor,
            titleText = edtTexto.text?.toString().orEmpty(),
            titleSize = sldTamanhoTexto.value,
            textColor = textColor,
            titlePosX = titlePosX,
            titlePosY = titlePosY,
            titleFont = titleFont.name,
        )
        val photoUri = backgroundUri
        val sourcePhotoFile = templatePhotoFile
        btnTemplates.isEnabled = false
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    EditorTemplateStore.save(applicationContext, template, photoUri, sourcePhotoFile)
                }
                val count = EditorTemplateStore.list(this@EditorActivity).size
                btnTemplates.text = "Meus templates ($count) · salvar/aplicar"
                toast("Template ‘$name’ salvo neste aparelho")
            } catch (e: Exception) {
                toast("Não consegui salvar o template: ${e.message?.take(140)}")
            } finally {
                btnTemplates.isEnabled = sourceFrame != null && !photoLoading
            }
        }
    }

    private fun excluirTemplate(templates: List<EditorTemplate>) {
        AlertDialog.Builder(this)
            .setTitle("Excluir template")
            .setItems(templates.map { it.name }.toTypedArray()) { _, index ->
                val template = templates[index]
                AlertDialog.Builder(this)
                    .setMessage("Excluir ‘${template.name}’? Esta ação não pode ser desfeita.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Excluir") { _, _ ->
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { EditorTemplateStore.delete(applicationContext, template) }
                                val count = EditorTemplateStore.list(this@EditorActivity).size
                                btnTemplates.text = "Meus templates ($count) · salvar/aplicar"
                                toast("Template excluído")
                            } catch (e: Exception) {
                                toast("Não consegui excluir o template: ${e.message?.take(120)}")
                            }
                        }
                    }
                    .show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun setSpinnerSelection(
        spinner: Spinner,
        position: Int,
        listener: AdapterView.OnItemSelectedListener?,
    ) {
        spinner.onItemSelectedListener = null
        spinner.setSelection(position.coerceIn(0, (spinner.count - 1).coerceAtLeast(0)), false)
        spinner.onItemSelectedListener = listener
    }

    private fun aplicarTemplate(template: EditorTemplate) {
        val format = runCatching { OutputFormat.valueOf(template.outputFormat) }
            .getOrDefault(OutputFormat.VERTICAL_9_16)
        val savedMode = runCatching { Fundo.valueOf(template.backgroundMode) }.getOrDefault(Fundo.COR)
        val mode = if (savedMode == Fundo.TRANSPARENTE) Fundo.COR else savedMode
        val photoFile = if (mode == Fundo.IMAGEM) EditorTemplateStore.photoFile(this, template) else null
        if (mode == Fundo.IMAGEM && photoFile == null) {
            toast("A foto deste template não está disponível. Reescolha a foto do fundo.")
            return
        }

        btnTemplates.isEnabled = false
        lifecycleScope.launch {
            var nextBackground: Bitmap? = null
            var applied = false
            try {
                if (photoFile != null) {
                    nextBackground = withContext(Dispatchers.IO) {
                        VideoLayout.loadCoverImage(photoFile, format.width, format.height)
                    }
                }
                applyingTemplate = true
                outputFormat = format
                setSpinnerSelection(spinnerFormato, OutputFormat.values().indexOf(format), formatSpinnerListener)

                selectedPreset = runCatching { Preset.valueOf(template.preset) }.getOrDefault(Preset.ORIGINAL)
                setSpinnerSelection(spinnerFiltro, Preset.values().indexOf(selectedPreset), filterSpinnerListener)
                outputResolution = runCatching { OutputResolution.valueOf(template.resolution) }
                    .getOrDefault(OutputResolution.RAPIDA_720)
                setSpinnerSelection(spinnerResolucao, OutputResolution.values().indexOf(outputResolution), resolutionSpinnerListener)

                cropPresetIndex = template.cropPresetIndex.coerceIn(0, cropOptions.lastIndex)
                setSpinnerSelection(spinnerRecorte, cropPresetIndex, cropSpinnerListener)
                if (cropPresetIndex == cropOptions.lastIndex) {
                    val left = template.cropLeft.coerceIn(0f, 0.99f)
                    val top = template.cropTop.coerceIn(0f, 0.99f)
                    crop.set(
                        left,
                        top,
                        template.cropRight.coerceIn(left + 0.01f, 1f),
                        template.cropBottom.coerceIn(top + 0.01f, 1f),
                    )
                } else {
                    aplicarRecorteSelecionado(cropPresetIndex)
                }

                sldNitidez.value = template.sharpness.coerceIn(sldNitidez.valueFrom, sldNitidez.valueTo)
                findViewById<Slider>(R.id.sldBrilho).value = template.brightnessSlider.coerceIn(-25f, 25f)
                findViewById<Slider>(R.id.sldSaturacao).value = template.saturationSlider.coerceIn(0f, 200f)
                findViewById<Slider>(R.id.sldContraste).value = template.contrastSlider.coerceIn(50f, 150f)
                sldTamanhoTexto.value = template.titleSize.coerceIn(sldTamanhoTexto.valueFrom, sldTamanhoTexto.valueTo)
                textColor = template.textColor
                titleFont = TitleFont.fromName(template.titleFont)
                setSpinnerSelection(spinnerFonte, TitleFont.values().indexOf(titleFont), fontSpinnerListener)
                titlePosX = template.titlePosX.coerceIn(0f, 1f)
                titlePosY = template.titlePosY.coerceIn(0f, 1f)
                backgroundColor = template.backgroundColor
                backgroundMode = mode
                backgroundUri = null
                templatePhotoFile = photoFile
                rgTipoFundo.check(
                    when (mode) {
                        Fundo.IMAGEM -> R.id.rbFundoFoto
                        Fundo.DESFOCADO -> R.id.rbFundoDesfocado
                        else -> R.id.rbFundoCor
                    },
                )
                btnEscolherFoto.visibility = if (mode == Fundo.IMAGEM) View.VISIBLE else View.GONE
                btnEscolherFoto.text = if (mode == Fundo.IMAGEM) "Trocar foto do fundo" else "Escolher foto do fundo"
                scrollCores.visibility = if (mode == Fundo.COR) View.VISIBLE else View.GONE

                backgroundBitmap?.recycle()
                backgroundBitmap = nextBackground
                nextBackground = null
                findViewById<TextView>(R.id.txtNotaResolucao).text = outputResolution.note
                findViewById<TextView>(R.id.txtTamanhoTexto).text = "Tamanho do texto: ${sldTamanhoTexto.value.toInt()}"
                txtNitidez.text = "Nitidez: ${sldNitidez.value.toInt()}%"
                findViewById<TextView>(R.id.txtBrilho).text = "Brilho: ${findViewById<Slider>(R.id.sldBrilho).value.toInt()}"
                findViewById<TextView>(R.id.txtSaturacao).text = "Saturação: ${findViewById<Slider>(R.id.sldSaturacao).value.toInt()}%"
                findViewById<TextView>(R.id.txtContraste).text = "Contraste: ${findViewById<Slider>(R.id.sldContraste).value.toInt()}%"
                pintarPaleta()
                pintarPaletaTexto()
                applied = true
            } catch (e: Exception) {
                nextBackground?.recycle()
                toast("Não consegui aplicar o template: ${e.message?.take(140)}")
            } finally {
                applyingTemplate = false
                btnTemplates.isEnabled = sourceFrame != null && !photoLoading
            }
            if (applied) {
                atualizarPrevia()
                toast("Template ‘${template.name}’ aplicado")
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

    private fun pintarPaletaTexto() {
        for (index in 0 until paletaTexto.childCount) {
            val color = TEXT_COLORS[index]
            paletaTexto.getChildAt(index).background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(color)
                setStroke(if (color == textColor) dp(3) else dp(1), if (color == textColor) Color.CYAN else Color.GRAY)
            }
        }
    }

    private fun layoutConfig() = LayoutConfig(
        fundo = backgroundMode,
        cor = backgroundColor,
        imagem = backgroundBitmap,
        formato = outputFormat,
        resolution = outputResolution,
    )

    private fun editorEffects() = Ajustes(
        preset = selectedPreset,
        brilho = findViewById<Slider>(R.id.sldBrilho).value / 100f,
        contraste = findViewById<Slider>(R.id.sldContraste).value / 100f,
        saturacao = findViewById<Slider>(R.id.sldSaturacao).value / 100f,
        nitidez = sldNitidez.value / 100f,
        volume = findViewById<Slider>(R.id.sldVolume).value / 100f,
        reducaoRuidoDb = findViewById<Slider>(R.id.sldReducaoRuido).value,
        crop = RectF(crop),
    )

    private fun updateTimeline() {
        timeline.segments = timelineSegments.toList()
        timeline.selectedSegmentId = selectedSegmentId
        timeline.playheadMs = timeline.playheadMs.coerceIn(0L, durationMs)
        txtTimelinePosition.text = "Ponto: ${formatTime(timeline.playheadMs)} · ${timelineSegments.size} trecho(s)"
        timelineEdited = timelineSegments.size != 1 || timelineSegments.firstOrNull()?.let {
            it.startMs != 0L || it.endMs != durationMs || it.transitionAfter != SegmentTransition.NONE
        } == true
        updateHistoryButtons()
        updateTransitionControls()
    }

    private fun saveTimelineUndo() {
        undoTimeline.addLast(timelineSegments.toList())
        while (undoTimeline.size > 50) undoTimeline.removeFirst()
        redoTimeline.clear()
        updateHistoryButtons()
    }

    private fun updateHistoryButtons() {
        findViewById<MaterialButton>(R.id.btnUndoTimeline).isEnabled = undoTimeline.isNotEmpty()
        findViewById<MaterialButton>(R.id.btnRedoTimeline).isEnabled = redoTimeline.isNotEmpty()
    }

    private fun undoTimelineEdit() {
        if (undoTimeline.isEmpty()) return
        redoTimeline.addLast(timelineSegments.toList())
        timelineSegments.clear()
        timelineSegments.addAll(undoTimeline.removeLast())
        selectedSegmentId = timelineSegments.firstOrNull { it.id == selectedSegmentId }?.id ?: timelineSegments.firstOrNull()?.id
        updateTimeline()
        seekPreviewAt(timeline.playheadMs)
    }

    private fun redoTimelineEdit() {
        if (redoTimeline.isEmpty()) return
        undoTimeline.addLast(timelineSegments.toList())
        timelineSegments.clear()
        timelineSegments.addAll(redoTimeline.removeLast())
        selectedSegmentId = timelineSegments.firstOrNull { it.id == selectedSegmentId }?.id ?: timelineSegments.firstOrNull()?.id
        updateTimeline()
        seekPreviewAt(timeline.playheadMs)
    }

    private fun updateTransitionControls() {
        if (!::spinnerTransicaoTimeline.isInitialized) return
        val index = timelineSegments.indexOfFirst { it.id == selectedSegmentId }
        val canApply = index >= 0 && index < timelineSegments.lastIndex
        spinnerTransicaoTimeline.isEnabled = canApply
        sldDuracaoTransicao.isEnabled = canApply
        txtTransicaoTimelineHint.text = if (canApply) {
            "Transição entre este trecho e o próximo"
        } else {
            "Selecione um trecho que tenha outro logo depois para configurar a transição"
        }
        applyingTimelineControls = true
        spinnerTransicaoTimeline.onItemSelectedListener = null
        if (canApply) {
            val segment = timelineSegments[index]
            val transitionIndex = SegmentTransition.values().indexOf(segment.transitionAfter).coerceAtLeast(0)
            spinnerTransicaoTimeline.setSelection(transitionIndex, false)
            sldDuracaoTransicao.value = segment.transitionDurationMs.toFloat()
        } else {
            spinnerTransicaoTimeline.setSelection(0, false)
            sldDuracaoTransicao.value = 450f
        }
        spinnerTransicaoTimeline.onItemSelectedListener = transitionSpinnerListener
        txtDuracaoTransicao.text = "Duração: ${sldDuracaoTransicao.value.toInt()} ms"
        applyingTimelineControls = false
    }

    private fun setTransitionForSelectedClip(
        transition: SegmentTransition,
        durationMs: Long,
        recordUndo: Boolean = true,
    ) {
        val index = timelineSegments.indexOfFirst { it.id == selectedSegmentId }
        if (index !in 0 until timelineSegments.lastIndex) {
            updateTransitionControls()
            return
        }
        val old = timelineSegments[index]
        val updated = old.copy(
            transitionAfter = transition,
            transitionDurationMs = durationMs.coerceIn(200L, 1200L),
        )
        if (old == updated) return
        if (recordUndo) saveTimelineUndo()
        timelineSegments[index] = updated
        updateTimeline()
    }

    private fun formatTime(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000L
        return "%d:%02d".format(total / 60L, total % 60L)
    }

    private fun trimBeforePlayhead() {
        val cut = timeline.playheadMs
        val next = timelineSegments.mapNotNull { segment ->
            val start = maxOf(segment.startMs, cut)
            if (segment.endMs - start < 250L) null else segment.copy(startMs = start)
        }
        if (next.isEmpty()) return toast("O corte apagaria todo o vídeo")
        if (next == timelineSegments) return toast("Mova o ponto da timeline para aparar o início")
        saveTimelineUndo()
        timelineSegments.clear(); timelineSegments.addAll(next)
        selectedSegmentId = timelineSegments.first().id
        timelineEdited = true
        updateTimeline()
    }

    private fun trimAfterPlayhead() {
        val cut = timeline.playheadMs
        val next = timelineSegments.mapNotNull { segment ->
            val end = minOf(segment.endMs, cut)
            if (end - segment.startMs < 250L) null else segment.copy(endMs = end)
        }
        if (next.isEmpty()) return toast("O corte apagaria todo o vídeo")
        if (next == timelineSegments) return toast("Mova o ponto da timeline para aparar o final")
        saveTimelineUndo()
        timelineSegments.clear(); timelineSegments.addAll(next)
        selectedSegmentId = timelineSegments.last().id
        timelineEdited = true
        updateTimeline()
    }

    private fun splitAtPlayhead() {
        val cut = timeline.playheadMs
        val index = timelineSegments.indexOfFirst { cut > it.startMs + 250L && cut < it.endMs - 250L }
        if (index < 0) return toast("Posicione o marcador dentro de um trecho para dividir")
        saveTimelineUndo()
        val segment = timelineSegments[index]
        val left = segment.copy(endMs = cut, transitionAfter = SegmentTransition.NONE)
        val right = TimelineSegment(
            id = nextSegmentId++,
            startMs = cut,
            endMs = segment.endMs,
            transitionAfter = segment.transitionAfter,
            transitionDurationMs = segment.transitionDurationMs,
        )
        timelineSegments[index] = left
        timelineSegments.add(index + 1, right)
        selectedSegmentId = left.id
        timelineEdited = true
        updateTimeline()
        toast("Trecho dividido. Selecione uma parte e toque em Remover parte para excluí-la.")
    }

    private fun removeSelectedSegment() {
        if (timelineSegments.size <= 1) return toast("O vídeo precisa manter pelo menos um trecho")
        val index = timelineSegments.indexOfFirst { it.id == selectedSegmentId }
        if (index < 0) return toast("Toque em um trecho da timeline para selecioná-lo")
        saveTimelineUndo()
        timelineSegments.removeAt(index)
        selectedSegmentId = timelineSegments.getOrNull(index.coerceAtMost(timelineSegments.lastIndex))?.id
        timelineEdited = true
        updateTimeline()
    }

    private fun mergedTimeline(): List<TimelineSegment> = timelineSegments
        .sortedBy { it.startMs }
        .filter { it.endMs - it.startMs >= 100L }

    private fun titleConfig(): TitleConfig {
        val color = when (textColor) {
            Color.BLACK -> CorTitulo.PRETO
            Color.YELLOW -> CorTitulo.AMARELO
            else -> CorTitulo.BRANCO
        }
        return TitleConfig(
            show = !edtTexto.text.isNullOrBlank(),
            text = edtTexto.text?.toString().orEmpty(),
            size = sldTamanhoTexto.value,
            posY = titlePosY,
            posX = titlePosX,
            cor = color,
            customColor = textColor,
            fonte = titleFont,
        )
    }

    private fun seekPreviewAt(timeMs: Long) {
        val requestId = ++seekPreviewRequestId
        seekPreviewJob?.cancel()
        seekPreviewJob = lifecycleScope.launch {
            delay(100L)
            val frame = runCatching {
                withContext(Dispatchers.IO) { Engine.readFrame(file, timeMs.coerceIn(0L, durationMs)) }
            }.getOrNull()
            if (requestId != seekPreviewRequestId || isFinishing) {
                frame?.recycle()
                return@launch
            }
            if (frame != null) {
                seekPreviewFrame?.takeIf { it !== sourceFrame && timelineFrames.none { item -> item === it } }?.recycle()
                seekPreviewFrame = frame
                atualizarPrevia(frame)
            }
        }
    }

    private fun atualizarPrevia(frame: Bitmap? = seekPreviewFrame ?: sourceFrame) {
        val source = frame ?: return
        val effects = editorEffects()
        val processed = try {
            Effects.previewFrame(source, effects, maxW = 720, maxH = 720)
        } catch (e: Exception) {
            status("Não consegui atualizar a prévia: ${e.message}")
            return
        }
        val title = titleConfig()
        val titleBitmap = TitleRenderer.render(title, outputFormat.width, this)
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
                val segments = if (timelineEdited) mergedTimeline() else emptyList()
                val singleSegment = segments.singleOrNull()
                val exportEffects = effects.copy(
                    inicioMs = singleSegment?.startMs ?: 0L,
                    fimMs = singleSegment?.endMs?.takeIf { it < durationMs - 40L } ?: 0L,
                )
                val request = Intent(this@EditorActivity, ExportActivity::class.java)
                    .putExtra(ExportActivity.EXTRA_INPUT, file.absolutePath)
                    .putExtra(ExportActivity.EXTRA_TITLE, title.text)
                    .putExtra(ExportActivity.EXTRA_TITLE_FONT, title.fonte.name)
                    .putExtra(ExportActivity.EXTRA_TITLE_SIZE, title.size)
                    .putExtra(ExportActivity.EXTRA_TITLE_COLOR, title.cor.name)
                    .putExtra(ExportActivity.EXTRA_TITLE_X, title.posX)
                    .putExtra(ExportActivity.EXTRA_TITLE_Y, title.posY)
                    .putExtra(ExportActivity.EXTRA_OUTPUT_FORMAT, outputFormat.name)
                    .putExtra(ExportActivity.EXTRA_CROP_LEFT, effects.crop.left)
                    .putExtra(ExportActivity.EXTRA_CROP_TOP, effects.crop.top)
                    .putExtra(ExportActivity.EXTRA_CROP_RIGHT, effects.crop.right)
                    .putExtra(ExportActivity.EXTRA_CROP_BOTTOM, exportEffects.crop.bottom)
                    .putExtra(ExportActivity.EXTRA_SHARPNESS, exportEffects.nitidez)
                    .putExtra(ExportActivity.EXTRA_BRIGHTNESS, exportEffects.brilho)
                    .putExtra(ExportActivity.EXTRA_CONTRAST, exportEffects.contraste)
                    .putExtra(ExportActivity.EXTRA_SATURATION, exportEffects.saturacao)
                    .putExtra(ExportActivity.EXTRA_VOLUME, exportEffects.volume)
                    .putExtra(ExportActivity.EXTRA_NOISE_REDUCTION, exportEffects.reducaoRuidoDb)
                    .putExtra(ExportActivity.EXTRA_TRIM_START, exportEffects.inicioMs)
                    .putExtra(ExportActivity.EXTRA_TRIM_END, exportEffects.fimMs)
                    .putExtra(
                        ExportActivity.EXTRA_TIMELINE_SEGMENTS,
                        if (segments.size > 1) segments.joinToString(";") {
                            "${it.startMs}:${it.endMs}:${it.transitionAfter.name}:${it.transitionDurationMs}"
                        } else "",
                    )
                    .putExtra(ExportActivity.EXTRA_PRESET, effects.preset.name)
                    .putExtra(ExportActivity.EXTRA_TEXT_COLOR, title.customColor ?: Color.WHITE)
                    .putExtra(ExportActivity.EXTRA_RESOLUTION, outputResolution.name)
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
        seekPreviewRequestId++
        seekPreviewJob?.cancel()
        timelineFrames.forEach { if (!it.isRecycled) it.recycle() }
        seekPreviewFrame?.takeIf { frame -> frame !== sourceFrame && timelineFrames.none { it === frame } }?.let { if (!it.isRecycled) it.recycle() }
        previewBitmap?.recycle()
        backgroundBitmap?.recycle()
    }
}
