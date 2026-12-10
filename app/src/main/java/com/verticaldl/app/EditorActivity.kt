package com.verticaldl.app

import android.graphics.Bitmap
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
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

/** Tela de edição: prévia fixa em cima, opções em rolagem, botões no rodapé. */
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
    private var durationMs = 0L
    private var hasAudio = true
    private var frameIdx = 1

    // Efeitos
    private var preset = Preset.ORIGINAL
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
    private lateinit var frameViews: List<ImageView>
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
                sldVolume.isEnabled = hasAudio
                atualizarVolume()
                atualizarFaixas()
                configurarTrecho()
                frameIdx = frames.size / 2
                frames.forEachIndexed { i, b -> frameViews.getOrNull(i)?.setImageBitmap(b) }
                marcarFrame()
                mostrarStatus(null)
                atualizar()
            } catch (e: Exception) {
                mostrarStatus("Erro: ${e.message}")
            }
        }
    }

    private fun bindViews() {
        preview = findViewById(R.id.preview)
        frameViews = listOf(findViewById(R.id.frame0), findViewById(R.id.frame1), findViewById(R.id.frame2))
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
            runCatching { Engine.readInfo(file, inicioMs, fimMs) }.onSuccess { info ->
                frames = info.frames
                frameIdx = frameIdx.coerceIn(0, frames.size - 1)
                frames.forEachIndexed { i, b -> frameViews.getOrNull(i)?.setImageBitmap(b) }
                marcarFrame()
                atualizar()
            }
        }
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
        frameViews.forEachIndexed { i, v ->
            v.setOnClickListener {
                if (i < frames.size) {
                    frameIdx = i
                    marcarFrame()
                    atualizar()
                }
            }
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
        findViewById<MaterialButton>(R.id.btnAssistirOrigem).setOnClickListener { previsualizarEdicao() }
        findViewById<MaterialButton>(R.id.btnReproduzirOriginal).setOnClickListener {
            startActivity(Intent(this, PlayerActivity::class.java)
                .putExtra(PlayerActivity.EXTRA_FILE, file.absolutePath)
                .putExtra(PlayerActivity.EXTRA_TITLE, "Vídeo original"))
        }
    }

    private fun configurarAtalhosFerramentas() {
        val atalhos = listOf(
            R.id.toolCut to R.id.sectionCut,
            R.id.toolBackground to R.id.sectionBackground,
            R.id.toolFilters to R.id.sectionFilters,
            R.id.toolEffects to R.id.sectionFilters,
            R.id.toolAdjust to R.id.sectionAdjustments,
            R.id.toolSpeed to R.id.sectionSpeed,
            R.id.toolText to R.id.swTitulo,
        )
        atalhos.forEach { (buttonId, sectionId) ->
            findViewById<MaterialButton>(buttonId).setOnClickListener {
                val target = findViewById<View>(sectionId)
                val parent = target.parent as? View
                val y = target.top + (parent?.top ?: 0)
                scrollOptions.smoothScrollTo(0, (y - dp(12)).coerceAtLeast(0))
            }
        }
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

    private fun atualizar() {
        atualizarFaixas()
        if (frames.isEmpty()) return
        val t = titleCfg()
        titleBmp?.recycle()
        titleBmp = TitleRenderer.render(t)
        // recorte, espelho, filtro e nitidez aplicados no frame antes de montar o 9:16
        val processed = Effects.previewFrame(frames[frameIdx], ajustes())
        preview.setImageBitmap(VideoLayout.preview(processed, layoutCfg(), titleBmp, t.posY))
        processed.recycle()
    }

    private fun marcarFrame() {
        frameViews.forEachIndexed { i, v ->
            v.setBackgroundColor(if (i == frameIdx) Color.parseColor("#12C7D8") else Color.TRANSPARENT)
        }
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
        txtAudioTrack.text = if (hasAudio) "♫   Áudio original · volume ${sldVolume.value.toInt()}%" else "♫   Este vídeo não tem áudio"
    }

    // ---------------- Prévia renderizada / Gerar ----------------

    private fun previsualizarEdicao() {
        if (busy) return
        if (frames.isEmpty() || durationMs <= 0L) {
            toast("Aguarde a leitura do vídeo terminar para criar a prévia.")
            return
        }
        val frame = frames[frameIdx.coerceIn(0, frames.lastIndex)]
        val fx = ajustes()
        val (w, h) = Effects.croppedSize(frame.width, frame.height, fx)
        val layout = layoutCfg()
        val title = titleCfg()
        setBusy(true)
        lifecycleScope.launch {
            try {
                mostrarStatus("Renderizando a prévia com todas as edições...")
                val out = Engine.applyLayout(
                    ctx = applicationContext,
                    input = file,
                    srcW = w,
                    srcH = h,
                    durationMs = durationMs,
                    cfg = layout,
                    title = title,
                    fx = fx,
                    hasAudio = hasAudio,
                    onProgress = { p -> runOnUiThread { setProgresso(p, "Renderizando prévia... ${p.toInt()}%") } },
                    outputDir = previewDirectory,
                )
                startActivity(
                    Intent(this@EditorActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_FILE, out.file.absolutePath)
                        .putExtra(PlayerActivity.EXTRA_TITLE, "Prévia da edição")
                )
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
        val (w, h) = Effects.croppedSize(ref.width, ref.height, fx)
        setBusy(true)
        lifecycleScope.launch {
            try {
                val out = Engine.applyLayout(
                    applicationContext, file, w, h, durationMs, layoutCfg(), titleCfg(), fx, hasAudio,
                    onProgress = { p -> runOnUiThread { setProgresso(p, "Gerando vídeo... ${p.toInt()}%") } },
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
        busy = b
        btnGerar.isEnabled = !b
        btnSemLayout.isEnabled = !b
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
}
