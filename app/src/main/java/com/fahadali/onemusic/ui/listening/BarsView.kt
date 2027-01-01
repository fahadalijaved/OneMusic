package com.fahadali.onemusic.ui.listening

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Listening as bars, one to a day, a month or an hour: thin, round at the top, standing on the line they start from, all in the
 * accent. The scale is two faint lines with their figures at the end. A finger on a bar (or along them) says over it what it is and
 * how much; the others step back meanwhile.
 */
class BarsView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    class Bar(val value: Long, val tick: String, val told: String)

    private var bars: List<Bar> = emptyList()
    private var most = 0L
    private var scale: (Long) -> String = { "" }
    private var step = 0L
    private var steps = 0
    private var held = -1
    private var grown = 1f
    private var growing: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private val accent = ThemeColors.attr(context, androidx.appcompat.R.attr.colorPrimary)
    private val text = ThemeColors.textPrimary(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint().apply {
        color = ColorUtils.setAlphaComponent(text, 0x1A)
        strokeWidth = density
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.brief_fine)
        textSize = resources.getDimension(R.dimen.listening_tick)
        typeface = OneUiFont.of(OneUiFont.REGULAR)
    }
    private val tip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = text }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ThemeColors.page(context)
        textSize = resources.getDimension(R.dimen.listening_tip)
        typeface = OneUiFont.of(OneUiFont.REGULAR)
        textAlign = Paint.Align.CENTER
    }
    private val path = Path()
    private val box = RectF()

    /** Shows [bars], the scale's lines [unit] (or a round number of them) apart and written by [scale]. */
    fun show(bars: List<Bar>, unit: Long, scale: (Long) -> String, animate: Boolean) {
        this.bars = bars
        this.scale = scale
        held = -1
        val top = bars.maxOfOrNull { it.value } ?: 0L
        // Two lines over the ground line at most, at round figures.
        val times = generateSequence(1L) { it * 2 }.first { unit * it * 2 >= top }
        step = unit * times
        steps = ceil(top / step.toFloat()).roundToInt().coerceIn(1, 2)
        most = step * steps
        growing?.cancel()
        grown = 1f
        if (animate && isLaidOut && isShown && ValueAnimator.areAnimatorsEnabled()) {
            growing = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = GROW_MS
                interpolator = android.view.animation.PathInterpolator(0.22f, 0.25f, 0f, 1f)
                addUpdateListener {
                    grown = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        invalidate()
    }

    private val scaleWidth: Float get() = (1..steps).maxOfOrNull { label.measureText(scale(step * it)) }?.plus(SCALE_GAP_DP * density) ?: 0f

    override fun onDraw(canvas: Canvas) {
        if (bars.isEmpty() || most == 0L) return
        val left = paddingLeft.toFloat()
        val right = width - paddingRight - scaleWidth
        val top = paddingTop + TOP_DP * density
        val bottom = height - paddingBottom - TICKS_DP * density
        label.textAlign = Paint.Align.LEFT
        for (i in 0..steps) {
            val y = bottom - (bottom - top) * i / steps
            canvas.drawLine(left, y, right, y, grid)
            if (i > 0) canvas.drawText(scale(step * i), right + SCALE_GAP_DP * density, y - (label.ascent() + label.descent()) / 2, label)
        }
        val slot = (right - left) / bars.size
        val wide = minOf(slot - GAP_DP * density, MOST_WIDE_DP * density).coerceAtLeast(2 * density)
        val round = minOf(wide / 2, ROUND_DP * density)
        label.textAlign = Paint.Align.CENTER
        bars.forEachIndexed { i, bar ->
            val middle = left + slot * (i + 0.5f)
            if (bar.value > 0) {
                val high = ((bottom - top) * bar.value / most * grown).coerceAtLeast(2 * density)
                fill.color = if (held < 0 || held == i) accent else ColorUtils.setAlphaComponent(accent, 0x59)
                box.set(middle - wide / 2, bottom - high, middle + wide / 2, bottom)
                val r = minOf(round, high)
                path.rewind()
                path.addRoundRect(box, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
                canvas.drawPath(path, fill)
            }
            if (bar.tick.isNotEmpty()) {
                val half = label.measureText(bar.tick) / 2
                canvas.drawText(bar.tick, middle.coerceIn(left + half, maxOf(left + half, width - paddingRight - half)), height - paddingBottom - 3 * density, label)
            }
        }
        if (held in bars.indices) drawTip(canvas, left + slot * (held + 0.5f))
    }

    /** Over the bars' tops, where the picture begins. */
    private fun drawTip(canvas: Canvas, at: Float) {
        val words = bars[held].told
        val half = tipText.measureText(words) / 2 + 10 * density
        val middle = at.coerceIn(paddingLeft + half, (width - paddingRight - half).coerceAtLeast(paddingLeft + half))
        val high = TIP_DP * density
        box.set(middle - half, paddingTop.toFloat(), middle + half, paddingTop + high)
        canvas.drawRoundRect(box, high / 2, high / 2, tip)
        canvas.drawText(words, middle, box.centerY() - (tipText.ascent() + tipText.descent()) / 2, tipText)
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // The whole picture is told in words by its description.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bars.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val across = (event.x - paddingLeft) / (width - paddingLeft - paddingRight - scaleWidth)
                val i = (across * bars.size).toInt().coerceIn(bars.indices)
                if (i != held) {
                    held = i
                    Haptics.tick(this)
                    invalidate()
                }
                // Along the bars it is this picture's; down the page, the page's.
                if (event.actionMasked == MotionEvent.ACTION_DOWN) removeCallbacks(letGo)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> postDelayed(letGo, HOLD_MS)
        }
        return true
    }

    private val letGo = Runnable {
        held = -1
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(letGo)
        growing?.cancel()
        grown = 1f
        held = -1
    }

    private companion object {
        const val TOP_DP = 8f
        const val TICKS_DP = 20f
        const val SCALE_GAP_DP = 8f
        const val GAP_DP = 2f
        const val MOST_WIDE_DP = 14f
        const val ROUND_DP = 4f
        const val TIP_DP = 26f
        const val GROW_MS = 400L
        const val HOLD_MS = 1_800L
    }
}
