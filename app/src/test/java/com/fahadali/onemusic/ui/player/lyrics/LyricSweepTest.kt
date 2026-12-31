package com.fahadali.onemusic.ui.player.lyrics

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricSyllable
import com.fahadali.onemusic.engine.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sweep: where it cuts a line at a moment of the song, row by row, left to right and right to left; a line with only a line time
 * lights whole at its start; the flattened timing agrees with the line's own; and drawing reuses one gradient.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LyricSweepTest {

    private val resources = ApplicationProvider.getApplicationContext<android.app.Application>().resources
    private val style = LyricsStyle.of(resources, synced = true, gutterPx = 0)

    /** Made-up words, one second each. */
    private fun worded(text: String, startMs: Long = 10_000L): LyricLine {
        var at = startMs
        val words = text.split(' ').map { w -> LyricWord(at, at + 1_000L, w).also { at += 1_000L } }
        return LyricLine(startMs, text, words)
    }

    private fun laidOut(line: LyricLine, width: Int = 2_000): LineLayout = LyricsLayouts.build(listOf(line), width, style)[0]!!

    @Test
    fun emphasisUsesRealWordBoundariesAndSurvivesSeeks() {
        val line = LyricLine(100, "go go", listOf(LyricWord(100, 300, "go"), LyricWord(500, 900, "go")))
        val timing = LineTiming.of(line)
        assertEquals(-1, timing.wordAt(99))
        assertEquals(0, timing.wordAt(100))
        assertEquals(-1, timing.wordAt(300))
        assertEquals(1, timing.wordAt(500))
        assertEquals(3, timing.wordStart(1))
        assertEquals(5, timing.wordEnd(1))
        assertEquals(-1, timing.wordAt(900))
        assertEquals(0, timing.wordAt(200))
        assertEquals(-1, LineTiming.of(LyricLine(100, "plain")).wordAt(200))
        assertFalse(LineTiming.of(LyricLine(100, "other", timingSource = line)).hasOwnWords)
    }

    @Test
    fun theDefaultSweepKeepsEarlierWordsLitAndSingleWordModeDimsThem() {
        val line = worded("amber amber")
        val layout = laidOut(line)
        val frame = LyricsFrame(resources).apply {
            focus = LyricFocus(listOf(line))
            latest = 0
            scrollLine = 0
        }
        val row = LyricLineView(ApplicationProvider.getApplicationContext(), frame)
        row.bind(0, layout, Long.MAX_VALUE)
        row.layout(0, 0, layout.main.width, layout.height)
        val boundary = layout.main.getPrimaryHorizontal(6)
        fun peak(at: Long, first: Boolean): Int {
            frame.positionMs = at
            return strength(layout) { canvas ->
                canvas.clipRect(if (first) 0f else boundary, 0f, if (first) boundary else layout.main.width.toFloat(), layout.height.toFloat())
                row.draw(canvas)
            }.first
        }
        val revealed = peak(11_200, true)
        assertTrue(revealed > peak(10_000, true))
        assertEquals(revealed, peak(11_900, true))
        frame.currentWordOnly = true
        assertTrue(peak(11_200, true) < revealed)
        assertTrue(peak(10_200, true) > peak(10_200, false))
        assertTrue(peak(11_200, true) < peak(11_200, false))
    }

    @Test
    fun aWordSyncedLineIsCutInsideTheWordBeingSung() {
        val line = worded("amber lantern drift")
        val l = laidOut(line)
        assertEquals(1, l.mainGeometry.rowCount)
        val cut = SweepCut()
        val timing = l.mainTiming
        val g = l.mainGeometry
        // Half way through "lantern" (the second word, 11 s to 12 s).
        val chars = timing.revealedChars(11_500L)
        LyricSweep.cut(g, chars, timing.pieceStart, timing.pieceEnd, 30f, cut)
        val wordStart = LyricSweep.xOn(g, 6, 0)
        val wordEnd = LyricSweep.xOn(g, 13, 0)
        assertEquals(0, cut.row)
        assertEquals((wordStart + wordEnd) / 2f, cut.x, 1f)
        assertTrue(cut.feather > 0f)
        // Later is further right.
        val later = SweepCut()
        LyricSweep.cut(g, timing.revealedChars(11_800L), timing.pieceStart, timing.pieceEnd, 30f, later)
        assertTrue(later.x > cut.x)
        // Before the line nothing is lit; after it everything is.
        assertEquals(0f, timing.revealedChars(9_000L), 0f)
        assertEquals(line.text.length.toFloat(), timing.revealedChars(13_500L), 0f)
        LyricSweep.cut(g, timing.revealedChars(13_500L), timing.pieceStart, timing.pieceEnd, 30f, later)
        assertEquals(g.rowCount, later.row)
    }

    @Test
    fun aRightToLeftLineIsLitFromTheRight() {
        val line = worded("שלום עולם יפה")
        val l = laidOut(line)
        val g = l.mainGeometry
        assertTrue(g.rowRtl[0])
        val timing = l.mainTiming
        val early = SweepCut()
        val late = SweepCut()
        LyricSweep.cut(g, timing.revealedChars(10_300L), timing.pieceStart, timing.pieceEnd, 30f, early)
        LyricSweep.cut(g, timing.revealedChars(11_700L), timing.pieceStart, timing.pieceEnd, 30f, late)
        assertEquals(0, early.row)
        assertTrue("the cut moves left as the line is sung: ${early.x} then ${late.x}", late.x < early.x)
        assertTrue(early.x <= g.rowRight[0] && late.x >= g.rowLeft[0])
    }

    @Test
    fun aWrappedLineIsCutOnTheRowBeingSung() {
        val line = worded("one two three four five six seven eight nine ten eleven twelve")
        val l = laidOut(line, width = 500)
        val g = l.mainGeometry
        assertTrue(g.rowCount >= 2)
        val timing = l.mainTiming
        val cut = SweepCut()
        // Half way through the last word: the last row.
        LyricSweep.cut(g, timing.revealedChars(21_500L), timing.pieceStart, timing.pieceEnd, 30f, cut)
        assertEquals(g.rowCount - 1, cut.row)
        // A row's first letter is not lit half way at once: the feather grows in from the row's start.
        val start = SweepCut()
        LyricSweep.cut(g, g.rowStart[1] + 0.05f, timing.pieceStart, timing.pieceEnd, 30f, start)
        assertEquals(1, start.row)
        assertTrue(start.feather < 30f)
    }

    @Test
    fun aLineSyncedLineLightsWholeAtItsStart() {
        val line = LyricLine(20_000L, "harbour of paper boats")
        val timing = LineTiming.of(line)
        assertEquals(false, timing.wordSynced)
        assertEquals(0f, timing.revealedChars(19_999L), 0f)
        assertEquals(line.text.length.toFloat(), timing.revealedChars(20_000L), 0f)
    }

    @Test
    fun theFlattenedTimingAgreesWithTheLine() {
        val syllabled = LyricLine(
            5_000L,
            "lighthouse keeper",
            listOf(
                LyricWord(5_000L, 6_200L, "lighthouse", listOf(LyricSyllable(5_000L, 5_400L, 0, 5), LyricSyllable(5_600L, 6_200L, 5, 10))),
                LyricWord(6_600L, 7_400L, "keeper"),
            ),
        )
        for (line in listOf(syllabled, worded("slow moon over quiet water"))) {
            val timing = LineTiming.of(line)
            var at = line.timeMs - 500L
            while (at < line.endMs + 500L) {
                assertEquals("at $at", line.revealedChars(at), timing.revealedChars(at), 0.0001f)
                at += 37L
            }
        }
    }

    @Test
    fun reduceMotionLightsAWordAtATime() {
        val line = worded("amber lantern drift")
        val timing = LineTiming.of(line)
        assertEquals(0f, timing.steppedChars(9_999L), 0f)
        assertEquals(5f, timing.steppedChars(10_400L), 0f)
        assertEquals(13f, timing.steppedChars(11_100L), 0f)
        assertEquals(line.text.length.toFloat(), timing.steppedChars(13_000L), 0f)
    }

    @Test
    fun drawingReusesOneGradient() {
        val line = worded("amber lantern drift")
        val l = laidOut(line)
        val painter = SweepPainter()
        painter.setColor(0xFFFFFFFF.toInt())
        val bitmap = Bitmap.createBitmap(2_000, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cut = SweepCut()
        var at = 10_000L
        while (at < 13_000L) {
            LyricSweep.cut(l.mainGeometry, l.mainTiming.revealedChars(at), l.mainTiming.pieceStart, l.mainTiming.pieceEnd, 30f, cut)
            painter.drawCut(canvas, l.main, l.mainGeometry, cut, 1f)
            at += 16L
        }
        painter.setColor(0xFFFFFFFF.toInt())
        assertEquals(1, painter.gradientsMade)
        bitmap.recycle()
    }

    /** The strongest and the usual strength (alpha) of what [draw] puts on an empty picture. */
    private fun strength(l: LineLayout, draw: (Canvas) -> Unit): Pair<Int, Int> {
        val bitmap = Bitmap.createBitmap(l.main.width + 200, l.main.height + 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate(100f, 100f)
        draw(canvas)
        val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        bitmap.recycle()
        val alphas = pixels.map { it ushr 24 }.filter { it > 0 }
        return alphas.max() to alphas.groupingBy { it }.eachCount().maxBy { it.value }.key
    }

    @Test
    fun joinedLettersHaveNoBrightSpotsWhereTheyOverlap() {
        val l = laidOut(worded("مجھ کو آہوں میں بھر لو نہ تم"))
        assertTrue(l.mainGeometry.joined)
        val painter = SweepPainter().apply { setColor(0xFFFFFFFF.toInt()) }
        val faded = (LyricsMotion.UNSUNG_ALPHA * 255).toInt()

        val (spots, _) = strength(l) { painter.drawWhole(it, l.main, sung = false, alpha = 1f) }
        assertTrue("letter by letter the joins do stand out, or this test shows nothing: $spots", spots > faded + 20)

        val (most, usual) = strength(l) { painter.drawWhole(it, l.main, sung = false, alpha = 1f, joined = true) }
        assertEquals("one strength all over", faded.toFloat(), most.toFloat(), 2f)
        assertEquals(faded.toFloat(), usual.toFloat(), 2f)

        // Cut by the sweep just at its beginning: what is not sung yet has no spots either.
        val cut = SweepCut()
        LyricSweep.cut(l.mainGeometry, 0.01f, l.mainTiming.pieceStart, l.mainTiming.pieceEnd, 30f, cut)
        val left = strength(l) { c ->
            // Its second half (the words run from right to left).
            c.clipRect(-100f, -100f, (l.mainGeometry.rowLeft[0] + l.mainGeometry.rowRight[0]) / 2f, l.main.height + 100f)
            painter.drawCut(c, l.main, l.mainGeometry, cut, 1f)
        }.first
        assertEquals(faded.toFloat(), left.toFloat(), 2f)
    }

    @Test
    fun onlyJoinedLettersTakeTheLongerWay() {
        assertFalse(SweepGeometry.overlap("Jaaoonga kahaan, main to hoon yahaan"))
        assertTrue(SweepGeometry.overlap("नर्म सी साँसों में"))
        assertTrue(SweepGeometry.overlap("ਤੇਰੇ ਬਿਨਾ"))
    }
}
