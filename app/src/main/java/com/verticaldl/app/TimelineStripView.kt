package com.verticaldl.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Intervalo de uma fatia da fonte, mantido em milissegundos. */
data class TimelineSegment(val id: Long, val startMs: Long, val endMs: Long)

/** Faixa de clipes com seek por toque/arraste e indicador do clipe selecionado. */
class TimelineStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var durationMs: Long = 0L
        set(value) { field = value.coerceAtLeast(0L); invalidate() }
    var segments: List<TimelineSegment> = emptyList()
        set(value) { field = value.sortedBy { it.startMs }; invalidate() }
    var frames: List<android.graphics.Bitmap> = emptyList()
        set(value) { field = value; invalidate() }
    var playheadMs: Long = 0L
        set(value) { field = value.coerceIn(0L, durationMs.coerceAtLeast(0L)); invalidate() }
    var selectedSegmentId: Long? = null
        set(value) { field = value; invalidate() }
    var onSeekPosition: ((Long) -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF202027.toInt() }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF34343B.toInt() }
    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5530D5E0 }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF21CEDA.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(2f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF21CEDA.toInt(); strokeWidth = dp(2f)
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF21CEDA.toInt() }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val separatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0F1014.toInt(); strokeWidth = dp(2f)
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRoundRect(RectF(0f, 0f, w, h), dp(8f), dp(8f), bgPaint)
        if (segments.isEmpty() || durationMs <= 0L) {
            canvas.drawRoundRect(RectF(0f, 0f, w, h), dp(8f), dp(8f), emptyPaint)
            drawPlayhead(canvas, 0f, h)
            return
        }

        val total = segments.sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) }.coerceAtLeast(1L)
        var x = 0f
        segments.forEachIndexed { index, segment ->
            val fraction = (segment.endMs - segment.startMs).coerceAtLeast(0L).toFloat() / total
            val right = if (index == segments.lastIndex) w else x + w * fraction
            val rect = RectF(x, 0f, right, h)
            val frame = frameFor(segment)
            if (frame != null && right > x) {
                canvas.save()
                canvas.clipRect(rect)
                canvas.drawBitmap(frame, null, rect, thumbPaint)
                canvas.restore()
            } else {
                canvas.drawRect(rect, emptyPaint)
            }
            if (segment.id == selectedSegmentId) canvas.drawRect(rect, selectedPaint)
            canvas.drawRect(rect, borderPaint)
            if (index > 0) canvas.drawLine(x, 0f, x, h, separatorPaint)
            x = right
        }
        val markerX = positionFor(playheadMs, total, w)
        drawPlayhead(canvas, markerX, h)
    }

    private fun frameFor(segment: TimelineSegment): android.graphics.Bitmap? {
        if (frames.isEmpty()) return null
        val midpoint = (segment.startMs + segment.endMs) / 2L
        val ratio = if (durationMs > 0L) midpoint.toFloat() / durationMs else 0f
        val index = (ratio.coerceIn(0f, 0.999f) * frames.size).toInt().coerceIn(0, frames.lastIndex)
        return frames[index]
    }

    private fun positionFor(timeMs: Long, totalMs: Long, widthPx: Float): Float {
        var elapsed = 0L
        for (segment in segments) {
            val length = (segment.endMs - segment.startMs).coerceAtLeast(0L)
            if (timeMs <= segment.endMs) {
                val within = (timeMs - segment.startMs).coerceIn(0L, length)
                return widthPx * (elapsed + within).toFloat() / totalMs
            }
            elapsed += length
        }
        return widthPx
    }

    private fun drawPlayhead(canvas: Canvas, x: Float, h: Float) {
        val clamped = x.coerceIn(0f, width.toFloat())
        canvas.drawLine(clamped, dp(5f), clamped, h, linePaint)
        val half = dp(5f)
        canvas.drawCircle(clamped, dp(5f), half, markerPaint)
    }

    private fun timeForPosition(x: Float): Long {
        if (segments.isEmpty()) return 0L
        val total = segments.sumOf { (it.endMs - it.startMs).coerceAtLeast(0L) }.coerceAtLeast(1L)
        val target = (x.coerceIn(0f, width.toFloat()) / width.coerceAtLeast(1).toFloat() * total).toLong()
        var elapsed = 0L
        for (segment in segments) {
            val length = (segment.endMs - segment.startMs).coerceAtLeast(0L)
            if (target <= elapsed + length || segment == segments.last()) {
                return (segment.startMs + (target - elapsed).coerceIn(0L, length)).coerceIn(0L, durationMs)
            }
            elapsed += length
        }
        return segments.last().endMs
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (durationMs <= 0L || segments.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                playheadMs = timeForPosition(event.x)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                playheadMs = timeForPosition(event.x)
                onSeekPosition?.invoke(playheadMs)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
