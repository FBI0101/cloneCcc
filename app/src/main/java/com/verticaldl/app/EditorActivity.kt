package com.verticaldl.app

import android.graphics.Bitmap
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.view.ViewGroup
import com.google.android.material.chip.ChipDrawable
import com.google.android.material.chip.ChipGroup
import com.google.android.material.slider.RangeSlider
import kotlin.math.min
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Tela de edição: prévia e timeline fixas, com ferramentas em painéis inferiores. */
class EditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE = "file"
        const val EXTRA_TITLE = "title"

        private val PALETA = listOf(
            Color.BLACK, Color.WHITE, Color.rgb(128, 128, 128), Color.rgb(229, 57, 53),
            Color.rgb(240, 138, 36), Color.rgb(253, 216, 53), Color.rgb(67, 160, 71),
            Color.rgb(0, 255, 0), Color.rgb(30, 136, 229), Color.rgb(142, 36, 170),
            Color.rgb(236, 64, 122), Color.rgb(109, 76, 65),
        )
    }

    private lateinit var file: File
    private var frames: List<Bitmap> = emptyList()
    private var currentFrame: Bitmap? = null
    private var durationMs = 0L
    private var hasAudio = true
    private var frameIdx = 1

    // Efeitos
    private var preset = Preset.ORIGINAL
    private var transicao = TransicaoVideo.NENHUMA
    private var duracaoTransicaoSeg = 0.6f
    private var inicioMs = 0L
    private var fimMs = 0L
    private val crop = RectF(0f, 0f, 1f, 1f)

    private var fundo = Fundo.COR
    private var cor = Color.BLACK
    private var imagem: Bitmap? = null
    private var titleBmp: Bitmap? = null
    private var busy = false
    private var ultimoVideo: Pair<Uri, String>? = null

    // Views
    private lateinit var preview: ImageView
    private lateinit var previewContainer: FrameLayout
    private lateinit var videoPreview: AspectRatioVideoView
    private lateinit var btnPreviewToggle: MaterialButton
    private lateinit var timelineView: TimelineStripView
    private lateinit var txtTimelineTime: TextView
    private lateinit var btnSplitClip: MaterialButton
    private lateinit var btnDeleteClip: MaterialButton
    private lateinit var btnUndoTimeline: MaterialButton
    private lateinit var chipCor: Chip
    private lateinit var chipDesfocado: Chip
    private lateinit var chipImagem: Chip
    private lateinit var chipTransparente: Chip
    private lateinit var rowCores: View
    private lateinit var paleta: LinearLayout
    private lateinit var btnFoto: MaterialButton
    private lateinit var txtTransparente: View
    private lateinit var sldZoom: Slider
    private lateinit var sldX: Slider
    private lateinit var sldY: Slider
    private lateinit var swTitulo: MaterialSwitch
    private lateinit var boxTitulo: View
    private lateinit var edtTitulo: TextInputEditText
    private lateinit var sldTamanho: Slider
    private lateinit var sldTituloY: Slider
    private lateinit var grpCor: RadioGroup
    private lateinit var chkCaixa: MaterialCheckBox
    private lateinit var progress: LinearProgressIndicator
    private lateinit var txtStatus: TextView
    private lateinit var scrollOptions: ScrollView
    private lateinit var txtProjectTitle: TextView
    private lateinit var txtTitleTrack: TextView
    private lateinit var txtTransitionTrack: TextView
    private lateinit var txtAudioTrack: TextView
    private lateinit var previewDirectory: File
    private lateinit var btnGerar: MaterialButton
    private lateinit var btnSemLayout: MaterialButton
    private lateinit var btnCompartilhar: MaterialButton
    private lateinit var sldTrecho: RangeSlider
    private lateinit var txtTrecho: TextView
    private lateinit var btnRecortar: MaterialButton
    private lateinit var swEspelhar: MaterialSwitch
    private lateinit var chipsFiltro: ChipGroup
    private lateinit var sldBrilho: Slider
    private lateinit var sldContraste: Slider
    private lateinit var sldSaturacao: Slider
    private lateinit var sldNitidez: Slider
    private lateinit var chipsVelocidade: ChipGroup
    private lateinit var sldVolume: Slider
    private lateinit var txtVolume: TextView
    private var renderedPreview: File? = null
    private var previewRevision = 0L
    private var renderedPreviewRevision = -1L
    private val timelineSegments = mutableListOf<TimelineSegment>()
    private val timelineUndo = mutableListOf<List<TimelineSegment>>()
    private var nextSegmentId = 1L
    private var playheadMs = 0L
    private var selectedSegmentId: Long? = null

    private val escolherFoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) {
            if (imagem == null) selecionarFundo(Fundo.COR)
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) { VideoLayout.loadCoverImage(applicationContext, uri) }
                imagem?.recycle()
                imagem = bmp
                selecionarFundo(Fundo.IMAGEM)
            } catch (e: Exception) {
                toast("Não consegui abrir a foto")
                if (imagem == null) selecionarFundo(Fundo.COR)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)

        val path = intent.getStringExtra(EXTRA_FILE)
        if (path == null || !File(path).exists()) {
            toast("Vídeo não encontrado")
            finish()
            return
        }
        file = File(path)
        val videoTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        previewDirectory = File(cacheDir, "editor-preview-${System.currentTimeMillis()}").apply { mkdirs() }

        bindViews()
        configurarPlayerNaPrevia()
        montarPaleta()
        montarFiltros()

        txtProjectTitle.text = videoTitle.ifBlank { file.nameWithoutExtension }.take(32)
        edtTitulo.setText(videoTitle)
        swTitulo.isChecked = videoTitle.isNotBlank()
        boxTitulo.visibility = if (swTitulo.isChecked) View.VISIBLE else View.GONE

        configurarEventos()
        configurarAtalhosFerramentas()
        selecionarFundo(Fundo.COR)

        lifecycleScope.launch {
            mostrarStatus("Lendo vídeo...")
            try {
                val info = Engine.readInfo(file)
                frames = info.frames
                durationMs = info.durationMs
                hasAudio = info.hasAudio
                timelineSegments.clear()
                timelineSegments += TimelineSegment(nextSegmentId++, 0L, durationMs)
                selectedSegmentId = timelineSegments.firstOrNull()?.id
                playheadMs = 0L
                sldVolume.isEnabled = hasAudio
                atualizarVolume()
                atualizarFaixas()
                configurarTrecho()
                frameIdx = 0
                timelineView.frames = frames
                sincronizarTimeline()
                mostrarStatus(null)
                atualizar()
            } catch (e: Exception) {
                mostrarStatus("Erro: ${e.message}")
            }
        }
    }

    private fun bindViews() {
        preview = findViewById(R.id.preview)
        previewContainer = findViewById(R.id.previewContainer)
        btnPreviewToggle = findViewById(R.id.btnPreviewToggle)
        timelineView = findViewById(R.id.timelineStrip)
        txtTimelineTime = findViewById(R.id.txtTimelineTime)
        btnSplitClip = findViewById(R.id.btnSplitClip)
        btnDeleteClip = findViewById(R.id.btnDeleteClip)
        btnUndoTimeline = findViewById(R.id.btnUndoTimeline)
        chipCor = findViewById(R.id.chipCor)
        chipDesfocado = findViewById(R.id.chipDesfocado)
        chipImagem = findViewById(R.id.chipImagem)
        chipTransparente = findViewById(R.id.chipTransparente)
        rowCores = findViewById(R.id.rowCores)
        paleta = findViewById(R.id.paleta)
        btnFoto = findViewById(R.id.btnFoto)
        txtTransparente = findViewById(R.id.txtTransparente)
        sldZoom = findViewById(R.id.sldZoom)
        sldX = findViewById(R.id.sldX)
        sldY = findViewById(R.id.sldY)
        swTitulo = findViewById(R.id.swTitulo)
        boxTitulo = findViewById(R.id.boxTitulo)
        edtTitulo = findViewById(R.id.edtTitulo)
        sldTamanho = findViewById(R.id.sldTamanho)
        sldTituloY = findViewById(R.id.sldTituloY)
        grpCor = findViewById(R.id.grpCor)
        chkCaixa = findViewById(R.id.chkCaixa)
        progress = findViewById(R.id.progress)
        txtStatus = findViewById(R.id.txtStatus)
        scrollOptions = findViewById(R.id.scrollOptions)
        txtProjectTitle = findViewById(R.id.txtProjectTitle)
        txtTitleTrack = findViewById(R.id.txtTitleTrack)
        txtTransitionTrack = findViewById(R.id.txtTransitionTrack)
        txtAudioTrack = findViewById(R.id.txtAudioTrack)
        btnGerar = findViewById(R.id.btnGerar)
        btnSemLayout = findViewById(R.id.btnSemLayout)
        btnCompartilhar = findViewById(R.id.btnCompartilhar)
        sldTrecho = findViewById(R.id.sldTrecho)
        txtTrecho = findViewById(R.id.txtTrecho)
        btnRecortar = findViewById(R.id.btnRecortar)
        swEspelhar = findViewById(R.id.swEspelhar)
        chipsFiltro = findViewById(R.id.chipsFiltro)
        sldBrilho = findViewById(R.id.sldBrilho)
        sldContraste = findViewById(R.id.sldContraste)
        sldSaturacao = findViewById(R.id.sldSaturacao)
        sldNitidez = findViewById(R.id.sldNitidez)
        chipsVelocidade = findViewById(R.id.chipsVelocidade)
        sldVolume = findViewById(R.id.sldVolume)
        txtVolume = findViewById(R.id.txtVolume)
    }

    private fun configurarPlayerNaPrevia() {
        videoPreview = AspectRatioVideoView(this).apply { visibility = View.GONE }
        previewContainer.addView(
            videoPreview,
            1,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                android.view.Gravity.CENTER,
            ),
        )
        preview.setOnClickListener { abrirOuAlternarPrevia() }
        previewContainer.setOnClickListener { abrirOuAlternarPrevia() }
        btnPreviewToggle.setOnClickListener { abrirOuAlternarPrevia() }
        videoPreview.setOnClickListener { abrirOuAlternarPrevia() }
    }

    private fun abrirOuAlternarPrevia() {
        if (busy) return
        if (videoPreview.visibility == View.VISIBLE) {
            if (videoPreview.isPlaying) {
                videoPreview.pause()
                btnPreviewToggle.text = "▶"
                btnPreviewToggle.contentDescription = "Continuar reprodução"
                btnPreviewToggle.visibility = View.VISIBLE
                mostrarStatus("Prévia pausada · toque no vídeo para continuar")
            } else {
                videoPreview.start()
                btnPreviewToggle.visibility = View.GONE
                mostrarStatus("Reproduzindo prévia editada · toque no vídeo para pausar")
            }
            return
        }

        val cached = renderedPreview
        if (cached != null && cached.isFile && renderedPreviewRevision == previewRevision) {
            iniciarReproducaoPrevia(cached)
        } else {
            previsualizarEdicao()
        }
    }

    private fun iniciarReproducaoPrevia(video: File) {
        if (!video.isFile || video.length() <= 0L) {
            mostrarStatus("Arquivo de prévia não encontrado. Toque no vídeo para gerar novamente.")
            return
        }
        videoPreview.stopPlayback()
        preview.visibility = View.GONE
        videoPreview.visibility = View.VISIBLE
        btnPreviewToggle.text = "▶"
        btnPreviewToggle.contentDescription = "Pausar prévia editada"
        btnPreviewToggle.visibility = View.VISIBLE
        videoPreview.setOnPreparedListener { player ->
            player.isLooping = true
            videoPreview.start()
            btnPreviewToggle.visibility = View.GONE
            mostrarStatus("Reproduzindo prévia editada · toque no vídeo para pausar")
        }
        videoPreview.setOnErrorListener { _, _, _ ->
            videoPreview.stopPlayback()
            videoPreview.visibility = View.GONE
            preview.visibility = View.VISIBLE
            btnPreviewToggle.text = "▶"
            btnPreviewToggle.visibility = View.VISIBLE
            mostrarStatus("Não consegui reproduzir a prévia neste formato.")
            true
        }
        videoPreview.setVideoURI(Uri.fromFile(video))
    }

    private fun pararReproducaoPrevia() {
        if (!::videoPreview.isInitialized) return
        if (videoPreview.visibility == View.VISIBLE) videoPreview.stopPlayback()
        videoPreview.visibility = View.GONE
        preview.visibility = View.VISIBLE
        btnPreviewToggle.text = "▶"
        btnPreviewToggle.contentDescription = "Reproduzir prévia editada"
        btnPreviewToggle.visibility = View.VISIBLE
    }

    // ---------------- Cortar / Filtros / Ajustes ----------------

    private fun fmtTempo(ms: Long): String {
        val s = ms / 1000
        val dec = (ms % 1000) / 100
        return "%d:%02d.%d".format(s / 60, s % 60, dec)
    }

    private fun configurarTrecho() {
        val durS = (durationMs / 1000f).coerceAtLeast(0.2f)
        sldTrecho.valueFrom = 0f
        sldTrecho.valueTo = durS
        sldTrecho.values = listOf(0f, durS)
        sldTrecho.setLabelFormatter { v -> fmtTempo((v * 1000).toLong()) }
        sldTrecho.addOnChangeListener { s, _, _ ->
            inicioMs = (s.values[0] * 1000).toLong()
            fimMs = (s.values[1] * 1000).toLong()
            if (fimMs >= durationMs - 50) fimMs = 0L
            atualizarTextoTrecho()
            sincronizarTimeline()
        }
        sldTrecho.addOnSliderTouchListener(object : RangeSlider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: RangeSlider) {}
            override fun onStopTrackingTouch(slider: RangeSlider) { recarregarFrames() }
        })
        atualizarTextoTrecho()
    }

    private fun atualizarTextoTrecho() {
        val fim = if (fimMs <= 0L) durationMs else fimMs
        val inteiro = inicioMs == 0L && fimMs == 0L
        txtTrecho.text = if (inteiro) {
            "Trecho: vídeo inteiro (${fmtTempo(durationMs)})"
        } else {
            "Trecho: ${fmtTempo(inicioMs)} → ${fmtTempo(fim)}  (${fmtTempo(fim - inicioMs)})"
        }
    }

    /** Atualiza as miniaturas para mostrar início/meio/fim do trecho escolhido. */
    private fun recarregarFrames() {
        lifecycleScope.launch {
            runCatching { Engine.readInfo(file, 0L, 0L) }.onSuccess { info ->
                frames = info.frames
                frameIdx = frameIdx.coerceIn(0, frames.lastIndex)
                timelineView.frames = frames
                currentFrame?.recycle()
                currentFrame = null
                atualizar()
            }
        }
    }

    private fun trechosVisiveis(): List<TimelineSegment> {
        val rangeEnd = if (fimMs <= 0L || fimMs > durationMs) durationMs else fimMs
        return timelineSegments.mapNotNull { segment ->
            val start = maxOf(segment.startMs, inicioMs).coerceIn(0L, durationMs)
            val end = minOf(segment.endMs, rangeEnd).coerceIn(0L, durationMs)
            if (end - start < 100L) null else segment.copy(startMs = start, endMs = end)
        }
    }

    private fun sincronizarTimeline() {
        if (!::timelineView.isInitialized || durationMs <= 0L) return
        val visible = trechosVisiveis()
        timelineView.durationMs = durationMs
        timelineView.segments = visible
        timelineView.frames = frames
        timelineView.playheadMs = playheadMs
        timelineView.selectedSegmentId = selectedSegmentId
        val index = visible.indexOfFirst { it.id == selectedSegmentId }
        txtTimelineTime.text = if (index >= 0) {
            "Cursor ${fmtTempo(playheadMs)} · Clipe ${index + 1}/${visible.size}"
        } else {
            "Cursor ${fmtTempo(playheadMs)} · toque num trecho"
        }
        btnDeleteClip.isEnabled = visible.size > 1 && index >= 0
        btnUndoTimeline.isEnabled = timelineUndo.isNotEmpty()
        btnSplitClip.isEnabled = index >= 0
    }

    private fun posicionarCursor(timeMs: Long) {
        playheadMs = timeMs.coerceIn(0L, durationMs)
        val visible = trechosVisiveis()
        val selected = visible.firstOrNull { playheadMs in it.startMs..it.endMs }
            ?: visible.minByOrNull { minOf(kotlin.math.abs(playheadMs - it.startMs), kotlin.math.abs(playheadMs - it.endMs)) }
        selectedSegmentId = selected?.id
        sincronizarTimeline()
        val requestedTime = playheadMs
        lifecycleScope.launch {
            val frame = runCatching { Engine.readFrame(file, requestedTime) }.getOrNull()
            if (frame != null && playheadMs == requestedTime && !isFinishing) {
                currentFrame?.recycle()
                currentFrame = frame
                atualizar(invalidatePreview = false)
            } else {
                frame?.recycle()
            }
        }
    }

    private fun guardarDesfazerTimeline() {
        timelineUndo += timelineSegments.toList()
        if (timelineUndo.size > 30) timelineUndo.removeAt(0)
    }

    private fun dividirNoCursor() {
        val segment = timelineSegments.firstOrNull { it.id == selectedSegmentId }
        if (segment == null || playheadMs <= segment.startMs + 150L || playheadMs >= segment.endMs - 150L) {
            toast("Mova o cursor para dentro do clipe antes de dividir.")
            return
        }
        guardarDesfazerTimeline()
        val index = timelineSegments.indexOfFirst { it.id == segment.id }
        timelineSegments.removeAt(index)
        val left = TimelineSegment(nextSegmentId++, segment.startMs, playheadMs)
        val right = TimelineSegment(nextSegmentId++, playheadMs, segment.endMs)
        timelineSegments.addAll(index, listOf(left, right))
        selectedSegmentId = right.id
        sincronizarTimeline()
    }

    private fun excluirClipeSelecionado() {
        val visible = trechosVisiveis()
        val visibleIndex = visible.indexOfFirst { it.id == selectedSegmentId }
        if (visibleIndex < 0 || visible.size <= 1) {
            toast("Divida o clipe primeiro; não é possível excluir o último trecho.")
            return
        }
        guardarDesfazerTimeline()
        val removeIndex = timelineSegments.indexOfFirst { it.id == selectedSegmentId }
        timelineSegments.removeAt(removeIndex)
        val remaining = trechosVisiveis()
        val next = remaining.getOrNull(visibleIndex.coerceAtMost(remaining.lastIndex)) ?: remaining.first()
        selectedSegmentId = next.id
        playheadMs = next.startMs
        sincronizarTimeline()
        posicionarCursor(playheadMs)
        atualizar()
    }

    private fun desfazerTimeline() {
        if (timelineUndo.isEmpty()) {
            toast("Não há ação para desfazer.")
            return
        }
        val previous = timelineUndo.removeAt(timelineUndo.lastIndex)
        timelineSegments.clear()
        timelineSegments.addAll(previous)
        val visible = trechosVisiveis()
        selectedSegmentId = visible.firstOrNull()?.id
        playheadMs = visible.firstOrNull()?.startMs ?: 0L
        sincronizarTimeline()
        posicionarCursor(playheadMs)
        atualizar()
    }

    private fun montarFiltros() {
        chipsFiltro.removeAllViews()
        Preset.values().forEach { p ->
            val chip = Chip(this).apply {
                setChipDrawable(
                    ChipDrawable.createFromAttributes(
                        this@EditorActivity, null, 0, com.google.android.material.R.style.Widget_Material3_Chip_Filter,
                    )
                )
                text = p.nome
                isCheckable = true
                isChecked = p == preset
                setOnClickListener {
                    preset = p
                    marcarFiltro()
                    atualizar()
                }
            }
            chip.tag = p
            chipsFiltro.addView(chip)
        }
    }

    private fun marcarFiltro() {
        for (i in 0 until chipsFiltro.childCount) {
            (chipsFiltro.getChildAt(i) as? Chip)?.let { it.isChecked = it.tag == preset }
        }
    }

    private fun velocidade(): Float = when (chipsVelocidade.checkedChipId) {
        R.id.vel05 -> 0.5f
        R.id.vel075 -> 0.75f
        R.id.vel125 -> 1.25f
        R.id.vel15 -> 1.5f
        R.id.vel2 -> 2f
        else -> 1f
    }

    private fun ajustes() = Ajustes(
        preset = preset,
        brilho = sldBrilho.value / 100f * 0.25f,
        contraste = 1f + sldContraste.value / 200f,
        saturacao = 1f + sldSaturacao.value / 100f,
        nitidez = sldNitidez.value / 100f,
        velocidade = velocidade(),
        volume = sldVolume.value / 100f,
        espelhar = swEspelhar.isChecked,
        inicioMs = inicioMs,
        fimMs = fimMs,
        crop = RectF(crop),
        transicaoEntradaMs = if (transicao.entrada) (duracaoTransicaoSeg * 1000).toLong() else 0L,
        transicaoSaidaMs = if (transicao.saida) (duracaoTransicaoSeg * 1000).toLong() else 0L,
    )

    private fun abrirRecorte() {
        if (frames.isEmpty()) return
        val cv = CropView(this).apply {
            bitmap = frames[frameIdx]
            setCrop(crop)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(cv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(420)))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Recortar quadro")
            .setMessage("Arraste os cantos/laterais para ajustar ou o meio para mover.")
            .setView(box)
            .setPositiveButton("Aplicar") { _, _ ->
                crop.set(cv.crop)
                atualizarBotaoRecorte()
                atualizar()
            }
            .setNeutralButton("Quadro inteiro") { _, _ ->
                crop.set(0f, 0f, 1f, 1f)
                atualizarBotaoRecorte()
                atualizar()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun atualizarBotaoRecorte() {
        btnRecortar.text = if (ajustes().temCrop) "Recorte ✓ (editar)" else "Recortar quadro"
    }

    private fun atualizarVolume() {
        val v = sldVolume.value.toInt()
        txtVolume.text = when {
            !hasAudio -> "Este vídeo não tem áudio"
            v == 0 -> "Volume: sem som 🔇"
            else -> "Volume: $v%"
        }
    }

    private fun configurarEventos() {
        timelineView.onSeekPosition = { time -> posicionarCursor(time) }
        btnSplitClip.setOnClickListener { dividirNoCursor() }
        btnDeleteClip.setOnClickListener { excluirClipeSelecionado() }
        btnUndoTimeline.setOnClickListener { desfazerTimeline() }

        if (frames.isNotEmpty()) {
            timelineView.frames = frames
        }

        chipCor.setOnClickListener { selecionarFundo(Fundo.COR) }
        chipDesfocado.setOnClickListener { selecionarFundo(Fundo.DESFOCADO) }
        chipTransparente.setOnClickListener { selecionarFundo(Fundo.TRANSPARENTE) }
        chipImagem.setOnClickListener {
            if (imagem == null) abrirGaleria() else selecionarFundo(Fundo.IMAGEM)
        }
        btnFoto.setOnClickListener { abrirGaleria() }

        findViewById<MaterialButton>(R.id.btnFecharEditor).setOnClickListener { finish() }
        swTitulo.setOnCheckedChangeListener { _, on ->
            boxTitulo.visibility = if (on) View.VISIBLE else View.GONE
            atualizar()
        }
        grpCor.setOnCheckedChangeListener { _, _ -> atualizar() }
        chkCaixa.setOnCheckedChangeListener { _, _ -> atualizar() }
        edtTitulo.doAfterTextChanged { atualizar() }
        listOf(sldZoom, sldX, sldY, sldTamanho, sldTituloY).forEach { s ->
            s.addOnChangeListener { _, _, _ -> atualizar() }
        }

        // Cortar / filtros / ajustes / velocidade / volume
        btnRecortar.setOnClickListener { abrirRecorte() }
        swEspelhar.setOnCheckedChangeListener { _, _ -> atualizar() }
        listOf(sldBrilho, sldContraste, sldSaturacao, sldNitidez).forEach { s ->
            s.addOnChangeListener { _, _, _ -> atualizar() }
        }
        findViewById<MaterialButton>(R.id.btnResetAjustes).setOnClickListener {
            preset = Preset.ORIGINAL
            marcarFiltro()
            listOf(sldBrilho, sldContraste, sldSaturacao, sldNitidez).forEach { it.value = 0f }
            atualizar()
        }
        sldVolume.addOnChangeListener { _, _, _ -> atualizarVolume() }

        btnGerar.setOnClickListener { gerar() }
        btnSemLayout.setOnClickListener { salvarOriginal() }
        btnCompartilhar.setOnClickListener {
            ultimoVideo?.let { (uri, mime) -> ShareHelper.show(this, uri, mime, "Compartilhar em:") }
        }
        findViewById<MaterialButton>(R.id.btnAssistirOrigem).setOnClickListener { abrirOuAlternarPrevia() }
        findViewById<MaterialButton>(R.id.btnReproduzirOriginal).setOnClickListener {
            pararReproducaoPrevia()
            startActivity(Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_FILE, file.absolutePath)
                .putExtra(PlayerActivity.EXTRA_TITLE, "Vídeo original"))
        }
    }

    private fun configurarAtalhosFerramentas() {
        val atalhos = listOf(
            Triple(R.id.toolCut, "Editar clipe", R.id.sectionCut to R.id.sectionBackground),
            Triple(R.id.toolSpeed, "Áudio e velocidade", R.id.sectionSpeed to R.id.swTitulo),
            Triple(R.id.toolText, "Texto", R.id.swTitulo to null),
            Triple(R.id.toolEffects, "Efeitos", R.id.sectionFilters to R.id.sectionAdjustments),
            Triple(R.id.toolBackground, "Fundo e enquadramento", R.id.sectionBackground to R.id.sectionFilters),
            Triple(R.id.toolFilters, "Filtros", R.id.sectionFilters to R.id.sectionAdjustments),
            Triple(R.id.toolAdjust, "Ajustes de imagem", R.id.sectionAdjustments to R.id.sectionSpeed),
        )
        atalhos.forEach { (buttonId, titulo, faixa) ->
            findViewById<MaterialButton>(buttonId).setOnClickListener {
                abrirMenuFerramenta(titulo, faixa.first, faixa.second)
            }
        }
        findViewById<MaterialButton>(R.id.toolTransition).setOnClickListener { abrirMenuTransicao() }
        txtTransitionTrack.setOnClickListener { abrirMenuTransicao() }
    }

    /** Move temporariamente as views reais do grupo para um bottom sheet, mantendo seus listeners. */
    private fun abrirMenuFerramenta(titulo: String, inicioId: Int, fimId: Int?) {
        val host = scrollOptions.getChildAt(0) as? ViewGroup ?: return
        fun topLevelChild(id: Int): View {
            var view = findViewById<View>(id)
            while (view.parent !== host) view = view.parent as? View ?: return view
            return view
        }

        val start = host.indexOfChild(topLevelChild(inicioId))
        val end = fimId?.let { host.indexOfChild(topLevelChild(it)) } ?: host.childCount
        if (start < 0 || end <= start) return

        val views = (start until end).map { host.getChildAt(it) }
        val savedParams = views.map { it.layoutParams }
        views.forEach { host.removeView(it) }

        val dialog = BottomSheetDialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
            setBackgroundColor(Color.rgb(24, 24, 30))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = titulo
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        header.addView(MaterialButton(this).apply {
            text = "Concluído"
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        root.addView(header)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(440)))
        views.forEachIndexed { index, view -> body.addView(view, savedParams[index]) }

        dialog.setOnDismissListener {
            views.forEachIndexed { index, view ->
                (view.parent as? ViewGroup)?.removeView(view)
                host.addView(view, start + index, savedParams[index])
            }
        }
        dialog.setOnShowListener {
            dialog.behavior.peekHeight = dp(480)
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.setContentView(root)
        dialog.show()
    }

    private fun abrirMenuTransicao() {
        val dialog = BottomSheetDialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(20))
            setBackgroundColor(Color.rgb(24, 24, 30))
        }
        root.addView(TextView(this).apply {
            text = "Transição do clipe"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))

        root.addView(TextView(this).apply {
            text = "Escolha o efeito nas bordas do clipe da timeline."
            setTextColor(Color.LTGRAY)
            textSize = 13f
        })
        val choices = ChipGroup(this).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(6)
            chipSpacingVertical = dp(4)
        }
        TransicaoVideo.values().forEach { choice ->
            val chip = Chip(this).apply {
                text = choice.titulo
                isCheckable = true
                isChecked = choice == transicao
                setOnClickListener {
                    transicao = choice
                    atualizarFaixas()
                }
            }
            choices.addView(chip)
        }
        root.addView(choices, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val durationLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0, dp(10), 0, 0)
        }
        fun updateDurationLabel(value: Float) {
            durationLabel.text = "Duração: ${String.format(java.util.Locale.getDefault(), "%.1f s", value)}"
        }
        val slider = Slider(this).apply {
            valueFrom = 0.2f
            valueTo = 2f
            stepSize = 0.1f
            value = duracaoTransicaoSeg.coerceIn(valueFrom, valueTo)
            addOnChangeListener { _, value, _ ->
                duracaoTransicaoSeg = value
                updateDurationLabel(value)
                atualizarFaixas()
            }
        }
        updateDurationLabel(slider.value)
        root.addView(durationLabel)
        root.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        root.addView(TextView(this).apply {
            text = "A transição será renderizada junto com texto, fundo, filtros e áudio. Toque em “Ver edição” para assistir ao resultado."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0, dp(4), 0, dp(12))
        })
        root.addView(MaterialButton(this).apply {
            text = "Aplicar"
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(18, 199, 216))
            setTextColor(Color.BLACK)
            setOnClickListener {
                atualizarFaixas()
                dialog.dismiss()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))

        dialog.setOnShowListener {
            dialog.behavior.peekHeight = dp(420)
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.setContentView(root)
        dialog.show()
    }

    private fun abrirGaleria() {
        escolherFoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    // ---------------- Fundo ----------------

    private fun selecionarFundo(f: Fundo) {
        fundo = f
        chipCor.isChecked = f == Fundo.COR
        chipDesfocado.isChecked = f == Fundo.DESFOCADO
        chipImagem.isChecked = f == Fundo.IMAGEM
        chipTransparente.isChecked = f == Fundo.TRANSPARENTE
        rowCores.visibility = if (f == Fundo.COR) View.VISIBLE else View.GONE
        btnFoto.visibility = if (f == Fundo.IMAGEM) View.VISIBLE else View.GONE
        btnFoto.text = if (imagem == null) "Escolher foto da galeria" else "Trocar foto"
        txtTransparente.visibility = if (f == Fundo.TRANSPARENTE) View.VISIBLE else View.GONE
        if (f == Fundo.COR) ajustarCorDoTitulo()
        atualizar()
    }

    /** Fundo claro pede texto preto; fundo escuro pede texto branco. */
    private fun ajustarCorDoTitulo() {
        val claro = ColorUtils.calculateLuminance(cor) > 0.6
        val atual = grpCor.checkedRadioButtonId
        if (claro && atual == R.id.rbCorBranco) grpCor.check(R.id.rbCorPreto)
        if (!claro && atual == R.id.rbCorPreto) grpCor.check(R.id.rbCorBranco)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun montarPaleta() {
        paleta.removeAllViews()
        PALETA.forEach { c ->
            paleta.addView(View(this).apply {
                tag = c
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) }
                setOnClickListener { escolherCor(c) }
            })
        }
        // Botão de cor personalizada
        paleta.addView(TextView(this).apply {
            text = "🎨"
            textSize = 20f
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Color.parseColor("#7FD1C3"))
            }
            setOnClickListener { corPersonalizada() }
        })
        pintarPaleta()
    }

    private fun pintarPaleta() {
        for (i in 0 until paleta.childCount) {
            val v = paleta.getChildAt(i)
            val c = v.tag as? Int ?: continue
            val sel = c == cor
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(c)
                setStroke(if (sel) dp(3) else dp(1), if (sel) Color.parseColor("#7FD1C3") else Color.parseColor("#55FFFFFF"))
            }
        }
    }

    private fun escolherCor(c: Int) {
        cor = c
        pintarPaleta()
        selecionarFundo(Fundo.COR)
    }

    private fun corPersonalizada() {
        val hsv = FloatArray(3).also { Color.colorToHSV(cor, it) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), 0)
        }
        val amostra = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56))
            setBackgroundColor(cor)
        }
        box.addView(amostra)

        fun slider(rotulo: String, max: Float, valor: Float): Slider {
            box.addView(TextView(this).apply {
                text = rotulo
                setTextColor(Color.parseColor("#9A9A9A"))
                setPadding(0, dp(10), 0, 0)
            })
            return Slider(this).apply {
                valueFrom = 0f
                valueTo = max
                value = valor.coerceIn(0f, max)
                box.addView(this)
            }
        }

        val sH = slider("Cor", 360f, hsv[0])
        val sS = slider("Intensidade", 100f, hsv[1] * 100f)
        val sV = slider("Brilho", 100f, hsv[2] * 100f)
        fun atual() = Color.HSVToColor(floatArrayOf(sH.value, sS.value / 100f, sV.value / 100f))
        listOf(sH, sS, sV).forEach { s -> s.addOnChangeListener { _, _, _ -> amostra.setBackgroundColor(atual()) } }

        MaterialAlertDialogBuilder(this)
            .setTitle("Cor personalizada")
            .setView(box)
            .setPositiveButton("Usar") { _, _ -> escolherCor(atual()) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------------- Prévia ----------------

    private fun layoutCfg() = LayoutConfig(
        fundo = fundo,
        cor = cor,
        imagem = imagem,
        zoom = sldZoom.value / 100f,
        posX = sldX.value / 100f,
        posY = sldY.value / 100f,
    )

    private fun titleCfg() = TitleConfig(
        show = swTitulo.isChecked,
        text = edtTitulo.text?.toString().orEmpty(),
        size = sldTamanho.value,
        posY = sldTituloY.value / 100f,
        cor = when (grpCor.checkedRadioButtonId) {
            R.id.rbCorPreto -> CorTitulo.PRETO
            R.id.rbCorAmarelo -> CorTitulo.AMARELO
            else -> CorTitulo.BRANCO
        },
        caixa = chkCaixa.isChecked,
    )

    private fun atualizar(invalidatePreview: Boolean = true) {
        if (invalidatePreview) previewRevision++
        if (::videoPreview.isInitialized && videoPreview.visibility == View.VISIBLE) pararReproducaoPrevia()
        atualizarFaixas()
        if (frames.isEmpty()) return
        val t = titleCfg()
        titleBmp?.recycle()
        titleBmp = TitleRenderer.render(t)
        // recorte, espelho, filtro e nitidez aplicados no frame antes de montar o 9:16
        val sourceFrame = currentFrame ?: frames[frameIdx]
        val processed = Effects.previewFrame(sourceFrame, ajustes())
        preview.setImageBitmap(VideoLayout.preview(processed, layoutCfg(), titleBmp, t.posY))
        processed.recycle()
    }

    private fun atualizarFaixas() {
        if (!::txtTitleTrack.isInitialized) return
        val text = edtTitulo.text?.toString()?.replace("\n", " ")?.trim().orEmpty()
        txtTitleTrack.text = if (swTitulo.isChecked && text.isNotBlank()) {
            "T   $text"
        } else {
            "T   Toque em Texto para adicionar"
        }
        txtTitleTrack.alpha = if (swTitulo.isChecked && text.isNotBlank()) 1f else 0.55f
        txtTransitionTrack.text = if (transicao == TransicaoVideo.NENHUMA) {
            "◇   Transição: nenhuma · toque para escolher"
        } else {
            val duracao = String.format(java.util.Locale.getDefault(), "%.1f s", duracaoTransicaoSeg)
            "◇   ${transicao.titulo} · $duracao"
        }
        txtAudioTrack.text = if (hasAudio) "♫   Áudio original · volume ${sldVolume.value.toInt()}%" else "♫   Este vídeo não tem áudio"
    }

    // ---------------- Prévia renderizada / Gerar ----------------

    private fun previsualizarEdicao() {
        if (busy) return
        val cached = renderedPreview
        if (cached != null && cached.isFile && renderedPreviewRevision == previewRevision) {
            iniciarReproducaoPrevia(cached)
            return
        }
        if (frames.isEmpty() || durationMs <= 0L) {
            toast("Aguarde a leitura do vídeo terminar para criar a prévia.")
            return
        }
        val frame = frames[frameIdx.coerceIn(0, frames.lastIndex)]
        val fx = ajustes()
        val segments = trechosVisiveis()
        val (w, h) = Effects.croppedSize(frame.width, frame.height, fx)
        val layout = layoutCfg()
        val title = titleCfg()
        val requestedRevision = previewRevision
        setBusy(true)
        lifecycleScope.launch {
            try {
                mostrarStatus("Preparando prévia leve 480p...")
                val out = Engine.applyLayout(
                    ctx = applicationContext,
                    input = file,
                    srcW = w,
                    srcH = h,
                    durationMs = durationMs,
                    cfg = layout,
                    title = title,
                    fx = fx.copy(inicioMs = 0L, fimMs = 0L),
                    hasAudio = hasAudio,
                    onProgress = { p -> runOnUiThread { setProgresso(p, "Renderizando prévia... ${p.toInt()}%") } },
                    outputDir = previewDirectory,
                    previewMode = true,
                    timelineSegments = segments,
                )
                renderedPreview = out.file
                renderedPreviewRevision = requestedRevision
                if (requestedRevision == previewRevision) {
                    iniciarReproducaoPrevia(out.file)
                } else {
                    mostrarStatus("As edições mudaram durante a renderização. Toque no vídeo para gerar a prévia atualizada.")
                }
            } catch (e: Exception) {
                mostrarStatus("Não consegui gerar a prévia: ${e.message?.take(300)}")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun gerar() {
        if (busy || frames.isEmpty()) return
        val ref = frames[frameIdx]
        val fx = ajustes()
        val segments = trechosVisiveis()
        val (w, h) = Effects.croppedSize(ref.width, ref.height, fx)
        setBusy(true)
        lifecycleScope.launch {
            try {
                val out = Engine.applyLayout(
                    ctx = applicationContext,
                    input = file,
                    srcW = w,
                    srcH = h,
                    durationMs = durationMs,
                    cfg = layoutCfg(),
                    title = titleCfg(),
                    fx = fx.copy(inicioMs = 0L, fimMs = 0L),
                    hasAudio = hasAudio,
                    onProgress = { p -> runOnUiThread { setProgresso(p, "Gerando vídeo... ${p.toInt()}%") } },
                    timelineSegments = segments,
                )
                val uri = withContext(Dispatchers.IO) { Engine.saveToGallery(applicationContext, out.file) }
                concluido(uri, Engine.mimeOf(out.file), out.note)
            } catch (e: Exception) {
                mostrarStatus("Erro ao gerar: ${e.message?.take(400)}")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun salvarOriginal() {
        if (busy) return
        setBusy(true)
        lifecycleScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) { Engine.saveToGallery(applicationContext, file) }
                concluido(uri, Engine.mimeOf(file), null)
            } catch (e: Exception) {
                mostrarStatus("Erro ao salvar: ${e.message}")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun concluido(uri: Uri, mime: String, aviso: String?) {
        ultimoVideo = uri to mime
        btnCompartilhar.visibility = View.VISIBLE
        mostrarStatus("✅ Salvo em Galeria › Movies/VerticalDL" + (aviso?.let { "\n$it" } ?: ""))
        ShareHelper.show(this, uri, mime)
    }

    // ---------------- UI ----------------

    private fun setBusy(b: Boolean) {
        if (b && ::videoPreview.isInitialized && videoPreview.visibility == View.VISIBLE) pararReproducaoPrevia()
        busy = b
        btnGerar.isEnabled = !b
        btnSemLayout.isEnabled = !b
        btnPreviewToggle.isEnabled = !b
        findViewById<MaterialButton>(R.id.btnAssistirOrigem).isEnabled = !b
        findViewById<MaterialButton>(R.id.btnReproduzirOriginal).isEnabled = !b
        progress.visibility = if (b) View.VISIBLE else View.GONE
        if (b) {
            progress.isIndeterminate = true
            mostrarStatus("Processando...")
        }
    }

    private fun setProgresso(p: Float, msg: String) {
        if (p > 0f) {
            progress.isIndeterminate = false
            progress.setProgressCompat(p.toInt(), true)
        }
        mostrarStatus(msg)
    }

    private fun mostrarStatus(msg: String?) {
        txtStatus.text = msg.orEmpty()
        txtStatus.visibility = if (msg.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onPause() {
        if (::videoPreview.isInitialized && videoPreview.isPlaying) {
            videoPreview.pause()
            btnPreviewToggle.text = "▶"
            btnPreviewToggle.visibility = View.VISIBLE
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (::videoPreview.isInitialized) videoPreview.stopPlayback()
        super.onDestroy()
    }

    /** Mantém a saída 9:16 centralizada, como no quadro de prévia estático. */
    private class AspectRatioVideoView(context: android.content.Context) : android.widget.VideoView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = View.MeasureSpec.getSize(widthMeasureSpec)
            val maxHeight = View.MeasureSpec.getSize(heightMeasureSpec)
            if (maxWidth <= 0 || maxHeight <= 0) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                return
            }
            val width = min(maxWidth.toFloat(), maxHeight * 9f / 16f).toInt().coerceAtLeast(1)
            val height = min(maxHeight.toFloat(), width * 16f / 9f).toInt().coerceAtLeast(1)
            setMeasuredDimension(width, height)
        }
    }
}
