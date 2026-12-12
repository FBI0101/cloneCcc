package com.verticaldl.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.content.Context
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.roundToInt

enum class CorTitulo(val texto: Int, val caixa: Int) {
    BRANCO(Color.WHITE, Color.argb(160, 0, 0, 0)),
    PRETO(Color.BLACK, Color.argb(190, 255, 255, 255)),
    AMARELO(Color.rgb(255, 214, 0), Color.argb(160, 0, 0, 0)),
}

/** size em pixels para uma saída de 1080px de largura; escala proporcionalmente nos outros formatos. */
data class TitleConfig(
    val show: Boolean = false,
    val text: String = "",
    val size: Float = 64f,
    val posY: Float = 0.06f,
    val posX: Float = 0.5f,
    val cor: CorTitulo = CorTitulo.BRANCO,
    val caixa: Boolean = false,
    val customColor: Int? = null,
    val fonte: TitleFont = TitleFont.PADRAO,
)

/**
 * Desenha o título numa imagem PNG transparente com a largura do vídeo final.
 * A mesma imagem é usada na prévia e sobreposta pelo FFmpeg no vídeo final,
 * então não depende de fontes dentro do FFmpeg.
 */
object TitleRenderer {

    private const val MARGIN = 60

    fun render(cfg: TitleConfig, width: Int = VideoLayout.OUT_W, context: Context): Bitmap? {
        val text = cfg.text.trim()
        if (!cfg.show || text.isEmpty()) return null
        val scale = width.toFloat() / VideoLayout.OUT_W
        val margin = (MARGIN * scale).roundToInt().coerceAtLeast(1)
        val textSize = cfg.size * scale

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.textSize = textSize
            typeface = cfg.fonte.resolve(context)
            color = cfg.customColor ?: cfg.cor.texto
            // sombra deixa legível em qualquer fundo (exceto texto preto, que fica limpo)
            if (!cfg.caixa && cfg.cor != CorTitulo.PRETO) {
                setShadowLayer(textSize * 0.10f, 0f, textSize * 0.04f, Color.argb(220, 0, 0, 0))
            }
        }

        val textWidth = (width - margin * 2).coerceAtLeast(1)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(0f, 1.08f)
            .setMaxLines(4)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        val maxLineWidth = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
        val maxShift = ((width - maxLineWidth) / 2f - margin).coerceAtLeast(0f)
        val textShift = (cfg.posX.coerceIn(0f, 1f) - 0.5f) * 2f * maxShift

        val padV = (textSize * 0.35f).roundToInt()
        val padH = (textSize * 0.45f).roundToInt()
        val bmp = Bitmap.createBitmap(width, layout.height + padV * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        if (cfg.caixa) {
            val maxLine = maxLineWidth
            val left = (width - maxLine) / 2f - padH + textShift
            val box = RectF(left.coerceAtLeast(8f), 0f, (width - left).coerceAtMost(width - 8f), bmp.height.toFloat())
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cfg.cor.caixa }
            c.drawRoundRect(box, textSize * 0.3f, textSize * 0.3f, boxPaint)
        }

        c.translate(margin.toFloat() + textShift, padV.toFloat())
        layout.draw(c)
        return bmp
    }

    /** Posição Y (em pixels do vídeo final) onde a imagem do título começa. */
    fun y(titleH: Int, posY: Float, outH: Int = VideoLayout.OUT_H): Int =
        ((outH - titleH) * posY).roundToInt().coerceAtLeast(0)
}
