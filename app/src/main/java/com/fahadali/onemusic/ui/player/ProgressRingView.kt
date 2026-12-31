package com.fahadali.onemusic.ui.player

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * The mini player's song progress as a thin ring around the play / pause button: a faint full track, what is loaded ahead a
 * little stronger, and the played part in the bar's accent, starting at twelve o'clock and running clockwise.
 *
 * Same numbers as a progress bar ([max], [progress], [secondaryProgress]) so the bar drives it the same way. It draws only;
 * it takes no touches, so a tap goes to the button under it.
 */
class ProgressRingView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    var max = 10_000
        set(value) { field = value.coerceAtLeast(1); invalidate() }

    var progress = 0
        set(value) { if (field != value) { field = value.coerceIn(0, max); invalidate() } }

    var secondaryProgress = 0
        set(value) { if (field != value) { field = value.coerceIn(0, max); invalidate() } }

    private val stroke = resources.displayMetrics.density * STROKE_DP
    private val track = paint()
    private val loaded = paint()
    private val played = paint()
    private val oval = RectF()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The ring's colours: [played] for the part heard, [loaded] for what is loaded ahead, [track] for the rest. */
    fun setColors(played: Int, loaded: Int, track: Int) {
        this.played.color = played
        this.loaded.color = loaded
        this.track.color = track
        invalidate()
    }

    /** About how many pixels the played arc grows over the whole song (its circumference). */
    val lengthPx: Int get() = (Math.PI * (minOf(width, height) - stroke)).toInt().coerceAtLeast(1)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val size = minOf(w, h) - stroke
        val left = (w - size) / 2f
        val top = (h - size) / 2f
        oval.set(left, top, left + size, top + size)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawOval(oval, track)
        val ahead = secondaryProgress * FULL / max
        if (ahead > 0f) canvas.drawArc(oval, START, ahead, false, loaded)
        val heard = progress * FULL / max
        if (heard > 0f) canvas.drawArc(oval, START, heard, false, played)
    }

    private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
    }

    private companion object {
        const val STROKE_DP = 2.5f
        const val START = -90f
        const val FULL = 360f
    }
}
