package com.verticaldl.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** Intervalo de uma fatia da fonte, mantido em milissegundos. */
enum class SegmentTransition(val label: String) {
    NONE("Sem transição"), ZOOM_IN("Zoom in"), ZOOM_OUT("Zoom out");

    companion object {
        fun fromName(name: String?): SegmentTransition = values().firstOrNull {
            it.name.equals(name?.trim(), ignoreCase = true) || it.label.equals(name?.trim(), ignoreCase = true)
        } ?: NONE
    }
}

data class TimelineSegment(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val transitionAfter: SegmentTransition = SegmentTransition.NONE,
    val transitionDurationMs: Long = 450L,
)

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
    var onSegmentSelected: ((TimelineSegment) -> Unit)? = null
    private var viewportStartCompactMs = 0.0

    var zoomLevel: Float = 1f
        set(value) {
            val next = if (value.isFinite()) value.coerceIn(1f, 8f) else 1f
            if (field != next) {
                field = next
                val total = totalLength().toDouble().coerceAtLeast(1.0)
                val visible = (total / field.toDouble()).coerceIn(1.0, total)
                viewportStartCompactMs = (compactPosition(playheadMs) - visible / 2.0).coerceIn(0.0, total - visible)
            }
            invalidate()
        }

    /** Define o zoom horizontal, mantendo o playhead na mesma posição temporal. */
    fun setZoomLevel(level: Float) {
        zoomLevel = level
    }

    /** Altera o zoom multiplicativamente, mantendo o playhead na mesma posição temporal. */
    fun zoomBy(factor: Float) {
        if (factor.isFinite() && factor > 0f) setZoomLevel(zoomLevel * factor)
    }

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
    private fun segmentLength(segment: TimelineSegment) = (segment.endMs - segment.startMs).coerceAtLeast(0L)
    private fun totalLength() = segments.sumOf(::segmentLength).coerceAtLeast(0L)

    /** Posição do tempo de origem no eixo temporal compacto (sem lacunas/excluídos). */
    private fun compactPosition(timeMs: Long): Long {
        var elapsed = 0L
        for (segment in segments) {
            val length = segmentLength(segment)
            if (timeMs <= segment.endMs) return (elapsed + (timeMs - segment.startMs).coerceIn(0L, length)).coerceAtLeast(0L)
            elapsed += length
        }
        return elapsed
    }

    private fun viewport(): Pair<Double, Double> {
        val total = totalLength().toDouble().coerceAtLeast(1.0)
        val visible = (total / zoomLevel.toDouble()).coerceIn(1.0, total)
        val start = viewportStartCompactMs.coerceIn(0.0, total - visible)
        return start to visible
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRoundRect(RectF(0f, 0f, w, h), dp(8f), dp(8f), bgPaint)
        if (segments.isEmpty() || durationMs <= 0L || totalLength() <= 0L || w <= 0f) {
            canvas.drawRoundRect(RectF(0f, 0f, w, h), dp(8f), dp(8f), emptyPaint)
            drawPlayhead(canvas, 0f, h)
            return
        }

        val (viewStart, viewLength) = viewport()
        var elapsed = 0.0
        segments.forEachIndexed { index, segment ->
            val length = segmentLength(segment).toDouble()
            val segStart = elapsed
            val segEnd = elapsed + length
            elapsed = segEnd
            val visibleStart = maxOf(segStart, viewStart)
            val visibleEnd = minOf(segEnd, viewStart + viewLength)
            if (visibleEnd <= visibleStart) return@forEachIndexed
            val left = (((visibleStart - viewStart) / viewLength) * w).toFloat().coerceIn(0f, w)
            val right = (((visibleEnd - viewStart) / viewLength) * w).toFloat().coerceIn(0f, w)
            val rect = RectF(left, 0f, right, h)
            val frame = frameFor(segment)
            if (frame != null && right > left) {
                canvas.save()
                canvas.clipRect(rect)
                canvas.drawBitmap(frame, null, rect, thumbPaint)
                canvas.restore()
            } else canvas.drawRect(rect, emptyPaint)
            if (segment.id == selectedSegmentId) canvas.drawRect(rect, selectedPaint)
            canvas.drawRect(rect, borderPaint)
            if (index > 0 && segStart in (viewStart + 0.0001)..(viewStart + viewLength)) {
                canvas.drawLine(left, 0f, left, h, separatorPaint)
            }
        }
        val markerX = positionFor(playheadMs, w, viewStart, viewLength)
        drawPlayhead(canvas, markerX, h)
    }

    private fun frameFor(segment: TimelineSegment): android.graphics.Bitmap? {
        if (frames.isEmpty()) return null
        val midpoint = segment.startMs + (segmentLength(segment) / 2L)
        val ratio = if (durationMs > 0L) midpoint.toFloat() / durationMs else 0f
        val index = (ratio.coerceIn(0f, 0.999f) * frames.size).toInt().coerceIn(0, frames.lastIndex)
        return frames[index]
    }

    private fun positionFor(timeMs: Long, widthPx: Float, viewStart: Double, viewLength: Double): Float {
        val x = ((compactPosition(timeMs).toDouble() - viewStart) / viewLength * widthPx).toFloat()
        return x.coerceIn(0f, widthPx)
    }

    private fun drawPlayhead(canvas: Canvas, x: Float, h: Float) {
        val clamped = x.coerceIn(0f, width.toFloat())
        canvas.drawLine(clamped, dp(5f), clamped, h, linePaint)
        val half = dp(5f)
        canvas.drawCircle(clamped, dp(5f), half, markerPaint)
    }

    private fun segmentAtCompact(target: Long): TimelineSegment? {
        var elapsed = 0L
        for (segment in segments) {
            val length = segmentLength(segment)
            if (target < elapsed + length || segment == segments.last()) return segment
            elapsed += length
        }
        return null
    }

    private fun timeForPosition(x: Float): Long {
        if (segments.isEmpty()) return 0L
        val total = totalLength().coerceAtLeast(1L)
        val (start, visible) = viewport()
        val fraction = (x.coerceIn(0f, width.toFloat()) / width.coerceAtLeast(1).toFloat()).toDouble()
        val target = (start + fraction * visible).toLong().coerceIn(0L, total)
        var elapsed = 0L
        for (segment in segments) {
            val length = segmentLength(segment)
            if (target < elapsed + length || segment == segments.last()) {
                return (segment.startMs + (target - elapsed).coerceIn(0L, length)).coerceIn(0L, durationMs)
            }
            elapsed += length
        }
        return segments.last().endMs
    }

    private fun updateFromTouch(x: Float, autoPan: Boolean = false) {
        if (autoPan && zoomLevel > 1f && width > 0) {
            val (start, visible) = viewport()
            val fraction = (x / width.toFloat()).coerceIn(0f, 1f)
            val edgeBand = 0.18f
            val pan = when {
                fraction > 1f - edgeBand -> visible * ((fraction - (1f - edgeBand)) / edgeBand) * 0.06
                fraction < edgeBand -> -visible * ((edgeBand - fraction) / edgeBand) * 0.06
                else -> 0.0
            }
            val total = totalLength().toDouble().coerceAtLeast(1.0)
            viewportStartCompactMs = (start + pan).coerceIn(0.0, total - visible)
        }
        playheadMs = timeForPosition(x)
        val selected = segmentAtCompact(compactPosition(playheadMs))
        if (selected != null) {
            selectedSegmentId = selected.id
            onSegmentSelected?.invoke(selected)
        }
        onSeekPosition?.invoke(playheadMs)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (durationMs <= 0L || segments.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                updateFromTouch(event.x)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, autoPan = true)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_UP -> {
                updateFromTouch(event.x)
                performClick()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
