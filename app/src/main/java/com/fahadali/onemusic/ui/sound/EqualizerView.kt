package com.fahadali.onemusic.ui.sound

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.os.Bundle
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.animation.PathInterpolatorCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.sound.Bands
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The equalizer: a point for each band on the curve through them, low tones at the start. A finger anywhere takes the nearest band's point up or down in half decibels, with a tick at
 * each and a small hold at 0; the figure shows over the point while it is held. Another preset's curve flows into place.
 *
 * TalkBack finds a slider for every band.
 */
class EqualizerView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** Hears the bands a finger or TalkBack set. */
    var onBands: ((List<Float>) -> Unit)? = null

    private var bands = Bands.FLAT

    /** The bands as drawn, on their way to [bands]. */
    private val shown = FloatArray(Bands.COUNT)
    private var flow: ValueAnimator? = null
    private var held = -1

    private val density = resources.displayMetrics.density
    private val accent = ThemeColors.attr(context, androidx.appcompat.R.attr.colorPrimary)
    private val text = ThemeColors.textPrimary(context)
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(text, 0x1F)
        strokeWidth = density
    }
    private val stem = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(text, 0x14)
        strokeWidth = STEM_DP * density
        strokeCap = Paint.Cap.ROUND
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeWidth = LINE_DP * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val under = Paint(Paint.ANTI_ALIAS_FLAG)
    private val point = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ThemeColors.card(context) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeColors.textSecondary(context)
        textSize = resources.getDimension(R.dimen.equalizer_label)
        typeface = OneUiFont.of(OneUiFont.REGULAR)
        textAlign = Paint.Align.CENTER
    }
    private val figure = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeColors.card(context)
        textSize = resources.getDimension(R.dimen.equalizer_figure)
        textAlign = Paint.Align.CENTER
        typeface = OneUiFont.of(OneUiFont.BOLD)
    }
    private val curve = Path()
    private val fill = Path()

    private var plotLeft = 0f
    private var plotRight = 0f
    private var plotTop = 0f
    private var plotBottom = 0f

    private val touch = Touch()

    init {
        isFocusable = true
        ViewCompat.setAccessibilityDelegate(this, touch)
    }

    /** Shows [bands], flowing there when [animate]. A held point stays with its finger. */
    fun show(bands: List<Float>, animate: Boolean) {
        if (held >= 0) return
        if (bands == this.bands) return
        this.bands = bands
        flow?.cancel()
        if (!animate || !isLaidOut || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
            arrive()
            return
        }
        val from = shown.copyOf()
        flow = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = FLOW_MS
            interpolator = PathInterpolatorCompat.create(0.22f, 0.25f, 0f, 1f)
            addUpdateListener {
                val t = it.animatedValue as Float
                for (i in shown.indices) shown[i] = from[i] + (bands[i] - from[i]) * t
                if (t >= 1f) flow = null
                invalidate()
            }
            start()
        }
        touch.invalidateRoot()
    }

    private fun arrive() {
        flow = null
        for (i in shown.indices) shown[i] = bands[i]
        invalidate()
        touch.invalidateRoot()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else OFF_ALPHA
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        flow?.cancel()
        arrive()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val side = SIDE_DP * density
        plotLeft = paddingLeft + side + SCALE_DP * density
        plotRight = w - paddingRight - side
        plotTop = paddingTop + TOP_DP * density
        plotBottom = h - paddingBottom - LABELS_DP * density
        under.shader = LinearGradient(
            0f, plotTop, 0f, plotBottom, ColorUtils.setAlphaComponent(accent, 0x59), ColorUtils.setAlphaComponent(accent, 0x05), Shader.TileMode.CLAMP,
        )
    }

    /** Bands stand evenly, an octave apart. */
    private fun xOf(band: Int) = plotLeft + (plotRight - plotLeft) * (band + 0.5f) / Bands.COUNT

    private fun yOf(db: Float) = plotTop + (plotBottom - plotTop) * (1 - (db.coerceIn(-SHOWN_DB, SHOWN_DB) + SHOWN_DB) / (2 * SHOWN_DB))

    private fun dbOf(y: Float) = ((1 - (y - plotTop) / (plotBottom - plotTop)) * 2 * SHOWN_DB - SHOWN_DB).coerceIn(-Bands.RANGE_DB, Bands.RANGE_DB)

    override fun onDraw(canvas: Canvas) {
        if (plotRight <= plotLeft) return
        canvas.drawLine(plotLeft, yOf(0f), plotRight, yOf(0f), grid)
        for (db in floatArrayOf(Bands.RANGE_DB, 0f, -Bands.RANGE_DB)) {
            val words = if (db == 0f) "0" else String.format(Locale.getDefault(), "%+.0f", db).replace('-', '\u2212')
            canvas.drawText(words, plotLeft - SCALE_DP * density / 2, yOf(db) - (label.ascent() + label.descent()) / 2, label)
        }
        for (i in 0 until Bands.COUNT) {
            canvas.drawLine(xOf(i), yOf(Bands.RANGE_DB), xOf(i), yOf(-Bands.RANGE_DB), stem)
            canvas.drawText(LABELS[i], xOf(i), height - paddingBottom - LABEL_UP_DP * density, label)
        }
        // Through the points, flat before the first and after the last.
        curve.rewind()
        curve.moveTo(plotLeft, yOf(shown[0]))
        curve.lineTo(xOf(0), yOf(shown[0]))
        for (i in 1 until Bands.COUNT) {
            val half = (xOf(i) - xOf(i - 1)) / 2
            curve.cubicTo(xOf(i - 1) + half, yOf(shown[i - 1]), xOf(i) - half, yOf(shown[i]), xOf(i), yOf(shown[i]))
        }
        curve.lineTo(plotRight, yOf(shown[Bands.COUNT - 1]))
        fill.set(curve)
        fill.lineTo(plotRight, plotBottom)
        fill.lineTo(plotLeft, plotBottom)
        fill.close()
        canvas.drawPath(fill, under)
        canvas.drawPath(curve, line)
        for (i in 0 until Bands.COUNT) {
            val x = xOf(i)
            val y = yOf(shown[i])
            val r = (if (i == held) POINT_HELD_DP else POINT_DP) * density
            canvas.drawCircle(x, y, r, point)
            canvas.drawCircle(x, y, r - RING_DP * density, hole)
            if (i == held) drawFigure(canvas, x, y - r)
        }
    }

    private fun drawFigure(canvas: Canvas, x: Float, over: Float) {
        val words = say(bands[held])
        val half = figure.measureText(words) / 2 + 8 * density
        val middle = x.coerceIn(paddingLeft + half, width - paddingRight - half)
        val bottom = (over - 6 * density).coerceAtLeast(FIGURE_DP * density)
        val top = bottom - FIGURE_DP * density
        canvas.drawRoundRect(middle - half, top, middle + half, bottom, FIGURE_DP * density / 2, FIGURE_DP * density / 2, point)
        canvas.drawText(words, middle, (top + bottom) / 2 - (figure.ascent() + figure.descent()) / 2, figure)
    }

    private fun say(db: Float): String = String.format(Locale.getDefault(), "%+.1f", db).let { if (db == 0f) "0" else it }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                flow?.cancel()
                arrive()
                held = (0 until Bands.COUNT).minBy { abs(xOf(it) - event.x) }
                Haptics.tick(this)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (held < 0) return false
                // The point starts to follow once the finger has really moved: a tap changes nothing.
                val db = dbOf(event.y)
                if (!moving && abs(db - bands[held]) < START_DB) return true
                moving = true
                set(held, if (abs(db) < HOLD_DB) 0f else (db * 2).roundToInt() / 2f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                held = -1
                moving = false
                invalidate()
            }
        }
        return true
    }

    private var moving = false

    private fun set(band: Int, db: Float) {
        if (bands[band] == db) return
        bands = bands.toMutableList().also { it[band] = db }
        shown[band] = db
        Haptics.tick(this)
        invalidate()
        touch.invalidateVirtualView(band)
        onBands?.invoke(bands)
    }

    override fun dispatchHoverEvent(event: MotionEvent) = touch.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent) = touch.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val band = touch.keyboardFocusedVirtualViewId
        if (band in 0 until Bands.COUNT && isEnabled) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PLUS -> return true.also { step(band, 1f) }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MINUS -> return true.also { step(band, -1f) }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        touch.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    private fun step(band: Int, by: Float) = set(band, (bands[band] + by).coerceIn(-Bands.RANGE_DB, Bands.RANGE_DB))

    private inner class Touch : ExploreByTouchHelper(this@EqualizerView) {

        override fun getVirtualViewAt(x: Float, y: Float): Int = if (y < plotTop || y > plotBottom) INVALID_ID else (0 until Bands.COUNT).minBy { abs(xOf(it) - x) }

        override fun getVisibleVirtualViews(ids: MutableList<Int>) {
            ids += 0 until Bands.COUNT
        }

        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val half = (plotRight - plotLeft) / Bands.COUNT / 2
            @Suppress("DEPRECATION")
            node.setBoundsInParent(Rect((xOf(id) - half).toInt(), plotTop.toInt(), (xOf(id) + half).toInt(), plotBottom.toInt().coerceAtLeast(plotTop.toInt() + 1)))
            node.className = "android.widget.SeekBar"
            node.contentDescription = context.getString(R.string.equalizer_band, spoken(id), say(bands[id]))
            node.rangeInfo = AccessibilityNodeInfoCompat.RangeInfoCompat(
                AccessibilityNodeInfoCompat.RangeInfoCompat.RANGE_TYPE_FLOAT, -Bands.RANGE_DB, Bands.RANGE_DB, bands[id],
            )
            node.isEnabled = isEnabled
            if (isEnabled) {
                node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_FORWARD)
                node.addAction(AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_SCROLL_BACKWARD)
            }
        }

        override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: Bundle?): Boolean {
            when (action) {
                AccessibilityNodeInfoCompat.ACTION_SCROLL_FORWARD -> step(id, 1f)
                AccessibilityNodeInfoCompat.ACTION_SCROLL_BACKWARD -> step(id, -1f)
                else -> return false
            }
            sendEventForVirtualView(id, AccessibilityEvent.TYPE_VIEW_SELECTED)
            return true
        }

        private fun spoken(band: Int): String =
            if (Bands.HZ[band] < 1_000) context.getString(R.string.equalizer_hz, Bands.HZ[band]) else context.getString(R.string.equalizer_khz, Bands.HZ[band] / 1_000)
    }

    companion object {
        private val LABELS = Bands.HZ.map { if (it < 1_000) "$it" else "${it / 1_000}k" }

        /** What the height stands for: a little more than a band's reach. */
        private const val SHOWN_DB = 11f
        private const val SCALE_DP = 24f
        const val SIDE_DP = 4f
        private const val TOP_DP = 28f
        private const val LABELS_DP = 26f
        private const val LABEL_UP_DP = 4f
        private const val STEM_DP = 3f
        private const val LINE_DP = 2.5f
        private const val POINT_DP = 7f
        private const val POINT_HELD_DP = 10f
        private const val RING_DP = 2.5f
        private const val FIGURE_DP = 24f
        private const val HOLD_DB = 0.7f
        private const val START_DB = 0.8f
        private const val FLOW_MS = 400L
        private const val OFF_ALPHA = 0.4f
    }
}
