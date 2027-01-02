package com.fahadali.onemusic.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The form a music widget takes at each size, and what each form shows at its size. */
class WidgetFormTest {

    @Test
    fun theUsualCellSizesPickTheirOwnForms() {
        // Sizes as One UI's grids give them.
        assertEquals(WidgetForm.SMALL, WidgetForm.pick(170, 180))
        assertEquals(WidgetForm.SMALL, WidgetForm.pick(180, 240))
        assertEquals(WidgetForm.PILL, WidgetForm.pick(250, 40))
        assertEquals(WidgetForm.PILL, WidgetForm.pick(350, 80))
        assertEquals(WidgetForm.PILL, WidgetForm.pick(360, 120))
        assertEquals(WidgetForm.WIDE, WidgetForm.pick(350, 170))
        // One UI's 4×2 on a phone is about 360 × 240 dp: still the wide form; its 4×3 and 4×4 are large.
        assertEquals(WidgetForm.WIDE, WidgetForm.pick(360, 240))
        assertEquals(WidgetForm.LARGE, WidgetForm.pick(360, 360))
        assertEquals(WidgetForm.LARGE, WidgetForm.pick(350, 270))
        assertEquals(WidgetForm.LARGE, WidgetForm.pick(350, 350))
    }

    @Test
    fun aWideButShortWidgetStaysWideAndANarrowOneStaysSmall() {
        // A 4×2 on a big inner screen is tall in dp but still much wider than tall.
        assertEquals(WidgetForm.WIDE, WidgetForm.pick(600, 270))
        // Two cells wide is the small form at any height.
        assertEquals(WidgetForm.SMALL, WidgetForm.pick(180, 400))
        // Dragged down to one row, any widget is the bar.
        assertEquals(WidgetForm.PILL, WidgetForm.pick(110, 60))
    }

    @Test
    fun oneUisOneRowSizesAreTheBar() {
        // One UI's 2×1 ("small", about 125 × 64 dp on a phone, more on a foldable's inner screen) and 4×1.
        assertEquals(WidgetForm.PILL, WidgetForm.pick(125, 64))
        assertEquals(WidgetForm.PILL, WidgetForm.pick(360, 110))
        // The 2×1 bar drops its cover for the title; a 4×1 keeps it, on every grid.
        assertFalse(WidgetForm.pillShowsCover(125, 64))
        assertFalse(WidgetForm.pillShowsCover(108, 49))
        assertTrue(WidgetForm.pillShowsCover(250, 64))
        assertTrue(WidgetForm.pillShowsCover(344, 49))
        // Shuffle and Repeat where the row is long enough for five.
        assertTrue(WidgetForm.pillShowsModes(344, 49))
        assertFalse(WidgetForm.pillShowsModes(250, 84))
    }

    @Test
    fun oneUiSaysWhichSizeAWidgetHasWhereDpCannot() {
        // A foldable's cover screen has six short columns: its 2×2 and 4×2 are both 133 dp tall.
        assertEquals(WidgetForm.SMALL, MusicWidgets.Size(108, 133, WidgetForm.ONE_UI_MEDIUM).form)
        assertEquals(WidgetForm.WIDE, MusicWidgets.Size(344, 133, WidgetForm.ONE_UI_LARGE).form)
        assertEquals(WidgetForm.PILL, MusicWidgets.Size(344, 49, WidgetForm.ONE_UI_WIDE_SMALL).form)
        assertEquals(WidgetForm.PILL, MusicWidgets.Size(180, 110, WidgetForm.ONE_UI_SMALL).form)
        assertEquals(WidgetForm.LARGE, MusicWidgets.Size(344, 300, WidgetForm.ONE_UI_EXTRA_LARGE).form)
        assertEquals(WidgetForm.LARGE, MusicWidgets.Size(344, 552, WidgetForm.ONE_UI_EXTRA_LARGE_LONG).form)
        // Another launcher, or a size not known yet: by dp. A tall one is not a bar for being under 140.
        assertEquals(WidgetForm.SMALL, MusicWidgets.Size(108, 133).form)
        assertEquals(WidgetForm.WIDE, MusicWidgets.Size(344, 133).form)
        assertEquals(WidgetForm.PILL, MusicWidgets.Size(344, 49, oneUi = 128).form)
    }

    @Test
    fun pulledToASizeInBetweenItTakesTheFormThatFillsIt() {
        // A phone with four columns whose Home stops at every cell: it still says "medium" at 3×2 and "large" at 4×3.
        assertEquals(WidgetForm.WIDE, MusicWidgets.Size(237, 123, WidgetForm.ONE_UI_MEDIUM).form)
        assertEquals(WidgetForm.LARGE, MusicWidgets.Size(302, 191, WidgetForm.ONE_UI_LARGE).form)
        assertEquals("a grid of few rows: the wide form would stand in the middle of it", WidgetForm.LARGE, MusicWidgets.Size(360, 240, WidgetForm.ONE_UI_LARGE).form)
        // The sizes themselves stay what they are, on every grid seen so far.
        for ((w, h) in listOf(108 to 133, 124 to 124, 166 to 176, 180 to 123, 180 to 400)) assertEquals("$w x $h", WidgetForm.SMALL, MusicWidgets.Size(w, h, WidgetForm.ONE_UI_MEDIUM).form)
        for ((w, h) in listOf(302 to 123, 344 to 133, 250 to 150, 545 to 210)) assertEquals("$w x $h", WidgetForm.WIDE, MusicWidgets.Size(w, h, WidgetForm.ONE_UI_LARGE).form)
    }

    @Test
    fun everyPartFitsInItsWidget() {
        val sizes = listOf(
            MusicWidgets.Size(108, 49, 2), MusicWidgets.Size(344, 49, 4), MusicWidgets.Size(350, 84, 4), MusicWidgets.Size(180, 110, 2),
            MusicWidgets.Size(108, 133, 8), MusicWidgets.Size(124, 124, 8), MusicWidgets.Size(166, 176, 8), MusicWidgets.Size(180, 400, 8),
            MusicWidgets.Size(344, 133, 16), MusicWidgets.Size(250, 150, 16), MusicWidgets.Size(360, 240, 16), MusicWidgets.Size(545, 210, 16),
            MusicWidgets.Size(237, 123, 8), MusicWidgets.Size(302, 191, 16), MusicWidgets.Size(302, 123, 16), MusicWidgets.Size(344, 230, 32), MusicWidgets.Size(344, 300, 32), MusicWidgets.Size(350, 350, 32), MusicWidgets.Size(250, 270, 32),
        )
        for (size in sizes) {
            val m = size.measures
            // A line of text is about a sixth taller than its size, or stands in a line of its own height.
            val title = maxOf(m.title * 1.18f, m.titleLine)
            val artist = maxOf(m.artist * 1.18f, m.artistLine)
            when (size.form) {
                WidgetForm.PILL -> {
                    assertTrue("$size", title + m.row <= size.heightDp)
                    assertTrue("$size: the buttons to the finger", size.heightDp - m.top - title >= m.row)
                    assertTrue("$size: the words in their line", m.title * 1.18f <= m.titleLine)
                    if (m.five) assertTrue("$size: five boxes side by side", size.widthDp - m.start - m.cover - m.gap - m.end >= 5 * m.row)
                }
                WidgetForm.SMALL -> {
                    assertTrue("$size", m.top + m.cover + m.gap + title + artist + m.row + m.bottom <= size.heightDp)
                    assertTrue("$size: room between the buttons", size.widthDp - m.start - m.end >= m.disc + 2 * m.glyph + 12)
                }
                WidgetForm.WIDE -> {
                    assertTrue("$size", m.cover <= size.heightDp - 20)
                    assertTrue("$size", title + 3 + artist + 13 + 8 + m.row <= size.heightDp - 12)
                    assertTrue("$size", size.widthDp - m.start - m.cover - m.gap - m.end >= m.disc + 2 * m.glyph)
                }
                WidgetForm.LARGE -> assertTrue("$size", m.top + m.cover + 17 + 10 + m.row + m.bottom <= size.heightDp + 1)
            }
        }
    }

    @Test
    fun theBarAndTheTwoByTwoHaveOneUisMeasures() {
        fun close(what: String, expected: Double, real: Float) = assertEquals(what, expected, real.toDouble(), 0.1)
        // One row of 52 dp is the bar's whole height.
        val bar = MusicWidgets.Size(300, 52, WidgetForm.ONE_UI_WIDE_SMALL).measures
        close("cover", 38.5, bar.cover)
        close("its room before it", 6.2, bar.start)
        close("to the buttons", 6.2, bar.gap)
        close("the end", 12.5, bar.end)
        close("words", 9.4, bar.title)
        close("their line", 12.5, bar.titleLine)
        close("a button's box", 25.2, bar.row)
        // The outer two's boxes start and end with the row: every box is the same distance from the next.
        close("half a box more", 12.6, bar.outer)
        close("the glyph in the middle of its box", (bar.row - bar.outerGlyph) / 2.0, bar.outerInset)
        // Two rows of 130 dp: .367 of that is one row, as on a foldable's cover screen.
        val two = MusicWidgets.Size(130, 130, WidgetForm.ONE_UI_MEDIUM).measures
        close("cover", 45.8, two.cover)
        close("its corners", 12.0, two.coverRadius)
        close("title", 9.3, two.title)
        close("artist", 7.9, two.artist)
        close("over", 8.6, two.top)
        close("under the cover", 2.9, two.gap)
        close("sides", 5.7, two.start)
        close("under", 4.3, two.bottom)
        close("play's disc", 27.2, two.disc)
    }

    @Test
    fun onlyTallLargeOnesShowUpNext() {
        assertEquals(0, WidgetForm.largeRows(270))
        assertEquals(listOf(2, 3, 4, NowPlaying.UP_NEXT), listOf(300, 350, 400, 700).map { WidgetForm.largeRows(it) })
    }

    @Test
    fun theQueueFillsWhatIsLeftAndTheCoverTakesItBackAsTheQueueEnds() {
        for (height in 300..600 step 10) {
            val rows = WidgetForm.largeRows(height)
            val m = MusicWidgets.Size(350, height).measures
            val used = WidgetMeasures.LARGE_CHROME + WidgetMeasures.LARGE_LABEL + rows * WidgetMeasures.LARGE_ROW + m.cover
            assertTrue("$height: $used", used <= height + 0.5f && (rows == NowPlaying.UP_NEXT || height - used < 1f))
        }
        val size = MusicWidgets.Size(350, 400)
        assertTrue(size.measures(1).cover > size.measures(4).cover)
        assertEquals("with nothing to come, as it was", 175f, size.measures(0).cover, 0.1f)
    }
}
