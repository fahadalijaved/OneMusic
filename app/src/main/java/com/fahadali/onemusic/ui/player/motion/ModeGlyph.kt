package com.fahadali.onemusic.ui.player.motion

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.PathParser
import androidx.core.graphics.withRotation
import androidx.core.graphics.withSave
import dev.oneuiproject.oneui.R as OneUiR

/** A glyph of a switch-like player button that redraws itself from one state to the next, in one colour (its button's, pale while that is off). */
abstract class ModeGlyph(private val takesMs: Long, private val sizePx: Int) : Drawable() {

    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var running: ValueAnimator? = null
    private var tint: ColorStateList? = null

    /** How far the drawing under way is (0..1); 1: at rest. */
    protected var at = 1f
        private set

    /** Draws itself anew, over time when [animate]. */
    protected fun redraw(animate: Boolean) {
        running?.cancel()
        running = null
        if (!animate) {
            at = 1f
            invalidateSelf()
            return
        }
        at = 0f
        running = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = takesMs
            interpolator = Ease.EVEN
            addUpdateListener {
                at = it.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        // Off screen nothing is left half drawn.
        if (!visible && at < 1f) redraw(animate = false)
        return super.setVisible(visible, restart)
    }

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        colour()
    }

    override fun isStateful() = tint?.isStateful == true

    override fun onStateChange(state: IntArray): Boolean {
        val before = fill.color
        colour()
        return fill.color != before
    }

    private fun colour() {
        coloured(tint?.let { it.getColorForState(state, it.defaultColor) } ?: BLACK)
        invalidateSelf()
    }

    /** All that is drawn has [color] from now on. */
    protected open fun coloured(color: Int) {
        fill.color = color
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    protected companion object {
        const val BLACK = 0xFF000000.toInt()
        fun sizeOf(context: Context) = (24 * context.resources.displayMetrics.density).toInt()
        fun path(data: String): Path = PathParser.createPathFromPathData(data)
    }
}

/** Shuffle: the icon pack's glyph, struck through while it is off. The line draws itself, or takes itself back. */
class ShuffleGlyph(context: Context) : ModeGlyph(takesMs = 200, sizePx = sizeOf(context)) {

    private val glyph: Drawable = AppCompatResources.getDrawable(context, OneUiR.drawable.ic_oui_shuffle)!!.mutate()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LINE
        strokeCap = Paint.Cap.ROUND
    }
    private val gap = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = GAP
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    var on = false
        private set

    fun show(on: Boolean, animate: Boolean) {
        if (on == this.on) return
        this.on = on
        redraw(animate)
    }

    override fun coloured(color: Int) {
        super.coloured(color)
        glyph.setTint(color)
        line.color = color
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val struck = if (on) 1f - at else at
        glyph.bounds = b
        if (struck <= 0f) {
            glyph.draw(canvas)
            return
        }
        // On a layer: the line's edges are cut out of the glyph, not of the page.
        val layer = canvas.saveLayer(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), null)
        glyph.draw(canvas)
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        canvas.scale(b.width() / VIEWPORT, b.height() / VIEWPORT)
        val end = FROM + (TO - FROM) * struck
        canvas.drawLine(FROM, FROM, end, end, gap)
        canvas.drawLine(FROM, FROM, end, end, line)
        canvas.restoreToCount(layer)
    }

    private companion object {
        const val VIEWPORT = 24f
        const val LINE = 1.45f
        const val GAP = 3.4f
        const val FROM = 4.6f
        const val TO = 19.4f
    }
}

/**
 * Repeat: off is the songs in their order (an A over an arrow), all songs an A in a loop, this song a 1 in it. From off to all the arrow
 * gives way to the loop, which draws itself round the A as that takes its place in it; from all to one the loop goes half a turn while
 * the letter changes; and back to off it takes itself back. The shapes are the icon pack's.
 */
class RepeatGlyph(context: Context) : ModeGlyph(takesMs = 300, sizePx = sizeOf(context)) {

    enum class Mode { OFF, ALL, ONE }

    var mode = Mode.OFF
        private set
    private var before = Mode.OFF

    private val upper = path(UPPER)
    private val lower = path(LOWER)
    private val arrow = path(ARROW)
    private val one = path(ONE)
    private val letter = Path()

    fun show(mode: Mode, animate: Boolean) {
        if (mode == this.mode) return
        before = this.mode
        this.mode = mode
        redraw(animate)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        canvas.withSave {
            translate(b.left.toFloat(), b.top.toFloat())
            // The pack draws them a size smaller than shuffle: a closer look at their middle.
            scale(b.width() / SHOWN, b.height() / SHOWN)
            translate(-(BOX - SHOWN) / 2f, -(BOX - SHOWN) / 2f)
            val was = if (before == Mode.OFF) 0f else 1f
            val will = if (mode == Mode.OFF) 0f else 1f
            val loop = was + (will - was) * at
            drawLoop(this, loop)
            if (loop < 1f) drawArrow(this, 1f - loop)
            drawLetters(this, loop)
        }
    }

    /** The loop, [part] of it: its upper half from the start on, its lower half from the end back. */
    private fun drawLoop(canvas: Canvas, part: Float) {
        if (part <= 0f) return
        val turn = if (before != Mode.OFF && mode != Mode.OFF && at < 1f) HALF_TURN * at else 0f
        canvas.withRotation(turn, BOX / 2f, BOX / 2f) {
            withSave {
                clipRect(0f, 0f, BOX * part, BOX)
                drawPath(upper, fill)
            }
            withSave {
                clipRect(BOX * (1f - part), 0f, BOX, BOX)
                drawPath(lower, fill)
            }
        }
    }

    private fun drawArrow(canvas: Canvas, part: Float) = canvas.withSave {
        clipRect(0f, 0f, BOX * part, BOX)
        drawPath(arrow, fill)
    }

    /** The A, [inside] the loop or over the arrow, and the 1; one gives way to the other in the first half of the time. */
    private fun drawLetters(canvas: Canvas, inside: Float) {
        val wasOne = before == Mode.ONE
        val isOne = mode == Mode.ONE
        val change = if (wasOne == isOne || at >= 1f) 1f else at
        if (wasOne != isOne && change < 0.5f) drawLetter(canvas, wasOne, inside, 1f - 2f * change)
        else drawLetter(canvas, isOne, inside, if (wasOne != isOne) 2f * change - 1f else 1f)
    }

    private fun drawLetter(canvas: Canvas, number: Boolean, inside: Float, size: Float) {
        if (size <= 0f) return
        val shape = if (number) one else letter.also { shapeA(it, inside) }
        // Shrinks to its own middle.
        val y = A_OFF_MIDDLE + (BOX / 2f - A_OFF_MIDDLE) * inside
        canvas.withSave {
            scale(size, size, BOX / 2f, y)
            drawPath(shape, fill)
        }
    }

    /** The A between its place over the arrow (0) and the smaller one in the loop (1). */
    private fun shapeA(into: Path, inside: Float) {
        into.rewind()
        fun draw(off: FloatArray, all: FloatArray) {
            for (i in off.indices step 2) {
                val x = off[i] + (all[i] - off[i]) * inside
                val y = off[i + 1] + (all[i + 1] - off[i + 1]) * inside
                if (i == 0) into.moveTo(x, y) else into.lineTo(x, y)
            }
            into.close()
        }
        draw(A_OFF, A_ALL)
        draw(HOLE_OFF, HOLE_ALL)
    }

    private companion object {
        /** The pack's own box, and the part of it shown. */
        const val BOX = 32f
        const val SHOWN = 28f
        const val HALF_TURN = 180f
        const val A_OFF_MIDDLE = 12.3f

        const val UPPER =
            "M23.0149,5.3777L23.1194,5.4678L25.59,7.9373C26.0873,8.438 26.1229,9.2264 25.6947,9.7672L25.5877,9.8873L23.0996,12.3742C22.7359,12.7377 " +
                "22.1464,12.7376 21.7829,12.3739C21.4525,12.0433 21.4226,11.5261 21.6931,11.1617L21.7833,11.0573L22.9892,9.8513L11.3472,9.8519C9.3615,9.8519 " +
                "7.7386,11.4063 7.629,13.3646L7.6232,13.5759L7.6232,16.6785C7.6232,17.1926 7.2063,17.6095 6.6922,17.6095C6.2175,17.6095 5.8259,17.2543 " +
                "5.7684,16.7952L5.7612,16.6785L5.7612,13.5759C5.7612,10.5744 8.1289,8.1255 11.0983,7.9954L11.3472,7.9899L23.0082,7.9893L21.803,6.7848C21.4724,6.4543 " +
                "21.4423,5.9371 21.7126,5.5726L21.8027,5.4681C22.1332,5.1375 22.6504,5.1073 23.0149,5.3777Z"
        const val LOWER =
            "M25.3078,14.3905C25.7825,14.3905 26.1741,14.7457 26.2316,15.2048L26.2388,15.3215L26.2388,18.4241C26.2388,21.4256 23.8711,23.8745 20.9017,24.0046L20.6528,24.0101" +
                "L8.9912,24.0093L10.1971,25.2154C10.5276,25.5459 10.5577,26.0631 10.2873,26.4276L10.1971,26.532C9.8666,26.8626 9.3494,26.8926 8.9849,26.6222L8.8805,26.532L6.4133,24.0649" +
                "C5.9122,23.5638 5.8764,22.7724 6.306,22.2327L6.4133,22.1128L8.9003,19.6259C9.2638,19.2623 9.8533,19.2623 10.2169,19.6259C10.5474,19.9564 10.5775,20.4737 10.307,20.8381" +
                "L10.2169,20.9425L9.0112,22.1473L20.6528,22.1481C22.6385,22.1481 24.2614,20.5937 24.371,18.6354L24.3768,18.4241L24.3768,15.3215C24.3768,14.8074 24.7937,14.3905 25.3078,14.3905Z"
        const val ARROW =
            "M23.516,18.3689L23.6329,18.4657L26.6796,21.3895C27.2636,21.9518 27.3025,22.8615 26.7954,23.4712L26.6783,23.597L23.6329,26.5195C23.2248,26.9111 22.5765,26.8978 22.1849,26.4897" +
                "C21.8289,26.1187 21.8076,25.5492 22.1132,25.1545L22.2147,25.0417L23.8023,23.5165L5.8754,23.5166C5.3098,23.5166 4.8513,23.0581 4.8513,22.4925C4.8513,21.9704 5.242,21.5396 5.7469,21.4764" +
                "L5.8754,21.4684L23.8033,21.4675L22.2147,19.9435C21.8438,19.5875 21.799,19.0194 22.0882,18.6124L22.1849,18.4955C22.5409,18.1245 23.1091,18.0798 23.516,18.3689Z"
        const val ONE = "M17.3509,11.7876L17.3509,19.8061L15.763,19.8061L15.763,13.566L14.1714,14.0301L13.7036,12.5054L16.0167,11.7876L17.3509,11.7876Z"
        val A_OFF = floatArrayOf(
            16.3469f, 6.3496f, 20.8235f, 18.1805f, 18.678f, 18.1805f, 17.7115f, 15.4257f, 13.1287f, 15.4257f, 12.1699f, 18.1805f, 10.0321f, 18.1805f, 14.501f, 6.3496f,
        )
        val A_ALL = floatArrayOf(
            16.7657f, 11.8879f, 19.7174f, 19.685f, 18.0404f, 19.685f, 17.4259f, 17.9377f, 14.7288f, 17.9377f, 14.1202f, 19.685f, 12.4491f, 19.685f, 15.3937f, 11.8879f,
        )
        val HOLE_OFF = floatArrayOf(15.4201f, 8.8599f, 13.7048f, 13.7679f, 17.1342f, 13.7679f)
        val HOLE_ALL = floatArrayOf(16.0774f, 14.0726f, 15.1967f, 16.5938f, 16.958f, 16.5938f)
    }
}
