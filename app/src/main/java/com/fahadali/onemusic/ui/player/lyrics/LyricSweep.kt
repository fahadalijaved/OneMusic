package com.fahadali.onemusic.ui.player.lyrics

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.engine.lyrics.LyricLine

/**
 * A line's timing flattened into arrays, so the sweep can ask how far the singing has got on every frame without walking lists or
 * creating anything. [revealedChars] gives the same answer as [LyricLine.revealedChars].
 */
class LineTiming private constructor(
    /** The line's start; a line without word timings lights whole from here. */
    val startMs: Long,
    val textLength: Int,
    private val wStartMs: LongArray,
    private val wEndMs: LongArray,
    private val wCharStart: IntArray,
    private val wCharEnd: IntArray,
    private val wLength: IntArray,
    /** Syllables of word i are [sylFrom][i] until [sylFrom][i + 1]. */
    private val sylFrom: IntArray,
    private val sStartMs: LongArray,
    private val sEndMs: LongArray,
    private val sStartChar: IntArray,
    private val sEndChar: IntArray,
    /** The separately timed pieces' character ranges (a word's syllables, or the word), in order: the sweep crosses each at its own pace. */
    val pieceStart: IntArray,
    val pieceEnd: IntArray,
    /** A translation's timing borrowed from its original: the original's progress, scaled to this text's length. */
    private val source: LineTiming?,
) {
    val wordSynced: Boolean get() = source?.wordSynced ?: wStartMs.isNotEmpty()

    /** When the last word ends (or the line's start when nothing says): from here the line is sung whole. */
    val sungAtMs: Long get() = source?.sungAtMs ?: if (wEndMs.isEmpty()) startMs else wEndMs[wEndMs.size - 1]

    /** A translated line has no word boundaries of its own, even when its original does. */
    val hasOwnWords: Boolean get() = source == null && wStartMs.isNotEmpty()

    /** Index into the prepared word spans, or -1 during silence. A seek needs no previous frame. */
    fun wordAt(positionMs: Long): Int {
        if (!hasOwnWords || positionMs < wStartMs[0] || positionMs >= sungAtMs) return -1
        for (i in wStartMs.indices.reversed()) {
            if (positionMs >= wStartMs[i]) return if (positionMs < wEndMs[i]) i else -1
        }
        return -1
    }

    fun wordStart(index: Int): Int = wCharStart[index].coerceIn(0, textLength)
    fun wordEnd(index: Int): Int = wCharEnd[index].coerceIn(0, textLength)

    /** How far through the line the singing has got at [positionMs], as a fractional character index. */
    fun revealedChars(positionMs: Long): Float {
        if (source != null) {
            if (source.textLength == 0) return 0f
            return (source.revealedChars(positionMs) / source.textLength).coerceIn(0f, 1f) * textLength
        }
        val words = wStartMs.size
        if (words == 0) return if (positionMs >= startMs) textLength.toFloat() else 0f
        for (i in 0 until words) {
            val start = wCharStart[i]
            val end = wCharEnd[i]
            if (positionMs < wStartMs[i]) return start.toFloat()
            if (positionMs < wEndMs[i]) return start + charsSungAt(i, positionMs)
            // Past this word: the space before the next fills over the pause, so the highlight creeps rather than rests.
            if (i + 1 < words && positionMs < wStartMs[i + 1]) {
                val gapStart = wCharStart[i + 1]
                val pause = (wStartMs[i + 1] - wEndMs[i]).coerceAtLeast(1L)
                val through = (positionMs - wEndMs[i]).toFloat() / pause
                return end + through * (gapStart - end)
            }
        }
        return textLength.toFloat()
    }

    /** [revealedChars] a whole word at a time (Reduce motion): each word lights as it starts, with no sweep across it. */
    fun steppedChars(positionMs: Long): Float {
        if (source != null) {
            if (source.textLength == 0) return 0f
            return (source.steppedChars(positionMs) / source.textLength).coerceIn(0f, 1f) * textLength
        }
        val words = wStartMs.size
        if (words == 0) return revealedChars(positionMs)
        if (positionMs >= wEndMs[words - 1]) return textLength.toFloat()
        var lit = 0
        for (i in 0 until words) {
            if (positionMs < wStartMs[i]) break
            lit = wCharEnd[i]
        }
        return lit.toFloat()
    }

    private fun charsSungAt(word: Int, positionMs: Long): Float {
        val start = wStartMs[word]
        val end = wEndMs[word]
        val length = wLength[word]
        if (positionMs <= start) return 0f
        if (positionMs >= end) return length.toFloat()
        val from = sylFrom[word]
        val until = sylFrom[word + 1]
        if (from == until) return (positionMs - start).toFloat() / (end - start).coerceAtLeast(1L) * length
        for (s in from until until) {
            if (positionMs < sStartMs[s]) return sStartChar[s].toFloat()
            if (positionMs < sEndMs[s]) {
                val through = (positionMs - sStartMs[s]).toFloat() / (sEndMs[s] - sStartMs[s]).coerceAtLeast(1L)
                return sStartChar[s] + through * (sEndChar[s] - sStartChar[s])
            }
        }
        return length.toFloat()
    }

    companion object {
        fun of(line: LyricLine): LineTiming {
            val words = line.words
            val n = words.size
            val wStart = LongArray(n) { words[it].startMs }
            val wEnd = LongArray(n) { words[it].endMs }
            val spans = line.wordSpans
            val cStart = IntArray(n) { spans[it].first }
            val cEnd = IntArray(n) { spans[it].last + 1 }
            val wLen = IntArray(n) { words[it].text.length }
            val sylFrom = IntArray(n + 1)
            var count = 0
            for (i in 0 until n) {
                sylFrom[i] = count
                count += words[i].syllables.size
            }
            sylFrom[n] = count
            val sStart = LongArray(count)
            val sEnd = LongArray(count)
            val sCStart = IntArray(count)
            val sCEnd = IntArray(count)
            var k = 0
            for (w in words) for (s in w.syllables) {
                sStart[k] = s.startMs
                sEnd[k] = s.endMs
                sCStart[k] = s.startChar
                sCEnd[k] = s.endChar
                k++
            }
            val pieces = line.sweepSpans
            return LineTiming(
                startMs = line.timeMs,
                textLength = line.text.length,
                wStartMs = wStart, wEndMs = wEnd, wCharStart = cStart, wCharEnd = cEnd, wLength = wLen,
                sylFrom = sylFrom, sStartMs = sStart, sEndMs = sEnd, sStartChar = sCStart, sEndChar = sCEnd,
                pieceStart = IntArray(pieces.size) { pieces[it].first },
                pieceEnd = IntArray(pieces.size) { pieces[it].last + 1 },
                source = line.timingSource?.let { of(it) },
            )
        }
    }
}

/**
 * Where a laid-out line's characters sit, read from its StaticLayout once (off the main thread) so the sweep never asks the layout
 * anything while drawing: each visual row's character range, edges and direction, and every character offset's x.
 */
class SweepGeometry(
    val rowCount: Int,
    val rowStart: IntArray,
    /** The row's end without trailing spaces. */
    val rowEndVisible: IntArray,
    val rowEnd: IntArray,
    val rowLeft: FloatArray,
    val rowRight: FloatArray,
    val rowTop: FloatArray,
    val rowBottom: FloatArray,
    val rowRtl: BooleanArray,
    /** The x of each character offset (0..length), on its own row. */
    val charX: FloatArray,
    /** The row each character offset (0..length) is on. */
    val rowOf: IntArray,
    /** The letters overlap where they join ([overlap]): see-through, the line is drawn whole and faded as one. */
    val joined: Boolean = false,
) {
    companion object {
        /**
         * Whether [text] is in letters that join and lie a little over each other where they do: Arabic's (Urdu, Persian) and India's. Drawn
         * see-through one by one, every join is painted twice and shows as a bright spot.
         */
        fun overlap(text: CharSequence): Boolean = text.any { it in '\u0600'..'\u0DFF' || it in '\uFB50'..'\uFDFF' || it in '\uFE70'..'\uFEFF' }

        fun of(layout: Layout): SweepGeometry {
            val rows = layout.lineCount
            val length = layout.text.length
            return SweepGeometry(
                rowCount = rows,
                rowStart = IntArray(rows) { layout.getLineStart(it) },
                rowEndVisible = IntArray(rows) { layout.getLineVisibleEnd(it) },
                rowEnd = IntArray(rows) { layout.getLineEnd(it) },
                rowLeft = FloatArray(rows) { layout.getLineLeft(it) },
                rowRight = FloatArray(rows) { layout.getLineRight(it) },
                rowTop = FloatArray(rows) { layout.getLineTop(it).toFloat() },
                rowBottom = FloatArray(rows) { layout.getLineBottom(it).toFloat() },
                rowRtl = BooleanArray(rows) { layout.getParagraphDirection(it) == Layout.DIR_RIGHT_TO_LEFT },
                charX = FloatArray(length + 1) { layout.getPrimaryHorizontal(it) },
                rowOf = IntArray(length + 1) { layout.getLineForOffset(it) },
                joined = overlap(layout.text),
            )
        }
    }
}

/** Where a sweep cuts a line: rows before [row] are sung, [row] is cut at [x], rows after are unsung. */
class SweepCut {
    /** -1 never happens; [SweepGeometry.rowCount] means the whole line is sung. */
    var row: Int = 0

    /** The cut's x on [row] (the sung side is left of it on a left-to-right row, right of it on a right-to-left one). */
    var x: Float = 0f

    /** How wide the feather ahead of the cut is (0: a hard edge, or nothing to feather). */
    var feather: Float = 0f
}

/**
 * The sweep: which part of a line has been sung, and drawing it. Each visual row of a line is drawn once from its StaticLayout,
 * clipped to the row: rows above the cut in the sung colour, rows below in the unsung one, and the cut row with a shader that goes
 * from sung to unsung over [LyricsMotion.WIPE_FEATHER_DP] ahead of the cut, moved into place by its matrix. No offscreen layer and
 * no second copy of the text; the gradient and the matrix are made once and reused.
 */
object LyricSweep {

    /**
     * Fills [out] with where [chars] (a fractional character index, from [LineTiming.revealedChars]) cuts the line laid out as [g].
     * [spanStart]/[spanEnd] are the line's timed pieces: inside one the cut moves across its width at a steady pace.
     */
    fun cut(g: SweepGeometry, chars: Float, spanStart: IntArray, spanEnd: IntArray, featherPx: Float, out: SweepCut) {
        for (row in 0 until g.rowCount) {
            val left = g.rowLeft[row]
            val right = g.rowRight[row]
            val rtl = g.rowRtl[row]
            if (chars <= g.rowStart[row]) {
                // Nothing on this row (or below) is sung yet.
                out.row = row
                out.x = if (rtl) right else left
                out.feather = 0f
                return
            }
            if (chars < g.rowEnd[row]) {
                val x = horizontalAt(g, chars, row, spanStart, spanEnd).coerceIn(left, right)
                out.row = row
                out.x = x
                // Grown in over the row's first [featherPx], so a row's first letter does not pop in half lit.
                out.feather = minOf(featherPx, if (rtl) right - x else x - left)
                return
            }
        }
        out.row = g.rowCount
        out.x = 0f
        out.feather = 0f
    }

    /** The x of the cut at [chars] on [row]: at a steady pace inside a timed piece, letter by letter elsewhere. */
    fun horizontalAt(g: SweepGeometry, chars: Float, row: Int, spanStart: IntArray, spanEnd: IntArray): Float {
        val lineStart = g.rowStart[row]
        val lineEndVisible = g.rowEndVisible[row]
        val lineEnd = g.rowEnd[row]
        for (i in spanStart.indices) {
            val first = spanStart[i]
            val end = spanEnd[i]
            if (chars >= first && chars < end) {
                if (first >= lineStart && end <= lineEndVisible) {
                    val from = xOn(g, first, row)
                    val to = xOn(g, end, row)
                    return from + (to - from) * (chars - first) / (end - first)
                }
                break
            }
        }
        // A word broken over a wrap, or the space between two words: letter by letter.
        val index = chars.toInt().coerceIn(lineStart, lineEnd)
        val here = xOn(g, index, row)
        val rawNext = index + 1
        val length = g.rowOf.size - 1
        // On a row's last character the next offset belongs to the row below: aim at this row's far edge instead, or the edge would
        // jump back to the margin a letter before every wrap.
        val spills = g.rowOf[rawNext.coerceIn(0, length)] != row
        val next = if (spills) {
            if (rawNext > lineEndVisible) {
                if (g.rowRtl[row]) g.rowLeft[row] else g.rowRight[row]
            } else {
                xOn(g, rawNext.coerceAtMost(lineEndVisible), row)
            }
        } else {
            xOn(g, rawNext, row)
        }
        return here + (next - here) * (chars - index)
    }

    /** The x of character offset [offset] on [row]: the row's start edge before it, its far edge past its visible end. */
    fun xOn(g: SweepGeometry, offset: Int, row: Int): Float {
        val left = g.rowLeft[row]
        val right = g.rowRight[row]
        val rtl = g.rowRtl[row]
        return when {
            offset <= g.rowStart[row] -> if (rtl) right else left
            offset >= g.rowEndVisible[row] -> if (rtl) left else right
            else -> g.charX[offset].coerceIn(left, right)
        }
    }
}

/**
 * Draws lines for one colour, sung or not or cut by the sweep. One per list (the main thread draws one row at a time), so its
 * gradient, matrix and clip are shared and never re-made while the colour holds.
 */
class SweepPainter {
    private var color = 0
    private var sungColor = 0
    private var unsungColor = 0

    /** A unit gradient (x 0 to 1) from sung to unsung, clamped either side; [matrix] scales it to the feather and moves it to the cut. */
    private var gradient: LinearGradient? = null
    private val matrix = Matrix()

    /** How many gradients were made (tests: none while the colour holds). */
    var gradientsMade = 0
        private set

    /** [unsung]: how strong what is still to come is drawn; null as the colour asks for. */
    fun setColor(color: Int, unsung: Float? = null) {
        if (color == this.color && gradient != null) return
        this.color = color
        sungColor = color
        val rest = unsung ?: if (ColorUtils.calculateLuminance(color or (0xFF shl 24)) < 0.5) LyricsMotion.UNSUNG_ALPHA_DARK_INK else LyricsMotion.UNSUNG_ALPHA
        unsungColor = ColorUtils.setAlphaComponent(color, (android.graphics.Color.alpha(color) * rest).toInt())
        gradient = LinearGradient(0f, 0f, 1f, 0f, sungColor, unsungColor, Shader.TileMode.CLAMP)
        gradientsMade++
    }

    /** Fades letters that were drawn solid, by the gradient's own transparency. */
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    /** Draws [layout] (at the canvas origin) all in the sung colour, or all unsung, at [alpha]. [joined]: see [SweepGeometry.joined]. */
    fun drawWhole(canvas: Canvas, layout: StaticLayout, sung: Boolean, alpha: Float, joined: Boolean = false) {
        val paint = layout.paint
        paint.shader = null
        paint.color = if (sung) sungColor else unsungColor
        val opacity = (paint.alpha * alpha).toInt()
        if (!joined || opacity >= 255) {
            paint.alpha = opacity
            layout.draw(canvas)
            return
        }
        paint.alpha = 255
        // Room for what hangs over the layout's box.
        val over = paint.textSize
        canvas.saveLayerAlpha(-over, -over, layout.width + over, layout.height + over, opacity)
        layout.draw(canvas)
        canvas.restore()
    }

    /** Draws [layout] cut by the sweep at [cut] (see [LyricSweep.cut]), at [alpha]. */
    fun drawCut(canvas: Canvas, layout: StaticLayout, g: SweepGeometry, cut: SweepCut, alpha: Float) {
        val row = cut.row
        if (row >= g.rowCount) return drawWhole(canvas, layout, sung = true, alpha = alpha, g.joined)
        if (row <= 0 && cut.x == (if (g.rowRtl[0]) g.rowRight[0] else g.rowLeft[0]) && cut.feather == 0f) {
            return drawWhole(canvas, layout, sung = false, alpha = alpha, g.joined)
        }
        val paint = layout.paint
        // Clips reach well past the layout's box sideways and past the first and last rows, so a glyph's overhang is never cut.
        val reach = layout.width.toFloat()
        val left = -reach
        val right = reach * 2
        val top = if (row == 0) -reach else g.rowTop[row]
        val bottom = if (row == g.rowCount - 1) g.rowBottom[row] + reach else g.rowBottom[row]
        // Rows above the cut: sung.
        if (row > 0) {
            canvas.save()
            canvas.clipRect(left, -reach, right, top)
            drawWhole(canvas, layout, sung = true, alpha = alpha, g.joined)
            canvas.restore()
        }
        // Rows below the cut: unsung.
        if (row < g.rowCount - 1) {
            canvas.save()
            canvas.clipRect(left, bottom, right, g.rowBottom[g.rowCount - 1] + reach)
            drawWhole(canvas, layout, sung = false, alpha = alpha, g.joined)
            canvas.restore()
        }
        val rtl = g.rowRtl[row]
        val x = cut.x
        if (cut.feather < LyricsMotion.SWEEP_STEP_PX) {
            // A hard edge: the sung side and the unsung side, each clipped to its half of the row.
            canvas.save()
            if (rtl) canvas.clipRect(x, top, right, bottom) else canvas.clipRect(left, top, x, bottom)
            drawWhole(canvas, layout, sung = true, alpha = alpha, g.joined)
            canvas.restore()
            canvas.save()
            if (rtl) canvas.clipRect(left, top, x, bottom) else canvas.clipRect(x, top, right, bottom)
            drawWhole(canvas, layout, sung = false, alpha = alpha, g.joined)
            canvas.restore()
            return
        }
        // The cut row: the gradient, sung up to the cut and fading to unsung over the feather ahead of it.
        val shader = gradient ?: return
        matrix.setScale(if (rtl) -cut.feather else cut.feather, 1f)
        matrix.postTranslate(x, 0f)
        shader.setLocalMatrix(matrix)
        canvas.save()
        canvas.clipRect(left, top, right, bottom)
        if (g.joined) {
            val over = paint.textSize
            canvas.saveLayer(-over, top.coerceAtLeast(-over), layout.width + over, bottom.coerceAtMost(layout.height + over), null)
            paint.shader = null
            paint.color = sungColor
            paint.alpha = 255
            layout.draw(canvas)
            fade.shader = shader
            fade.alpha = (255 * alpha).toInt()
            canvas.drawPaint(fade)
            canvas.restore()
            canvas.restore()
            return
        }
        paint.shader = shader
        paint.color = sungColor
        paint.alpha = (255 * alpha).toInt()
        layout.draw(canvas)
        paint.shader = null
        canvas.restore()
    }
}
