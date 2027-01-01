package com.fahadali.onemusic.share

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.settings.LyricsCardStyles
import com.fahadali.onemusic.ui.player.lyrics.SweepGeometry
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The picked lines as one picture: the verse, the cover and OneMusic's name, and nothing else (no player furniture, no status bar),
 * so the same verse always shares as the same picture. Drawn with `android.graphics.Canvas` on a software bitmap, which draws alike
 * on every Android version.
 *
 * - **Cover** (default): 1080 wide and only as tall as the verse needs, never past 9:16; the verse on the blurred, dimmed cover.
 * - **Story**: 1080 x 1920; the verse in a frosted panel in the middle with the song in a band under it, clear of a story app's
 *   furniture.
 * - **Clear**: the Cover layout on a transparent picture, to lay over something else.
 *
 * The type is fitted, not fixed: the layout is tried down a ladder of sizes until the rows fit; the bottom rung is a floor (the pick's
 * character budget keeps a verse from ever needing less).
 */
object LyricsShareCard {

    /** Lays out [request] in [style] ([LyricsCardStyles]); [cover] is the song's picture (null: the note mark on a wash). Off main. */
    fun painter(request: LyricsShareRequest, style: String, showLogo: Boolean, cover: Bitmap?): LyricsCardPainter {
        val layout = when (style) {
            LyricsCardStyles.STORY -> layoutStory(request, cover, showLogo, transparent = false)
            LyricsCardStyles.CLEAR -> layoutCard(request, cover, showLogo, transparent = true)
            else -> layoutCard(request, cover, showLogo, transparent = false)
        }
        return LyricsCardPainter(layout, request.lines)
    }

    /** The bare card (no backdrop) for a video, laid over the backdrop the video draws itself. */
    fun overlay(request: LyricsShareRequest, style: String, showLogo: Boolean, cover: Bitmap?): LyricsCardPainter {
        val layout = if (style == LyricsCardStyles.STORY) {
            layoutStory(request, cover, showLogo, transparent = true)
        } else {
            layoutCard(request, cover, showLogo, transparent = true)
        }
        return LyricsCardPainter(layout, request.lines)
    }

    // ---------------------------------------------------------------- layouts

    private fun layoutCard(card: LyricsShareRequest, cover: Bitmap?, showLogo: Boolean, transparent: Boolean): CardLayout {
        // The verse gets its own height and the card is built from it: a chorus is a strip barely taller than its words.
        val headTop = if (showLogo) HEADER_BOTTOM + GAP_ABOVE_BODY else FOOTER_PAD
        val frameRoom = MAX_CARD_H - FOOTER_THUMB - FOOTER_PAD - GAP_BELOW_BODY - headTop
        val plan = fittestPlan(card.lines, frameRoom, CARD_CONTENT_W, FIT_LADDER)
        val bodyBottom = headTop + plan.content
        val cardH = (bodyBottom + GAP_BELOW_BODY + FOOTER_THUMB + FOOTER_PAD).roundToInt()

        val bitmap = Bitmap.createBitmap(CARD_W, cardH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (!transparent) CardPaint.drawBackdrop(canvas, cover, CARD_W, cardH)

        if (showLogo) {
            val brand = CardPaint.text(46f, 0xE6FFFFFF.toInt(), 700).apply { textAlign = Paint.Align.RIGHT }
            canvas.drawText(BRAND, CARD_W - CARD_MARGIN, HEADER_BASELINE, brand)
            val markH = 44f
            val markW = markH * MARK_ASPECT
            CardPaint.drawMark(canvas, CARD_W - CARD_MARGIN - brand.measureText(BRAND) - LOGO_GAP - markW, HEADER_BASELINE, markH, 0xE6FFFFFF.toInt())
        }

        val thumbY = cardH - FOOTER_PAD - FOOTER_THUMB
        CardPaint.drawArtwork(canvas, cover, CARD_MARGIN, thumbY, FOOTER_THUMB, THUMB_RADIUS)
        val textX = CARD_MARGIN + FOOTER_THUMB + 34f
        val room = CARD_W - CARD_MARGIN - textX
        val title = CardPaint.text(50f, Color.WHITE, 700)
        canvas.drawText(CardPaint.ellipsised(card.song.title, title, room), textX, thumbY + 74f, title)
        val artist = CardPaint.text(42f, 0x99FFFFFF.toInt(), 400)
        canvas.drawText(CardPaint.ellipsised(card.song.artist, artist, room), textX, thumbY + 132f, artist)

        return CardLayout(bitmap.width, bitmap.height, bitmap, place(plan, CARD_MARGIN, headTop))
    }

    private fun layoutStory(card: LyricsShareRequest, cover: Bitmap?, showLogo: Boolean, transparent: Boolean): CardLayout {
        val height = MAX_CARD_H.roundToInt()
        val bitmap = Bitmap.createBitmap(CARD_W, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (!transparent) CardPaint.drawBackdrop(canvas, cover, CARD_W, height)

        val left = (CARD_W - STORY_PANEL_W) / 2f
        val contentW = STORY_PANEL_W - STORY_PAD * 2
        val bandH = STORY_BAND_PAD * 2 + STORY_THUMB
        val lyricRoom = STORY_PANEL_MAX_H - STORY_PAD * 2 - bandH
        val plan = fittestPlan(card.lines, lyricRoom, contentW, STORY_LADDER)
        val panelH = STORY_PAD + plan.content + STORY_PAD + bandH
        val top = (height - panelH) / 2f
        val panel = RectF(left, top, left + STORY_PANEL_W, top + panelH)

        // Frosted glass on a software canvas: the backdrop is already a blur, so a light veil and a hairline rim read as one material.
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.color = 0x12000000
        canvas.drawRoundRect(panel, STORY_RADIUS, STORY_RADIUS, fill)
        fill.color = 0x1FFFFFFF
        canvas.drawRoundRect(panel, STORY_RADIUS, STORY_RADIUS, fill)
        val bandTop = panel.bottom - bandH
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(panel, STORY_RADIUS, STORY_RADIUS, Path.Direction.CW) })
        fill.color = 0x1AFFFFFF
        canvas.drawRect(panel.left, bandTop, panel.right, panel.bottom, fill)
        canvas.restore()
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x1FFFFFFF
        }
        canvas.drawRoundRect(panel, STORY_RADIUS, STORY_RADIUS, rim)

        val x = left + STORY_PAD
        val thumbY = bandTop + STORY_BAND_PAD
        CardPaint.drawArtwork(canvas, cover, x, thumbY, STORY_THUMB, THUMB_RADIUS)
        val textX = x + STORY_THUMB + 28f
        val room = left + STORY_PANEL_W - STORY_PAD - textX
        val title = CardPaint.text(36f, Color.WHITE, 700)
        val artist = CardPaint.text(36f, 0xE6FFFFFF.toInt(), 400)
        val rows = if (showLogo) 3 else 2
        val lineH = 44f
        var baseline = thumbY + (STORY_THUMB - lineH * rows) / 2f + lineH - 10f
        canvas.drawText(CardPaint.ellipsised(card.song.title, title, room), textX, baseline, title)
        baseline += lineH
        canvas.drawText(CardPaint.ellipsised(card.song.artist, artist, room), textX, baseline, artist)
        if (showLogo) {
            baseline += lineH
            val brand = CardPaint.text(30f, 0x99FFFFFF.toInt(), 700)
            val markW = CardPaint.drawMark(canvas, textX, baseline, 24f, 0x99FFFFFF.toInt())
            canvas.drawText(BRAND, textX + markW + 8f, baseline, brand)
        }
        return CardLayout(bitmap.width, bitmap.height, bitmap, place(plan, x, top + STORY_PAD))
    }

    // ---------------------------------------------------------------- fitting

    /** The largest size on [ladder] whose rows fit [room], or the bottom rung (a floor: the frame grows, the type does not shrink). */
    private fun fittestPlan(lines: List<LyricsShareLine>, room: Float, width: Float, ladder: FloatArray): Plan {
        for (size in ladder) {
            val plan = planAt(lines, size, width)
            if (plan.content <= room) return plan
        }
        return planAt(lines, ladder.last(), width)
    }

    /** The rows at one [size], set as the lyrics are: heavy, tight, the translation smaller under each line. */
    private fun planAt(lines: List<LyricsShareLine>, size: Float, width: Float): Plan {
        val primary = CardPaint.text(size, Color.WHITE, 800).apply { letterSpacing = TRACKING }
        val subSize = (size * SUB_RATIO).coerceAtLeast(SUB_FLOOR)
        val secondary = CardPaint.text(subSize, SUB_COLOR, 700).apply { letterSpacing = SUB_TRACKING }
        val rows = mutableListOf<Row>()
        lines.forEachIndexed { index, line ->
            if (line.isGap) {
                // The skipped lines, as an ellipsis: smaller, dim, tight under the line before.
                val marker = CardPaint.text(size * 0.65f, 0x66FFFFFF, 700)
                rows += Row(GAP_MARK, marker, marker.descent() - marker.ascent(), 0f, isGap = true, line = index)
                return@forEachIndexed
            }
            var firstOfLine = true
            fun add(text: String, paint: TextPaint, height: Float, start: Int, isSub: Boolean, rtl: Boolean) {
                // One verse line is one paragraph: its first row takes the space above, its wraps sit tight under it, its translation
                // a little further down.
                val gap = when {
                    rows.isNotEmpty() && firstOfLine && index > 0 -> size * 0.55f
                    isSub && !rows.last().isSub -> size * SUB_GAP
                    else -> 0f
                }
                rows += Row(text, paint, height, gap, line = index, start = start, isSub = isSub, rtl = rtl)
                firstOfLine = false
            }
            fun rowsOf(source: String, paint: TextPaint, height: Float, isSub: Boolean) {
                val rtl = isRtl(source)
                var cursor = 0
                for (piece in wrap(source, paint, width)) {
                    val at = source.indexOf(piece, cursor).takeIf { it >= 0 } ?: cursor
                    cursor = at + piece.length
                    add(piece, paint, height, at, isSub, rtl)
                }
            }
            rowsOf(line.text, primary, size * LEAD, isSub = false)
            val sub = line.subText
            if (!sub.isNullOrBlank() && sub != line.text) rowsOf(sub, secondary, subSize * SUB_LEAD, isSub = true)
        }
        return Plan(rows, -primary.ascent())
    }

    private fun place(plan: Plan, x: Float, top: Float): List<PlacedRow> {
        var y = top
        return plan.rows.map { row ->
            val baseline = y + row.gapBefore - row.paint.ascent() + if (row.isGap) row.paint.textSize * GAP_MARKER_OFFSET else 0f
            y += row.gapBefore + row.height
            PlacedRow(row, x, baseline)
        }
    }

    /**
     * Greedy wrap at [width], breaking where the line has to: `breakText` finds what fits, then the break is walked back to a space,
     * so scripts without spaces (Japanese, Chinese) still wrap.
     */
    fun wrap(text: String, paint: Paint, width: Float): List<String> {
        val source = text.trim()
        if (source.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        var rest = source
        while (rest.isNotEmpty()) {
            val fit = paint.breakText(rest, true, width, null)
            if (fit <= 0) {
                out += rest
                break
            }
            val space = rest.lastIndexOf(' ', fit - 1)
            val take = if (space > 0 && fit < rest.length) space else fit
            if (take <= 0) {
                out += rest
                break
            }
            out += rest.substring(0, take).trimEnd()
            rest = rest.substring(take).trimStart()
        }
        return out.filter { it.isNotEmpty() }.ifEmpty { listOf("") }
    }

    private fun isRtl(text: String): Boolean = !java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()

    // ---------------------------------------------------------------- geometry

    const val CARD_W = 1080
    /** 9:16: a ceiling on the card's height, not its height. */
    const val MAX_CARD_H = 1920f

    private const val CARD_MARGIN = 72f
    private const val CARD_CONTENT_W = CARD_W - CARD_MARGIN * 2
    private const val LOGO_GAP = 16f
    private const val BRAND = "OneMusic"
    private const val MARK_ASPECT = 11f / 16.5f
    private const val HEADER_BASELINE = 132f
    private const val HEADER_BOTTOM = 170f
    private const val GAP_ABOVE_BODY = 20f
    private const val GAP_BELOW_BODY = 20f
    private const val FOOTER_THUMB = 160f
    private const val FOOTER_PAD = 96f
    private const val THUMB_RADIUS = 20f
    private const val SUB_FLOOR = 24f
    private const val GAP_MARK = "…"
    private const val GAP_MARKER_OFFSET = 0.18f

    /** Sizes tried, largest first; the last is the floor. */
    private val FIT_LADDER = floatArrayOf(96f, 88f, 80f, 72f, 64f, 56f, 50f, 44f, 38f, 32f)

    private const val STORY_PANEL_W = 760f
    private const val STORY_PANEL_MAX_H = 1280f
    private const val STORY_PAD = 52f
    private const val STORY_RADIUS = 44f
    private const val STORY_THUMB = 128f
    private const val STORY_BAND_PAD = 40f
    private val STORY_LADDER = floatArrayOf(60f, 56f, 52f, 48f, 44f, 40f, 36f, 32f)

    /** The lyrics' own type, as ratios of the 34 sp line: tracking -0.7 sp, advance 41 sp; the line under it 20 / 25 sp. */
    private const val TRACKING = -0.7f / 34f
    private const val SUB_TRACKING = -0.7f / 20f
    private const val LEAD = 41f / 34f
    private const val SUB_LEAD = 25f / 20f
    private const val SUB_RATIO = 20f / 34f
    private const val SUB_GAP = 0.1f
    private const val SUB_COLOR = 0xD9FFFFFF.toInt()
}

/** One row of the verse, and where it starts in its line's text (or its translation's, for [isSub]). */
class Row internal constructor(
    val text: String,
    val paint: TextPaint,
    val height: Float,
    val gapBefore: Float,
    val isGap: Boolean = false,
    val line: Int = -1,
    val start: Int = 0,
    val isSub: Boolean = false,
    /** Right-to-left text lights whole rather than sweeping. */
    val rtl: Boolean = false,
)

class PlacedRow internal constructor(val row: Row, val x: Float, val baseline: Float)

/** A card laid out: its size, the picture of everything that never moves, and the verse's rows. */
class CardLayout internal constructor(val width: Int, val height: Int, val base: Bitmap, val rows: List<PlacedRow>)

private class Plan(val rows: List<Row>, val ascent: Float) {
    /** From the top of the first line to the bottom of the last. */
    val content: Float get() = ascent + rows.fold(0f) { total, row -> total + row.gapBefore + row.height }
}

/**
 * Draws a card at a moment of the song, the way the lyrics draw the same lines: the line being sung lit by the sweep (the lyrics' own
 * [LyricLine.revealedChars] and feather, as ratios of the type size), the lines around it falling away, what is not yet sung at the
 * lyrics' unsung brightness. With no position (the still card) every line is drawn lit.
 *
 * Reuses its paints and one gradient: one instance per drawing thread. Allocates nothing per frame (the share video calls it 30 times
 * a second).
 */
class LyricsCardPainter internal constructor(private val layout: CardLayout, private val lines: List<LyricsShareLine>) {
    val width: Int get() = layout.width
    val height: Int get() = layout.height

    private val basePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scratch = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val fade = LinearGradient(0f, 0f, 1f, 0f, Color.WHITE, Color.TRANSPARENT, Shader.TileMode.CLAMP)
    private val matrix = Matrix()

    /** Each line's place among the sung lines (gaps don't count), for the falloff. */
    private val rank = IntArray(lines.size).also { ranks ->
        var next = 0
        lines.forEachIndexed { index, line -> ranks[index] = if (line.isGap) -1 else next++ }
    }

    /** The card at [positionMs] (song ms; null for the still card), into [into] when given. */
    fun render(positionMs: Long?, into: Bitmap? = null): Bitmap {
        val bitmap = into ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.TRANSPARENT)
        drawOn(Canvas(bitmap), positionMs)
        return bitmap
    }

    /** Draws the card onto [canvas] at its own pixel size, at [positionMs]. */
    fun drawOn(canvas: Canvas, positionMs: Long?) {
        canvas.drawBitmap(layout.base, 0f, 0f, basePaint)
        val active = if (positionMs == null) -1 else activeLine(positionMs)
        for (i in layout.rows.indices) drawRow(canvas, layout.rows[i], positionMs, active)
    }

    /** The line being sung: the last to have started, or the first. */
    private fun activeLine(positionMs: Long): Int {
        var first = -1
        var last = -1
        for (index in lines.indices) {
            val line = lines[index]
            if (line.isGap) continue
            val start = line.startMs ?: line.timing?.timeMs ?: continue
            if (first < 0) first = index
            if (positionMs >= start) last = index
        }
        return if (last >= 0) last else first
    }

    /** [placed]'s words as [scratch] has them; see-through letters that overlap where they join are faded as one ([SweepGeometry.overlap]). */
    private fun drawFaded(canvas: Canvas, placed: PlacedRow) {
        val row = placed.row
        val opacity = scratch.alpha
        if (opacity >= 255 || !SweepGeometry.overlap(row.text)) {
            canvas.drawText(row.text, placed.x, placed.baseline, scratch)
            return
        }
        val size = scratch.textSize
        scratch.alpha = 255
        canvas.saveLayerAlpha(0f, placed.baseline - 2 * size, LyricsShareCard.CARD_W.toFloat(), placed.baseline + 2 * size, opacity)
        canvas.drawText(row.text, placed.x, placed.baseline, scratch)
        canvas.restore()
        scratch.alpha = opacity
    }

    private fun drawRow(canvas: Canvas, placed: PlacedRow, positionMs: Long?, active: Int) {
        val row = placed.row
        val line = lines.getOrNull(row.line)
        if (positionMs == null || row.isGap || line == null || active < 0) {
            canvas.drawText(row.text, placed.x, placed.baseline, row.paint)
            return
        }
        val timing = line.timing
        val distance = abs(rank[row.line] - rank[active]).coerceAtMost(LINE_FALLOFF.size - 1)
        val alpha = row.paint.alpha * LINE_FALLOFF[distance]
        val start = line.startMs ?: timing?.timeMs ?: 0L
        scratch.set(row.paint)
        if (timing == null || !timing.isWordSynced || row.rtl) {
            // No word times (or a script the sweep cannot follow): the line lights whole when it starts.
            scratch.alpha = (alpha * if (positionMs >= start) 1f else UNSUNG_ALPHA).roundToInt()
            drawFaded(canvas, placed)
            return
        }
        val revealedInLine = if (row.isSub) {
            (timing.revealedChars(positionMs) / timing.text.length.coerceAtLeast(1)).coerceIn(0f, 1f) * (line.subText?.length ?: 0)
        } else {
            timing.revealedChars(positionMs)
        }
        val revealed = (revealedInLine - row.start).coerceIn(0f, row.text.length.toFloat())
        val sung = positionMs >= timing.endMs
        // The unsung copy, then the lit one over it up to the sweep, its edge feathered into what is still to come.
        scratch.alpha = (alpha * if (sung) 1f else UNSUNG_ALPHA).roundToInt()
        drawFaded(canvas, placed)
        if (revealed <= 0f || sung) return
        scratch.alpha = alpha.roundToInt()
        if (revealed >= row.text.length) {
            canvas.drawText(row.text, placed.x, placed.baseline, scratch)
            return
        }
        val size = row.paint.textSize
        val edge = placed.x + sweepX(row, revealed, if (row.isSub) null else timing)
        val feather = minOf(size * FEATHER_RATIO, edge - placed.x)
        val top = placed.baseline + row.paint.ascent() - size * 0.1f
        val bottom = placed.baseline + row.paint.descent() + size * 0.1f
        canvas.save()
        canvas.clipRect(0f, top, edge, bottom)
        canvas.drawText(row.text, placed.x, placed.baseline, scratch)
        canvas.restore()
        if (feather > 0.5f) {
            matrix.setScale(feather, 1f)
            matrix.postTranslate(edge, 0f)
            fade.setLocalMatrix(matrix)
            scratch.shader = fade
            canvas.save()
            canvas.clipRect(edge, top, edge + feather, bottom)
            canvas.drawText(row.text, placed.x, placed.baseline, scratch)
            canvas.restore()
            scratch.shader = null
        }
    }

    /** Where [chars] characters into [row] falls from its left edge: at a steady pace inside a timed piece, letter by letter elsewhere. */
    private fun sweepX(row: Row, chars: Float, timing: LyricLine?): Float {
        val text = row.text
        val paint = row.paint
        val at = row.start + chars
        if (timing != null) {
            val spans = timing.sweepSpans
            for (i in spans.indices) {
                val piece = spans[i]
                if (at >= piece.first && at < piece.last + 1) {
                    if (piece.first >= row.start && piece.last + 1 <= row.start + text.length) {
                        val from = paint.measureText(text, 0, piece.first - row.start)
                        val to = paint.measureText(text, 0, piece.last + 1 - row.start)
                        return from + (to - from) * (at - piece.first) / (piece.last + 1 - piece.first)
                    }
                    break
                }
            }
        }
        val k = chars.toInt().coerceIn(0, text.length)
        val here = paint.measureText(text, 0, k)
        val next = paint.measureText(text, 0, (k + 1).coerceAtMost(text.length))
        return here + (next - here) * (chars - k)
    }

    private companion object {
        const val UNSUNG_ALPHA = 0.45f
        val LINE_FALLOFF = floatArrayOf(1f, 0.8f, 0.7f, 0.58f, 0.46f)
        /** The lyrics' 30 dp feather against their 34 sp line. */
        const val FEATHER_RATIO = 30f / 34f
    }
}
