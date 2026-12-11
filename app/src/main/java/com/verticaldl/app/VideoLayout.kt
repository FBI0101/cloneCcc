package com.verticaldl.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class Fundo { COR, DESFOCADO, IMAGEM, TRANSPARENTE }

enum class OutputResolution(val label: String, val scale: Float, val note: String) {
    RAPIDA_720("Rápida · 720p", 2f / 3f, "Mais rápida e leve"),
    PADRAO_1080("Padrão · 1080p", 1f, "Equilíbrio entre qualidade e tempo"),
    UHD_4K("4K · upscale", 2f, "Aumenta a resolução; não recupera detalhes ausentes"),
    UHD_8K("8K · upscale", 4f, "Aumenta muito o tempo e o arquivo; não recupera detalhes ausentes");
}

enum class OutputFormat(val label: String, val width: Int, val height: Int) {
    VERTICAL_9_16("9:16 · vertical", 1080, 1920),
    HORIZONTAL_16_9("16:9 · horizontal", 1920, 1080),
    SQUARE_1_1("1:1 · quadrado", 1080, 1080),
    PORTRAIT_3_4("3:4 · retrato", 1080, 1440),
    LANDSCAPE_4_3("4:3 · paisagem", 1440, 1080);

    fun previewSize(maxEdge: Int = 640): Pair<Int, Int> {
        val scale = maxEdge.toFloat() / max(width, height)
        val w = (width * scale).roundToInt().let { it - it % 2 }.coerceAtLeast(2)
        val h = (height * scale).roundToInt().let { it - it % 2 }.coerceAtLeast(2)
        return w to h
    }
}

/**
 * A foto do fundo é pré-cortada no formato escolhido. O vídeo é ajustado para a mesma saída.
 */
data class LayoutConfig(
    val fundo: Fundo = Fundo.COR,
    val cor: Int = Color.BLACK,
    val imagem: Bitmap? = null,
    val zoom: Float = 0f,
    val posX: Float = 0.5f,
    val posY: Float = 0.5f,
    val formato: OutputFormat = OutputFormat.VERTICAL_9_16,
    val resolution: OutputResolution = OutputResolution.PADRAO_1080,
)

/**
 * A mesma conta serve para a prévia (Canvas) e para o vídeo final (FFmpeg),
 * então o que você vê na prévia é o que sai no arquivo.
 */
object VideoLayout {
    const val OUT_W = 1080
    const val OUT_H = 1920
    val CHROMA_GREEN = Color.rgb(0, 255, 0)

    data class Placement(val w: Int, val h: Int, val x: Int, val y: Int)

    fun place(srcW: Int, srcH: Int, cfg: LayoutConfig, outW: Int = OUT_W, outH: Int = OUT_H): Placement {
        val fit = min(outW.toFloat() / srcW, outH.toFloat() / srcH)   // vídeo inteiro
        val fill = max(outW.toFloat() / srcW, outH.toFloat() / srcH)  // preenche a tela
        val s = fit + (fill - fit) * cfg.zoom
        val w = even((srcW * s).roundToInt())
        val h = even((srcH * s).roundToInt())
        // Se o vídeo for menor que a tela, desloca dentro dela; se for maior, escolhe o recorte.
        val x = ((outW - w) * cfg.posX).roundToInt()
        val y = ((outH - h) * cfg.posY).roundToInt()
        return Placement(w, h, x, y)
    }

    private fun even(v: Int) = max(2, v - v % 2)

    /**
     * filter_complex do FFmpeg. Saída rotulada [v].
     * Entrada 0 = vídeo. bgInput = índice da foto de fundo. titleInput = índice do PNG do título.
     */
    fun ffmpegFilter(
        srcW: Int,
        srcH: Int,
        cfg: LayoutConfig,
        bgInput: Int? = null,
        titleInput: Int? = null,
        titleY: Int? = null,
        fx: Ajustes = Ajustes(),
        hasAudio: Boolean = false,
        totalDurationMs: Long? = null,
        outW: Int = OUT_W,
        outH: Int = OUT_H,
        videoInput: String = "[0:v]",
        audioInput: String = "[0:a]",
        sourceAlreadyFiltered: Boolean = false,
        lowResolutionPreview: Boolean = false,
    ): String {
        // srcW/srcH = tamanho já recortado
        val p = place(srcW, srcH, cfg, outW, outH)
        val size = "${outW}x$outH"
        val parts = mutableListOf<String>()
        val workingW = if (lowResolutionPreview) outW * 2 else null
        val workingH = if (lowResolutionPreview) outH * 2 else null

        // Efeitos no vídeo original (recorte, espelho, filtros, nitidez, velocidade)
        val videoChain = if (sourceAlreadyFiltered) "null" else Effects.videoChain(fx, workingW, workingH)
        parts += "$videoInput$videoChain[src]"
        if (hasAudio) {
            val audioChain = if (sourceAlreadyFiltered) "anull" else Effects.audioChain(fx, totalDurationMs)
            audioChain?.let { parts += "$audioInput$it[a]" }
        }

        val fgSrc: String
        if (cfg.fundo == Fundo.DESFOCADO) {
            parts += "[src]split=2[v0][v1]"
            // desfoca numa versão pequena (rápido) e depois amplia
            val blurW = max(2, outW / 4)
            val blurH = max(2, outH / 4)
            parts += "[v0]scale=$blurW:$blurH:force_original_aspect_ratio=increase,crop=$blurW:$blurH," +
                "boxblur=10:2,scale=$outW:$outH,setsar=1[bg]"
            fgSrc = "[v1]"
        } else {
            fgSrc = "[src]"
            parts += when {
                cfg.fundo == Fundo.IMAGEM && bgInput != null ->
                    "[$bgInput:v]scale=$outW:$outH,setsar=1,fps=30,format=yuv420p[bg]"
                cfg.fundo == Fundo.TRANSPARENTE ->
                    "color=c=black@0.0:s=$size:r=30,format=yuva420p[bg]"
                else ->
                    "color=c=0x%06X:s=$size:r=30[bg]".format(cfg.cor and 0xFFFFFF)
            }
        }
        parts += "${fgSrc}scale=${p.w}:${p.h},setsar=1[fg]"

        val alpha = cfg.fundo == Fundo.TRANSPARENTE
        val ovFmt = if (alpha) ":format=auto" else ""
        parts += "[bg][fg]overlay=${p.x}:${p.y}:shortest=1$ovFmt[base]"

        val outFmt = if (alpha) "yuva420p" else "yuv420p"
        val scaledTitleY = titleY?.let { (it.toFloat() * outH / OUT_H).toInt().coerceAtLeast(0) }
        val composedVideo = if (titleInput != null && titleY != null) {
            // O PNG já tem largura de quadro e altura somente do texto. Preserve
            // a proporção; esticar até outH fazia o título ocupar toda a tela.
            parts += "[$titleInput:v]scale=$outW:-1[title]"
            "[base][title]overlay=0:${scaledTitleY ?: titleY}$ovFmt,format=$outFmt"
        } else {
            "[base]format=$outFmt"
        }
        val transition = Effects.videoTransitionChain(fx, totalDurationMs)
        parts += if (transition.isBlank()) "$composedVideo[v]" else "$composedVideo,$transition[v]"
        return parts.joinToString(";")
    }

    /** Compõe a prévia estática no formato de saída escolhido. */
    fun preview(
        frame: Bitmap,
        cfg: LayoutConfig,
        title: Bitmap? = null,
        titlePosY: Float = 0f,
        pw: Int = cfg.formato.previewSize().first,
        ph: Int = cfg.formato.previewSize().second,
        outW: Int = cfg.formato.width,
        outH: Int = cfg.formato.height,
    ): Bitmap {
        val out = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        when (cfg.fundo) {
            Fundo.COR -> c.drawColor(cfg.cor)
            Fundo.TRANSPARENTE -> drawChecker(c, pw, ph)
            Fundo.IMAGEM -> {
                val img = cfg.imagem
                if (img != null) c.drawBitmap(img, null, Rect(0, 0, pw, ph), paint) else c.drawColor(Color.BLACK)
            }
            Fundo.DESFOCADO -> {
                // reduz muito e amplia com filtro = desfoque barato
                val tiny = Bitmap.createBitmap(18, 32, Bitmap.Config.ARGB_8888)
                drawCover(Canvas(tiny), frame, 18, 32, paint)
                c.drawBitmap(tiny, null, Rect(0, 0, pw, ph), paint)
                c.drawColor(Color.argb(40, 0, 0, 0))
                tiny.recycle()
            }
        }

        val p = place(frame.width, frame.height, cfg, pw, ph)
        c.drawBitmap(frame, null, RectF(p.x.toFloat(), p.y.toFloat(), (p.x + p.w).toFloat(), (p.y + p.h).toFloat()), paint)

        if (title != null) {
            val s = pw.toFloat() / outW
            val ty = TitleRenderer.y(title.height, titlePosY, outH) * s
            c.drawBitmap(title, null, RectF(0f, ty, pw.toFloat(), ty + title.height * s), paint)
        }
        return out
    }

    private fun drawChecker(c: Canvas, w: Int, h: Int) {
        val cell = 16
        val p = Paint()
        for (y in 0 until h step cell) for (x in 0 until w step cell) {
            p.color = if ((x / cell + y / cell) % 2 == 0) Color.rgb(200, 200, 200) else Color.rgb(150, 150, 150)
            c.drawRect(x.toFloat(), y.toFloat(), (x + cell).toFloat(), (y + cell).toFloat(), p)
        }
    }

    fun drawCover(c: Canvas, bmp: Bitmap, w: Int, h: Int, paint: Paint) {
        val s = max(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
        val dw = bmp.width * s
        val dh = bmp.height * s
        val l = (w - dw) / 2f
        val t = (h - dh) / 2f
        c.drawBitmap(bmp, null, RectF(l, t, l + dw, t + dh), paint)
    }

    /** Abre uma foto da galeria e recorta para preencher 1080x1920 (já corrige rotação). */
    fun loadCoverImage(ctx: Context, uri: Uri, w: Int = OUT_W, h: Int = OUT_H): Bitmap {
        val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val iw = info.size.width
            val ih = info.size.height
            val s = max(w.toFloat() / iw, h.toFloat() / ih)
            if (s < 1f) d.setTargetSize(ceil(iw * s).toInt().coerceAtLeast(1), ceil(ih * s).toInt().coerceAtLeast(1))
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawCover(Canvas(out), src, w, h, Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return out
    }

    /** Carrega a foto privada de um template e refaz o corte para o formato escolhido. */
    fun loadCoverImage(file: File, w: Int = OUT_W, h: Int = OUT_H): Bitmap {
        val src = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = max(w.toFloat() / info.size.width, h.toFloat() / info.size.height)
            if (scale < 1f) {
                decoder.setTargetSize(
                    ceil(info.size.width * scale).toInt().coerceAtLeast(1),
                    ceil(info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawCover(Canvas(out), src, w, h, Paint(Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return out
    }
}
