package com.verticaldl.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Filtros prontos. m = matriz de cor 3x3 (rr rg rb / gr gg gb / br bg bb),
 * aplicada igual na prévia (ColorMatrix) e no vídeo (colorchannelmixer).
 */
enum class Preset(
    val nome: String,
    val m: FloatArray? = null,
    val sat: Float = 1f,
    val con: Float = 1f,
    val bri: Float = 0f,
) {
    ORIGINAL("Original"),
    VIVIDO("Vívido", sat = 1.35f, con = 1.08f),
    QUENTE("Quente", floatArrayOf(1.08f, 0.02f, 0f, 0f, 1.0f, 0f, 0f, 0f, 0.86f), sat = 1.05f),
    FRIO("Frio", floatArrayOf(0.9f, 0f, 0f, 0f, 1.0f, 0.02f, 0f, 0.02f, 1.12f)),
    PB("P&B", floatArrayOf(.299f, .587f, .114f, .299f, .587f, .114f, .299f, .587f, .114f), con = 1.1f),
    VINTAGE("Vintage", floatArrayOf(.575f, .538f, .132f, .244f, .780f, .118f, .190f, .374f, .392f), con = 0.92f, bri = 0.02f),
    CINEMA("Cinema", floatArrayOf(1.06f, 0f, -0.06f, -0.02f, 0.98f, 0.04f, -0.06f, 0.06f, 1.06f), sat = 0.85f, con = 1.15f),
    DRAMA("Drama", sat = 0.7f, con = 1.3f, bri = -0.03f),
}

/** Transições de borda disponíveis para um clipe único na timeline. */
enum class TransicaoVideo(val titulo: String, val entrada: Boolean, val saida: Boolean) {
    NENHUMA("Nenhuma", false, false),
    ENTRADA("Fade de entrada", true, false),
    SAIDA("Fade de saída", false, true),
    AMBAS("Entrada + saída", true, true),
}

/**
 * Tudo que mexe no vídeo original antes de montar o 9:16.
 * crop = recorte normalizado (0..1) do quadro original.
 * brilho -0.25..0.25, contraste 0.5..1.5, saturação 0..2, nitidez 0..1, velocidade 0.5..2, volume 0..2.
 */
data class Ajustes(
    val preset: Preset = Preset.ORIGINAL,
    val brilho: Float = 0f,
    val contraste: Float = 1f,
    val saturacao: Float = 1f,
    val nitidez: Float = 0f,
    val velocidade: Float = 1f,
    val volume: Float = 1f,
    val reducaoRuidoDb: Float = 0f,
    val espelhar: Boolean = false,
    val inicioMs: Long = 0L,
    val fimMs: Long = 0L,          // 0 = até o fim
    val crop: RectF = RectF(0f, 0f, 1f, 1f),
    val transicaoEntradaMs: Long = 0L,
    val transicaoSaidaMs: Long = 0L,
) {
    val temCrop get() = crop.left > 0.001f || crop.top > 0.001f || crop.right < 0.999f || crop.bottom < 0.999f
    val brilhoFinal get() = brilho + preset.bri
    val contrasteFinal get() = contraste * preset.con
    val saturacaoFinal get() = saturacao * preset.sat
    val temCor get() = preset != Preset.ORIGINAL || brilho != 0f || contraste != 1f || saturacao != 1f
    val semSom get() = volume <= 0.001f

    fun duracaoMs(totalMs: Long): Long {
        val fim = if (fimMs <= 0L || fimMs > totalMs) totalMs else fimMs
        return max(0L, fim - inicioMs)
    }
}

object Effects {

    private fun f(v: Float) = String.format(Locale.US, "%.4f", v)

    /** Opções de entrada (-ss/-t) para cortar o tempo. */
    fun trimArgs(fx: Ajustes, totalMs: Long): List<String> {
        val fim = if (fx.fimMs <= 0L || fx.fimMs > totalMs) totalMs else fx.fimMs
        val cortaInicio = fx.inicioMs > 0
        val cortaFim = fim < totalMs - 50
        if (!cortaInicio && !cortaFim) return emptyList()
        val args = mutableListOf<String>()
        if (cortaInicio) args += listOf("-ss", f(fx.inicioMs / 1000f))
        args += listOf("-t", f((fim - fx.inicioMs) / 1000f))
        return args
    }

    /** Cadeia de filtros de vídeo para a entrada 0 (sem rótulos). */
    fun videoChain(fx: Ajustes, workingW: Int? = null, workingH: Int? = null): String {
        val c = mutableListOf<String>()
        if (fx.temCrop) {
            val r = fx.crop
            c += "crop=iw*${f(r.width())}:ih*${f(r.height())}:iw*${f(r.left)}:ih*${f(r.top)}"
        }
        if (fx.espelhar) c += "hflip"
        if (workingW != null && workingH != null) {
            c += "scale=$workingW:$workingH:force_original_aspect_ratio=decrease:force_divisible_by=2:flags=fast_bilinear"
        }
        fx.preset.m?.let { m ->
            c += "colorchannelmixer=rr=${f(m[0])}:rg=${f(m[1])}:rb=${f(m[2])}:" +
                "gr=${f(m[3])}:gg=${f(m[4])}:gb=${f(m[5])}:br=${f(m[6])}:bg=${f(m[7])}:bb=${f(m[8])}"
        }
        if (fx.brilhoFinal != 0f || fx.contrasteFinal != 1f || fx.saturacaoFinal != 1f) {
            c += "eq=brightness=${f(fx.brilhoFinal)}:contrast=${f(fx.contrasteFinal)}:saturation=${f(fx.saturacaoFinal)}"
        }
        if (fx.nitidez > 0.01f) c += "unsharp=5:5:${f(fx.nitidez * 1.5f)}:5:5:0"
        if (fx.velocidade != 1f) c += "setpts=PTS/${f(fx.velocidade)}"
        return if (c.isEmpty()) "null" else c.joinToString(",")
    }

    /** Cadeia de áudio, ou null quando sem som. */
    fun audioChain(fx: Ajustes, totalMs: Long? = null): String? {
        if (fx.semSom) return null
        val c = mutableListOf<String>()
        if (fx.velocidade != 1f) c += "atempo=${f(fx.velocidade)}"
        if (fx.volume != 1f) c += "volume=${f(fx.volume)}"
        if (fx.reducaoRuidoDb > 0.1f) {
            c += "afftdn=nr=${f(fx.reducaoRuidoDb.coerceIn(0f, 30f))}:nf=-35:tn=1"
        }
        val duracao = totalMs?.let { fx.duracaoMs(it) / 1000f / fx.velocidade.coerceAtLeast(0.1f) }
        if (fx.transicaoEntradaMs > 0L) {
            val fadeIn = duracao?.let { min(it, fx.transicaoEntradaMs / 1000f) } ?: (fx.transicaoEntradaMs / 1000f)
            if (fadeIn > 0f) c += "afade=t=in:st=0:d=${f(fadeIn)}"
        }
        if (fx.transicaoSaidaMs > 0L && totalMs != null) {
            val duracaoSaida = duracao ?: 0f
            val fade = min(duracaoSaida, fx.transicaoSaidaMs / 1000f)
            if (fade > 0f) c += "afade=t=out:st=${f((duracaoSaida - fade).coerceAtLeast(0f))}:d=${f(fade)}"
        }
        return if (c.isEmpty()) "anull" else c.joinToString(",")
    }

    /** Filtros aplicados após compor fundo e texto, para a transição afetar o quadro inteiro. */
    fun videoTransitionChain(fx: Ajustes, totalMs: Long?): String {
        val c = mutableListOf<String>()
        if (fx.transicaoEntradaMs > 0L) {
            val duracao = totalMs?.let { fx.duracaoMs(it) / 1000f / fx.velocidade.coerceAtLeast(0.1f) }
            val fadeIn = duracao?.let { min(it, fx.transicaoEntradaMs / 1000f) } ?: (fx.transicaoEntradaMs / 1000f)
            if (fadeIn > 0f) c += "fade=t=in:st=0:d=${f(fadeIn)}:color=black"
        }
        if (fx.transicaoSaidaMs > 0L && totalMs != null) {
            val duracao = fx.duracaoMs(totalMs) / 1000f / fx.velocidade.coerceAtLeast(0.1f)
            val fade = min(duracao, fx.transicaoSaidaMs / 1000f)
            if (fade > 0f) c += "fade=t=out:st=${f((duracao - fade).coerceAtLeast(0f))}:d=${f(fade)}:color=black"
        }
        return c.joinToString(",")
    }

    /** Tamanho do quadro depois do recorte (para a conta do 9:16). */
    fun croppedSize(w: Int, h: Int, fx: Ajustes): Pair<Int, Int> =
        max(2, (w * fx.crop.width()).roundToInt()) to max(2, (h * fx.crop.height()).roundToInt())

    // ---------------- Prévia ----------------

    /** Aplica recorte, espelho, cor e nitidez num frame, para a prévia. */
    fun previewFrame(frame: Bitmap, fx: Ajustes, maxW: Int = 360, maxH: Int = 640): Bitmap {
        val r = fx.crop
        val cx = (frame.width * r.left).roundToInt().coerceIn(0, frame.width - 2)
        val cy = (frame.height * r.top).roundToInt().coerceIn(0, frame.height - 2)
        val cw = (frame.width * r.width()).roundToInt().coerceIn(2, frame.width - cx)
        val ch = (frame.height * r.height()).roundToInt().coerceIn(2, frame.height - cy)

        val s = min(1f, min(maxW.toFloat() / cw, maxH.toFloat() / ch))
        val ow = max(2, (cw * s).roundToInt())
        val oh = max(2, (ch * s).roundToInt())

        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (fx.temCor) paint.colorFilter = ColorMatrixColorFilter(colorMatrix(fx))

        val m = Matrix()
        m.postTranslate(-cx.toFloat(), -cy.toFloat())
        m.postScale(s, s)
        if (fx.espelhar) m.postScale(-1f, 1f, ow / 2f, 0f)
        canvas.drawBitmap(frame, m, paint)

        return if (fx.nitidez > 0.01f) sharpen(out, fx.nitidez).also { out.recycle() } else out
    }

    private fun colorMatrix(fx: Ajustes): ColorMatrix {
        val cm = ColorMatrix()
        fx.preset.m?.let { m ->
            cm.set(floatArrayOf(
                m[0], m[1], m[2], 0f, 0f,
                m[3], m[4], m[5], 0f, 0f,
                m[6], m[7], m[8], 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ))
        }
        cm.postConcat(ColorMatrix().apply { setSaturation(fx.saturacaoFinal) })
        val c = fx.contrasteFinal
        val off = 128f * (1f - c) + 255f * fx.brilhoFinal
        cm.postConcat(ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, off,
            0f, c, 0f, 0f, off,
            0f, 0f, c, 0f, off,
            0f, 0f, 0f, 1f, 0f,
        )))
        return cm
    }

    /** Nitidez simples (realce de bordas) para a prévia. */
    private fun sharpen(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val inPx = IntArray(w * h)
        src.getPixels(inPx, 0, w, 0, 0, w, h)
        val outPx = inPx.copyOf()
        val a = amount * 0.9f
        val center = 1f + 4f * a
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val p = inPx[i]
                val u = inPx[i - w]
                val d = inPx[i + w]
                val l = inPx[i - 1]
                val r = inPx[i + 1]
                var res = 0xFF shl 24
                var sh = 16
                while (sh >= 0) {
                    val v = center * ((p shr sh) and 0xFF) -
                        a * (((u shr sh) and 0xFF) + ((d shr sh) and 0xFF) + ((l shr sh) and 0xFF) + ((r shr sh) and 0xFF))
                    res = res or (v.toInt().coerceIn(0, 255) shl sh)
                    sh -= 8
                }
                outPx[i] = res
            }
        }
        return Bitmap.createBitmap(outPx, w, h, Bitmap.Config.ARGB_8888)
    }
}
