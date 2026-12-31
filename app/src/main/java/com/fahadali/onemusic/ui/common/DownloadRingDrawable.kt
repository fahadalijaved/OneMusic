package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import dev.oneuiproject.oneui.R as OuiR

/**
 * A download's progress as a ring: a thin track, and an arc in the accent colour filled clockwise from the top to [fraction]. It is
 * meant to sit where an icon would (a row's 24dp end button, a page action's 28dp icon, a row's 14dp badge).
 *
 *  - [fraction] null, or [waiting]: nothing is arriving (queued, held for the network, the length not known yet), drawn as a dotted
 *    track with no accent at all, so it never reads as a download under way; the accent arc is only ever bytes that arrived (a
 *    waiting album keeps the arc of the songs it has). Nothing spins.
 *  - [paused]: the ring with two short bars in its middle.
 *  - [failed]: One UI's error glyph in the error colour in place of the ring.
 *
 * One drawable per view, changed in place ([setFraction], [setPaused], [setFailed]): each change redraws it, and only when it
 * changes. It never animates on its own (no frame callback, no animator), so the ring moves exactly as often as progress arrives,
 * and a test's paused looper is never kept busy by it.
 */
class DownloadRingDrawable(context: Context, sizeDp: Int = SIZE_ROW_DP) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val size = (sizeDp * density).toInt()

    /** The ring's width: a tenth of its size, at least 1.5dp (the 14dp badge) and at most 3dp (the 28dp page action). */
    private val stroke = (sizeDp * density / 10f).coerceIn(1.5f * density, 3f * density)
    private val accent = ThemeColors.attr(context, androidx.appcompat.R.attr.colorPrimary)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        color = ColorUtils.setAlphaComponent(ThemeColors.textPrimary(context), TRACK_ALPHA)
    }
    /** The waiting track: the same ring, dotted, a little stronger than the plain track so the dots read at 14dp. */
    private val dotted = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = ColorUtils.setAlphaComponent(ThemeColors.textPrimary(context), DOTTED_ALPHA)
    }
    private var dottedRadius = -1f
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        color = accent
    }
    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accent
    }
    private val oval = RectF()
    private val bar = RectF()
    private val error: Drawable? = ContextCompat.getDrawable(context, OuiR.drawable.ic_oui_error)?.mutate()?.apply {
        setTint(context.getColor(dev.oneuiproject.oneui.design.R.color.oui_des_functional_red_color))
    }

    /** Where the arc ends, 0..1; null for the still quarter arc of a download that measures nothing yet. */
    var fraction: Float? = null
        private set

    var paused: Boolean = false
        private set

    var failed: Boolean = false
        private set

    /** Held (offline, Wi-Fi, storage, its turn): the dotted track, with the arc of what arrived kept. */
    var waiting: Boolean = false
        private set

    /** Sets the arc's end (clamped to 0..1). Redraws only when it moved. */
    fun setFraction(value: Float?) {
        val clamped = value?.let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }
        if (clamped == fraction) return
        fraction = clamped
        invalidateSelf()
    }

    fun setPaused(value: Boolean) {
        if (value == paused) return
        paused = value
        invalidateSelf()
    }

    fun setFailed(value: Boolean) {
        if (value == failed) return
        failed = value
        invalidateSelf()
    }

    /** All at once (a row bound again): one redraw at most. */
    fun set(fraction: Float?, paused: Boolean, failed: Boolean, waiting: Boolean = false) {
        val clamped = fraction?.let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }
        if (clamped == this.fraction && paused == this.paused && failed == this.failed && waiting == this.waiting) return
        this.fraction = clamped
        this.paused = paused
        this.failed = failed
        this.waiting = waiting
        invalidateSelf()
    }

    /** Whether it is drawn as waiting: the dotted track. */
    val dottedTrack: Boolean get() = !paused && (waiting || fraction == null)

    /** The sweep the arc is drawn with, in degrees: at least a dot once anything has landed, none when nothing is known. */
    val sweep: Float get() = sweepOf(fraction)

    override fun getIntrinsicWidth() = size

    override fun getIntrinsicHeight() = size

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        error?.bounds = bounds
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        if (failed) {
            error?.draw(canvas)
            return
        }
        val side = minOf(b.width(), b.height()).toFloat()
        val inset = stroke / 2f + side * RING_INSET
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val r = side / 2f - inset
        oval.set(cx - r, cy - r, cx + r, cy + r)
        if (dottedTrack) {
            if (r != dottedRadius) {
                // Round dots, evenly round the ring: a dash of almost nothing with round caps is a dot the stroke's width.
                val step = (2f * Math.PI.toFloat() * r) / DOTS
                dotted.pathEffect = DashPathEffect(floatArrayOf(0.01f, step - 0.01f), 0f)
                dottedRadius = r
            }
            canvas.drawArc(oval, START_ANGLE, 360f, false, dotted)
        } else {
            canvas.drawArc(oval, 0f, 360f, false, track)
        }
        val sweep = sweep
        if (sweep > 0f) canvas.drawArc(oval, START_ANGLE, sweep, false, arc)
        if (paused) {
            // Two short upright bars, a third of the ring's inside apart.
            val h = r * 0.8f
            val w = maxOf(stroke * 0.8f, r * 0.22f)
            val gap = r * 0.22f
            bar.set(cx - gap / 2f - w, cy - h / 2f, cx - gap / 2f, cy + h / 2f)
            canvas.drawRoundRect(bar, w / 2f, w / 2f, bars)
            bar.set(cx + gap / 2f, cy - h / 2f, cx + gap / 2f + w, cy + h / 2f)
            canvas.drawRoundRect(bar, w / 2f, w / 2f, bars)
        }
    }

    override fun setAlpha(alpha: Int) {
        track.alpha = TRACK_ALPHA * alpha / 255
        dotted.alpha = DOTTED_ALPHA * alpha / 255
        arc.alpha = alpha
        bars.alpha = alpha
        error?.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        track.colorFilter = colorFilter
        dotted.colorFilter = colorFilter
        arc.colorFilter = colorFilter
        bars.colorFilter = colorFilter
        error?.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** A row's end button. */
        const val SIZE_ROW_DP = 24

        /** A page's Download action. */
        const val SIZE_ACTION_DP = 28

        /** A row's badge, before its subtitle. */
        const val SIZE_BADGE_DP = 14

        /** The arc starts at the top. */
        const val START_ANGLE = -90f

        /** The smallest sweep once something has landed: a dot, so a started download never looks like one not started. */
        const val MIN_SWEEP = 6f

        /** The sweep of a download that measures nothing yet: none (it is drawn dotted instead). */
        const val UNKNOWN_SWEEP = 0f

        private const val TRACK_ALPHA = 0x33
        private const val DOTTED_ALPHA = 0x8C

        /** Dots round a waiting ring. */
        private const val DOTS = 10
        private const val RING_INSET = 0.06f

        fun sweepOf(fraction: Float?): Float = when {
            fraction == null -> UNKNOWN_SWEEP
            fraction <= 0f -> 0f
            else -> (fraction * 360f).coerceIn(MIN_SWEEP, 360f)
        }
    }
}
