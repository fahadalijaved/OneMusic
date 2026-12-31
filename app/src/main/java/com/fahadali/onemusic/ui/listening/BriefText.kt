package com.fahadali.onemusic.ui.listening

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.icu.text.BreakIterator
import android.text.Layout
import android.text.TextPaint
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.appcompat.widget.AppCompatTextView
import com.fahadali.onemusic.R
import kotlin.math.roundToInt

/**
 * The words at the head of Your listening. They come letter by letter, each out of a blur and a little small ([comeIn]); through the
 * headline a band of five colours goes at the same time, and dissolves into the text's own colour. Words that are written from right to
 * left, whose letters hang together, come line by line.
 */
class BriefText @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatTextView(context, attrs) {

    /** [each]: how long one letter takes; [apart]: how long after the one before it starts; [overlap]: when a line's next one starts. */
    enum class Way(val each: Long, val apart: Long, val overlap: Float, val blurDp: Float, val colourful: Boolean) {
        HEADLINE(450, 35, 0.8f, 7f, colourful = true),
        SENTENCE(200, 10, 0.5f, 4f, colourful = false);

        /** How long [words] take to come in, on one line. */
        fun lengthOf(words: CharSequence): Long = if (words.isEmpty()) 0L else (words.length - 1) * apart + each
    }

    private class Letter(val start: Int, val end: Int, val x: Float, val middle: Float, val line: Int, val at: Long, val whole: Boolean)

    private var way = Way.HEADLINE
    private var going: ValueAnimator? = null
    private var ms = 0L
    private var letters: List<Letter>? = null
    private var lettersOf: Layout? = null
    private val brush = TextPaint()
    private val blurs = HashMap<Int, BlurMaskFilter>()
    private val flow = Matrix()

    /** The words come in, [after] so many milliseconds; at once where the phone's animations are off. */
    fun comeIn(way: Way, after: Long = 0L) {
        going?.cancel()
        this.way = way
        letters = null
        if (!ValueAnimator.areAnimatorsEnabled()) return
        ms = 0
        // Its length is known once the words are laid out: the longest there can be, ended by the last letter.
        going = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = LONGEST_MS
            startDelay = after
            interpolator = LinearInterpolator()
            addUpdateListener {
                ms = it.currentPlayTime
                if (ms >= wholeLength()) stop() else invalidate()
            }
            start()
        }
        invalidate()
    }

    private fun stop() {
        going?.cancel()
        going = null
        letters = null
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stop()
    }

    private fun wholeLength(): Long {
        val last = letters()?.maxOfOrNull { it.at } ?: return LONGEST_MS
        return maxOf(last + way.each, if (way.colourful) FLOW_MS + DISSOLVE_MS else 0L)
    }

    /** Every letter with its place and its turn, from the words as they are laid out now. */
    private fun letters(): List<Letter>? {
        val layout = layout ?: return null
        if (letters != null && lettersOf === layout) return letters
        val words = layout.text
        val found = ArrayList<Letter>()
        val breaks = BreakIterator.getCharacterInstance()
        var lineAt = 0L
        for (line in 0 until layout.lineCount) {
            val from = layout.getLineStart(line)
            val to = layout.getLineVisibleEnd(line)
            if (to <= from) continue
            if (layout.getParagraphDirection(line) != Layout.DIR_LEFT_TO_RIGHT || (from until to).any(layout::isRtlCharAt)) {
                found += Letter(from, to, layout.getLineLeft(line), (layout.getLineLeft(line) + layout.getLineRight(line)) / 2, line, lineAt, whole = true)
                lineAt += (way.each * way.overlap).toLong()
                continue
            }
            breaks.setText(words.subSequence(from, to).toString())
            var start = breaks.first()
            var end = breaks.next()
            var turn = 0
            while (end != BreakIterator.DONE) {
                val x = layout.getPrimaryHorizontal(from + start)
                val next = if (from + end < to) layout.getPrimaryHorizontal(from + end) else layout.getLineRight(line)
                found += Letter(from + start, from + end, x, (x + next) / 2, line, lineAt + turn * way.apart, whole = false)
                turn++
                start = end
                end = breaks.next()
            }
            lineAt += (((turn - 1) * way.apart + way.each) * way.overlap).toLong()
        }
        lettersOf = layout
        letters = found
        return found
    }

    override fun onDraw(canvas: Canvas) {
        val letters = if (going == null) null else letters()
        val layout = layout
        if (letters == null || layout == null) return super.onDraw(canvas)
        brush.set(paint)
        brush.color = currentTextColor
        val colours = if (way.colourful) band() else null
        canvas.save()
        canvas.translate(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat())
        for (letter in letters) {
            val t = CURVE.getInterpolation(((ms - letter.at).toFloat() / way.each).coerceIn(0f, 1f))
            if (t <= 0f) continue
            brush.shader = colours
            brush.alpha = (t * Color.alpha(currentTextColor)).roundToInt()
            brush.maskFilter = blur(1f - t)
            val base = layout.getLineBaseline(letter.line).toFloat()
            val size = SMALL + (1f - SMALL) * t
            canvas.save()
            canvas.scale(size, size, letter.middle, (layout.getLineTop(letter.line) + layout.getLineBottom(letter.line)) / 2f)
            if (letter.whole) {
                canvas.drawText(layout.text, letter.start, letter.end, letter.x, base, brush)
            } else {
                canvas.drawTextRun(layout.text, letter.start, letter.end, layout.getLineStart(letter.line), layout.getLineEnd(letter.line), letter.x, base, false, brush)
            }
            canvas.restore()
        }
        canvas.restore()
    }

    /** In steps of half a pixel: a filter is made once for each. */
    private fun blur(share: Float): BlurMaskFilter? {
        val steps = (share * way.blurDp * resources.displayMetrics.density * 2).roundToInt()
        return if (steps < 1) null else blurs.getOrPut(steps) { BlurMaskFilter(steps / 2f, BlurMaskFilter.Blur.NORMAL) }
    }

    /** The band of colours, slanted, where it is now; once it has gone by, on its way to the text's colour. */
    private fun band(): Shader? {
        val gone = ((ms - FLOW_MS).toFloat() / DISSOLVE_MS).coerceIn(0f, 1f)
        if (gone >= 1f) return null
        val side = maxOf(width, height).toFloat().coerceAtLeast(1f)
        val to = currentTextColor
        val colours = BAND.map { context.getColor(it) }.map { mix(it, to, gone) }
        // Before the band lies the text's colour, behind it its last one.
        val shader = LinearGradient(0f, 0f, side * SLANT, side * SLANT, (listOf(to) + colours).toIntArray(), null, Shader.TileMode.CLAMP)
        val at = (ms.toFloat() / FLOW_MS).coerceIn(0f, 1f)
        flow.setTranslate((at - 1f) * side * SLANT, (at - 1f) * side * SLANT)
        shader.setLocalMatrix(flow)
        return shader
    }

    private fun mix(from: Int, to: Int, share: Float): Int = Color.rgb(
        (Color.red(from) + (Color.red(to) - Color.red(from)) * share).roundToInt(),
        (Color.green(from) + (Color.green(to) - Color.green(from)) * share).roundToInt(),
        (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * share).roundToInt(),
    )

    private companion object {
        val BAND = intArrayOf(R.color.brief_band_1, R.color.brief_band_2, R.color.brief_band_3, R.color.brief_band_4, R.color.brief_band_5)
        val CURVE = PathInterpolator(0.33f, 1f, 0.68f, 1f)
        const val SMALL = 0.85f
        const val FLOW_MS = 1_020L
        const val DISSOLVE_MS = 1_050L
        const val LONGEST_MS = 6_000L

        /** Half of the square root of two: a band as long as the text's longer side, at 45 degrees. */
        const val SLANT = 0.7071f
    }
}
