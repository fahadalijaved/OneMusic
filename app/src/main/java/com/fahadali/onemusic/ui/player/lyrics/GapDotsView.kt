package com.fahadali.onemusic.ui.player.lyrics

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * An instrumental break, counted out rather than marked: three dots that light in turn across the break, so a long one reads as time
 * running down. The row only stands while the break plays: it swells open as the singing stops and closes as it comes back, so the
 * list carries no hole through the verses either side. Both the swell and the fill are read from the song position, so a break that
 * is not playing never redraws, and a paused one stands still.
 */
class GapDotsView(context: Context, frame: LyricsFrame, private val gutterPx: Int) : LyricRowView(context, frame) {

    private val dm = resources.displayMetrics
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm)

    private val rowPx = dp(LyricsMotion.GAP_ROW_DP)
    private val spacingPx = dp(LyricsMotion.GAP_ROW_SPACING_DP)
    private val dotPx = dp(LyricsMotion.GAP_DOT_DP)
    private val dotGapPx = dp(LyricsMotion.GAP_DOT_GAP_DP)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The break runs from [start] until [until] (the next line's start). */
    private var start = 0L
    private var until = 0L

    private var drawnFill = -1f
    private var heightPx = 0

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(com.fahadali.onemusic.R.string.lyrics_instrumental_break)
    }

    fun bind(index: Int, start: Long, until: Long) {
        this.index = index
        this.start = start
        this.until = if (until == Long.MAX_VALUE) start + MIN_LAST_GAP_MS else until
        heightPx = targetHeight()
        drawnFill = -1f
        requestLayout()
        invalidate()
        aim(animate = false)
    }

    /** How far open the row is (0..1) at this frame. */
    fun swell(): Float {
        if (!frame.synced) return 0f
        val pos = frame.positionMs
        if (pos < start) return 0f
        if (frame.reduceMotion) return if (pos < until) 1f else 0f
        if (pos < until) return EASING.getInterpolation(((pos - start).toFloat() / LyricsMotion.GAP_SWELL_IN_MS).coerceAtMost(1f))
        val peak = EASING.getInterpolation(((until - start).toFloat() / LyricsMotion.GAP_SWELL_IN_MS).coerceIn(0f, 1f))
        val closing = (pos - until).toFloat() / LyricsMotion.GAP_SWELL_OUT_MS
        if (closing >= 1f) return 0f
        return peak * (1f - CLOSE.getInterpolation(closing))
    }

    /** How far through the break the song is (0..1). */
    fun fill(): Float {
        val pos = frame.positionMs
        if (pos <= start) return 0f
        if (pos >= until) return 1f
        return (pos - start).toFloat() / (until - start).coerceAtLeast(1L)
    }

    private fun targetHeight(): Int = ((rowPx + spacingPx) * swell()).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), heightPx)
    }

    override fun onFrame() {
        val h = targetHeight()
        if (h != heightPx) {
            heightPx = h
            requestLayout()
            invalidate()
            return
        }
        if (h > 0 && abs(fill() - drawnFill) >= FILL_STEP) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val open = swell()
        val fill = fill()
        drawnFill = fill
        if (open <= 0f) return
        val radius = dotPx / 2f
        val stride = dotPx + dotGapPx
        val cy = rowPx / 2f
        val grow = LyricsMotion.GAP_REST_SCALE + (1f - LyricsMotion.GAP_REST_SCALE) * open
        canvas.save()
        canvas.scale(grow, grow, gutterPx.toFloat(), cy)
        for (dot in 0 until LyricsMotion.GAP_DOTS) {
            // Each dot owns its share of the break and fills across it, so they light left to right.
            val lit = (fill * LyricsMotion.GAP_DOTS - dot).coerceIn(0f, 1f)
            paint.color = frame.color
            paint.alpha = (255 * open * (LyricsMotion.GAP_DOT_REST_ALPHA + (1f - LyricsMotion.GAP_DOT_REST_ALPHA) * lit)).toInt()
            canvas.drawCircle(gutterPx + radius + dot * stride, cy, radius, paint)
        }
        canvas.restore()
    }

    companion object {
        /** A break at the very end has no next line to run to: it is given this long. */
        private const val MIN_LAST_GAP_MS = 4_000L

        /** The dots redraw when the fill moved this much (a few hundredths of a dot). */
        private const val FILL_STEP = 0.004f

        private val EASING = LyricsMotion.easing()
        private val CLOSE = FastOutSlowInInterpolator()
    }
}
