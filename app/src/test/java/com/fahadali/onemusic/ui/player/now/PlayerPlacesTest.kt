package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the player's parts stand: One UI 9.5's shares of the window on phones and large screens, and all of it still there on small ones. */
class PlayerPlacesTest {

    /** A window in dp (one pixel each), the system's bars included. */
    private fun window(w: Float, h: Float, smallest: Int, top: Float = 32f, bottom: Float = 16f, rtl: Boolean = false) =
        PageWindow(w, h, 1f, smallest, landscape = w > h, top = top, bottom = bottom, rtl = rtl)

    private fun places(window: PageWindow, queueOpen: Boolean = false, withVolume: Boolean = true) =
        PlayerPlaces.of(window, infoHeight = if (window.smallest >= 600) 60f else 44f, headHeight = 60f, queueOpen = queueOpen, withVolume = withVolume)

    private val coverScreen = window(411f, 960f, 411)

    @Test
    fun onAPhoneTheCoverIsLargeWhilePlayingAndMuchSmallerPaused() {
        val p = places(coverScreen)
        assertEquals(349f, p.cover.width, 1f)
        assertEquals(p.cover.width, p.cover.height, 0f)
        assertEquals(193f, p.coverPaused.width, 1f)
        assertEquals("its top at 12 %", 115f, p.cover.top, 1f)
        assertEquals("30dp lower", p.cover.top + 30f, p.coverPaused.top, 0.01f)
        assertEquals("both in the middle", 205.5f, p.cover.centerX, 0.01f)
        assertEquals(205.5f, p.coverPaused.centerX, 0.01f)
        val other = places(window(393f, 852f, 393))
        assertEquals(315f, other.cover.width, 1f)
        assertEquals(185f, other.coverPaused.width, 1f)
    }

    @Test
    fun aLargerCoverTakesTheRoomThereIsAndCoversNothing() {
        fun larger(w: PageWindow, queue: Boolean, volume: Boolean) = PlayerPlaces.of(w, 44f, 60f, queue, volume, largeCover = true)
        val phone = larger(coverScreen, queue = false, volume = true)
        assertEquals("nearly the whole width", 378f, phone.cover.width, 1f)
        assertEquals("as much free over it as under the artist", phone.cover.top - phone.bar.bottom, phone.options.top - phone.info.bottom, 0.1f)
        val short = larger(window(360f, 780f, 360), queue = false, volume = true)
        assertTrue("room to breathe on a shorter phone", short.cover.top - short.bar.bottom >= 11.9f && short.options.top - short.info.bottom >= 11.9f)
        val windows = listOf(
            coverScreen, window(384f, 832f, 384), window(393f, 720f, 393, rtl = true), window(360f, 560f, 360), window(411f, 420f, 411), window(891f, 411f, 411),
            window(841f, 701f, 701), window(701f, 841f, 701), window(920f, 698f, 698), window(1280f, 800f, 800), window(800f, 1280f, 800),
        )
        for (w in windows) for (queue in listOf(false, true)) for (volume in listOf(false, true)) {
            val usual = places(w, queue, volume)
            val p = larger(w, queue, volume)
            val where = "$w queue $queue volume $volume: ${p.cover}"
            assertTrue(where, p.cover.width >= usual.cover.width - 0.01f)
            assertTrue(where, p.coverPaused.width <= p.cover.width + 0.01f && p.coverPaused.bottom <= p.cover.bottom + 0.01f)
            assertEquals("the buttons stay", usual.options.top, p.options.top, if (w.landscape) 40f else 0.01f)
            if (w.landscape && !(w.large && queue)) {
                assertTrue(where, p.cover.left >= 0f && p.cover.right <= p.column.left + 0.01f)
            } else if (p.cover.width > 0f) {
                assertTrue(where, p.cover.top >= p.bar.bottom && p.info.top >= p.cover.bottom && p.info.bottom <= p.options.top)
                assertTrue(where, p.cover.left >= p.column.left && p.cover.right <= p.column.right)
            }
        }
    }

    @Test
    fun aFullCoverFillsItsSideAndMeltsBeforeTheButtons() {
        fun full(w: PageWindow, queue: Boolean = false, volume: Boolean = true) = PlayerPlaces.of(w, 44f, 60f, queue, volume, fullCover = true, heartApart = true)
        val phone = full(coverScreen)
        assertEquals(1f, phone.full, 0f)
        assertTrue("from edge to edge, and behind the status bar", phone.cover.left <= 0f && phone.cover.right >= 411f && phone.cover.top <= 0f)
        assertEquals("it keeps still while paused", phone.cover, phone.coverPaused)
        assertEquals(phone.info, phone.infoPaused)
        assertTrue("whole under the bar, gone before the title", phone.melt.solid.bottom > phone.bar.bottom && phone.melt.gone.bottom <= phone.info.top)
        assertEquals("the heart is level with the title", phone.info.centerY, phone.heart!!.centerY, 0.01f)
        val windows = listOf(
            coverScreen, window(384f, 832f, 384), window(393f, 720f, 393, rtl = true), window(360f, 560f, 360), window(411f, 420f, 411), window(891f, 411f, 411),
            window(841f, 701f, 701), window(701f, 841f, 701), window(841f, 701f, 701, rtl = true), window(1280f, 800f, 800), window(800f, 1280f, 800),
        )
        for (w in windows) for (queue in listOf(false, true)) for (volume in listOf(false, true)) {
            val p = full(w, queue, volume)
            val usual = places(w, queue, volume)
            val where = "$w queue $queue volume $volume: $p"
            assertEquals(where, usual.transport, p.transport)
            val heart = p.heart!!
            assertTrue(where, heart.left >= p.column.left && heart.right <= p.column.right)
            assertTrue(where, heart.left >= p.info.right - 0.1f || heart.right <= p.info.left + 0.1f)
            if (p.full == 0f) {
                assertEquals(where, usual.cover, p.cover)
                continue
            }
            assertEquals(where, p.cover.width, p.cover.height, 0.01f)
            assertTrue(where, p.cover.left <= p.melt.gone.left + 0.01f && p.cover.right >= p.melt.gone.right - 0.01f && p.cover.bottom >= p.melt.gone.bottom - 0.01f)
            assertTrue(where, p.info.top >= p.bar.bottom && p.info.bottom <= minOf(p.options.top, p.seek.top))
            assertTrue(where, p.melt.gone.bottom <= p.info.centerY + 0.01f || w.landscape && !(w.large && queue))
        }
        assertEquals("no room for it in a low window", 0f, full(window(411f, 420f, 411)).full, 0f)
    }

    @Test
    fun theTitleIsRightUnderTheCoverAndComesAlongWithIt() {
        val p = places(coverScreen)
        assertEquals(p.cover.bottom + 24f, p.info.top, 0.5f)
        assertEquals(p.coverPaused.bottom + 32.6f, p.infoPaused.top, 0.5f)
        assertEquals("85 % of the width", 349f, p.info.width, 1f)
    }

    @Test
    fun hidingTheStatusAndVolumeGivesSpaceBackToThePlayer() {
        for (window in listOf(coverScreen, window(841f, 701f, 701), window(393f, 720f, 393, rtl = true))) {
            val full = places(window)
            val compact = PlayerPlaces.of(window, if (window.smallest >= 600) 60f else 44f, 60f, queueOpen = false, withVolume = false, withStatus = false)
            assertNull(compact.volume)
            assertFalse(compact.statusAlone)
            assertTrue(compact.seek.top > full.seek.top)
            assertTrue(compact.cover.width >= full.cover.width)
            assertTrue(compact.options.bottom <= compact.seek.top)
        }
    }

    @Test
    fun reorderedRowsGetASmallGapAndKeepTheBottomEdge() {
        val order = PlayerRow.ordered(listOf("playback", "progress", "actions", "volume"))
        val p = PlayerPlaces.of(coverScreen, 44f, 60f, false, false, false, order)
        assertEquals(4f, p.seek.top - p.transport.bottom, 0f)
        assertEquals(12f, p.options.top - p.seek.bottom, 0f)
        assertEquals(coverScreen.height - coverScreen.bottom - 8f, p.options.bottom, 0.01f)
    }

    @Test
    fun unfoldedLyricsUseTheSpaceAboveTheControlsForArtwork() {
        val order = PlayerRow.ordered(listOf("playback", "progress", "actions", "volume"))
        val p = PlayerPlaces.of(window(920f, 698f, 698), 66f, 60f, false, false, false, order)
        val cover = requireNotNull(p.corner)
        assertTrue(cover.width > 200f)
        assertTrue(cover.bottom < p.info.top && p.info.bottom < p.transport.top)
        assertTrue(p.transport.top - p.info.bottom <= 25f)
    }

    @Test
    fun everyOrderKeepsTheRowsInsideThePlayerAndAboveNavigation() {
        fun orders(rows: List<PlayerRow>): List<List<PlayerRow>> = if (rows.isEmpty()) listOf(emptyList())
            else rows.flatMap { first -> orders(rows - first).map { listOf(first) + it } }
        assertEquals(PlayerRow.entries, PlayerRow.ordered(listOf("unknown", "actions", "actions")))
        val windows = listOf(coverScreen, window(841f, 701f, 701), window(393f, 752f, 393, rtl = true), window(640f, 320f, 320))
        for (order in orders(PlayerRow.entries)) for (w in windows) for (bits in 0..7) {
            val volume = bits and 1 != 0 && (w.large || !w.landscape)
            val p = PlayerPlaces.of(w, 44f, 60f, bits and 2 != 0, volume, bits and 4 != 0, order)
            val rows = order.mapNotNull { row ->
                when (row) {
                    PlayerRow.TITLE -> p.info
                    PlayerRow.INFO -> p.status.takeIf { bits and 4 != 0 && p.statusAlone }
                    PlayerRow.ACTIONS -> p.options
                    PlayerRow.PLAYBACK -> p.transport
                    PlayerRow.PROGRESS -> p.seek
                    PlayerRow.VOLUME -> p.volume
                }
            }
            val label = "$order $w $bits"
            assertTrue(label, rows.first().top >= p.bar.bottom - 0.1f)
            for ((a, b) in rows.zipWithNext()) {
                // A status line below the times shares the empty margin of the next button.
                val margin = if (a == p.status && b in listOf(p.options, p.transport)) 12f else 0f
                assertTrue("$label $a then $b", a.bottom <= b.top + margin + 0.1f)
            }
            assertTrue(label, rows.last().bottom <= w.height - w.bottom + 0.1f)
            assertTrue(label, p.status.bottom <= w.height - w.bottom + 0.1f)
            if (p.volume != null && p.volume.top > p.status.top) assertTrue(label, p.status.bottom <= p.volume.top + 0.1f)
        }
    }

    @Test
    fun theButtonsStandFromTheBottomUp() {
        val p = places(coverScreen)
        val foot = 960f - 16f
        // The volume bar is in the room One UI leaves under the big buttons.
        assertEquals(foot - 48f, p.transport.bottom, 1f)
        assertEquals(p.transport.bottom + 4f, p.volume!!.top, 0f)
        assertTrue(p.volume!!.bottom <= foot)
        assertEquals(84f, p.transport.height, 0f)
        assertEquals(32f, p.seek.height, 0f)
        assertEquals("above the seek bar", 4f, p.seek.top - p.options.bottom, 0f)
        assertEquals(62f, p.options.height, 0f)
        assertEquals("the line starts 30dp in", 30f, p.elapsed.left, 0.5f)
        assertEquals(411f - 30f, p.remaining.right, 0.5f)
        assertEquals(23f, p.elapsed.top - p.seek.top, 0.01f)
        assertTrue("a row of its own under the times", p.statusAlone && p.status.top >= p.elapsed.bottom)
        assertTrue("high enough for a finger", p.status.height >= 40f)
        assertTrue("whose words are far from the seek bar", p.status.centerY - p.seek.centerY >= 44f)
        assertTrue("nothing of it takes the bar's touches", p.status.top - p.seek.bottom >= 12f)
        assertTrue("and clear of the big buttons' glyphs", p.status.bottom < p.transport.centerY - 26f)
        assertEquals("the rows are one width", p.transport.left to p.transport.right, p.options.left to p.options.right)
        // Turning off the volume slider gives its room back to the controls.
        assertEquals(foot - 8f, places(coverScreen, withVolume = false).transport.bottom, 0.01f)
    }

    /** On its side too the status line has a row of its own: the small buttons go up into the room under the artist. */
    @Test
    fun onItsSideTheStatusLineHasItsRowToo() {
        val p = places(window(852f, 393f, 393, top = 24f, bottom = 0f), withVolume = false)
        assertTrue(p.statusAlone && p.status.top >= p.elapsed.bottom)
        assertTrue(p.status.top - p.seek.bottom >= 12f)
        assertTrue("under the artist", p.options.top >= p.info.bottom)
        assertTrue("over the seek bar", p.options.bottom <= p.seek.top)
    }

    /** A window with no room for another row. */
    @Test
    fun inALowWindowTheStatusLineIsBetweenTheTimes() {
        val p = places(window(640f, 320f, 320, top = 24f, bottom = 0f), withVolume = false)
        assertFalse(p.statusAlone)
        assertEquals(p.elapsed.right, p.status.left, 0f)
        assertEquals(p.remaining.left, p.status.right, 0f)
        assertEquals(p.elapsed.top, p.status.top, 0f)
        assertEquals("time labels end before the compact button row", p.elapsed.bottom, p.transport.top, 0.01f)
    }

    @Test
    fun onASmallScreenTheCoverIsAsLargeAsFits() {
        for (window in listOf(window(360f, 640f, 360, top = 24f, bottom = 48f), window(320f, 480f, 320, top = 24f, bottom = 48f), window(411f, 420f, 411))) {
            val p = places(window)
            assertTrue("$window", p.info.bottom <= p.options.top)
            assertTrue(p.infoPaused.bottom <= p.options.top + 0.01f)
            assertTrue(p.cover.width >= 0f)
            assertTrue(p.coverPaused.width <= p.cover.width)
        }
        assertEquals("too little for a cover: none", 0f, places(window(360f, 360f, 340)).cover.width, 0f)
    }

    @Test
    fun aPhoneOnItsSideHasTheCoverBesideTheRestWhichIsSpreadOverTheHeight() {
        val p = places(window(852f, 393f, 393, top = 24f, bottom = 0f), withVolume = false)
        assertEquals(295f, p.cover.width, 1f)
        assertEquals(207f, p.coverPaused.width, 1f)
        assertEquals("45 : 55", 0.45f * 852f, p.column.left, 0.5f)
        assertTrue(p.cover.right <= p.column.left)
        assertEquals("in the middle of the height", p.cover.centerY, p.coverPaused.centerY, 0.01f)
        assertEquals("under the bar", p.bar.bottom, p.info.top, 0.01f)
        assertEquals("the big buttons on the edge", 393f, p.transport.bottom, 0.01f)
        assertEquals("halfway to the gap above the seek bar", (p.info.bottom + p.seek.top - 4f) / 2f, p.options.centerY, 0.5f)
        assertNull(p.volume)
        assertNull("no room for a small cover over the title", p.corner)
        assertEquals(0f, p.headed, 0f)
    }

    @Test
    fun unfoldedTheQueueStandsAtTheStartAndTheRestBesideIt() {
        // The inner screen held upright and sideways, and a smaller one.
        val upright = places(window(802f, 890f, 802), queueOpen = true)
        assertEquals(282f, upright.cover.width, 1f)
        assertEquals(220f, upright.coverPaused.width, 1f)
        assertEquals("50dp lower", upright.cover.top + 50f, upright.coverPaused.top, 0.01f)
        assertEquals(0.45f * 802f, upright.queue.right, 0.5f)
        assertEquals(upright.queue.right, upright.column.left, 0.01f)
        assertTrue(upright.transport.left > upright.queue.right)
        val sideways = places(window(890f, 802f, 802), queueOpen = true)
        assertEquals(181f, sideways.cover.width, 1f)
        assertEquals(157f, sideways.coverPaused.width, 1f)
        val smaller = places(window(841f, 701f, 701), queueOpen = true)
        assertEquals("fits above the spaced rows", 219f, smaller.cover.width, 1f)
        assertEquals(171f, smaller.coverPaused.width, 1f)
        for (p in listOf(upright, sideways, smaller)) {
            assertEquals(1f, p.headed, 0f)
            assertTrue("all of it over the small buttons", p.info.bottom <= p.options.top)
        }
    }

    @Test
    fun unfoldedWithoutTheQueueItIsAColumnUprightAndTwoSidesSideways() {
        val upright = places(window(802f, 890f, 802))
        assertEquals(305f, upright.cover.width, 1f)
        assertEquals(200.5f, upright.coverPaused.width, 1f)
        assertEquals(401f, upright.cover.centerX, 0.5f)
        assertTrue("the queue is off the page", upright.queue.right <= 0f)
        val sideways = places(window(841f, 701f, 701))
        assertEquals(284f, sideways.cover.width, 1f)
        assertEquals(174f, sideways.coverPaused.width, 1f)
        assertTrue(sideways.cover.right < sideways.column.left)
        assertNotNull(sideways.corner)
        assertTrue("over the title, under the bar", sideways.corner!!.bottom < sideways.info.top && sideways.corner!!.top > sideways.bar.bottom)
        assertEquals(sideways.info.centerX, sideways.corner!!.centerX, 0.01f)
    }

    @Test
    fun onTheWayAllIsBetweenTheTwo() {
        val window = window(841f, 701f, 701)
        val closed = places(window)
        val open = places(window, queueOpen = true)
        val half = closed.toward(open, 0.5f)
        assertEquals((closed.cover.left + open.cover.left) / 2f, half.cover.left, 0.01f)
        assertEquals((closed.seek.width + open.seek.width) / 2f, half.seek.width, 0.01f)
        assertEquals(0.5f, half.headed, 0f)
        assertEquals("the lyrics' own place changes at once", closed.lyrics, closed.toward(open, 0.4f).lyrics)
        assertEquals(open.lyrics, closed.toward(open, 0.6f).lyrics)
        assertEquals(closed, closed.toward(open, 0f))
        assertEquals(open, closed.toward(open, 1f))
    }

    @Test
    fun theLyricsAndAPhonesQueueEndALittleOverTheSeekBar() {
        val p = places(coverScreen)
        assertEquals(p.options.bottom - 42f, p.queue.bottom, 0.01f)
        assertEquals("from the very top", 0f, p.queue.top, 0f)
        assertEquals(p.queue.bottom, p.lyrics.top + p.lyricsCut, 0.01f)
        assertEquals("behind the buttons to the screen's foot", 944f, p.lyrics.bottom, 0.01f)
        assertEquals("under the row with the small cover", p.head.bottom, p.lyrics.top, 0f)
    }

    @Test
    fun fromRightToLeftItIsTheMirror() {
        val window = window(841f, 701f, 701)
        val ltr = places(window, queueOpen = true)
        val rtl = places(window.copy(rtl = true), queueOpen = true)
        assertEquals(841f - ltr.queue.right, rtl.queue.left, 0.01f)
        assertEquals(841f - ltr.elapsed.left, rtl.elapsed.right, 0.01f)
        assertEquals(ltr.cover.top, rtl.cover.top, 0f)
        assertEquals(841f - ltr.cover.centerX, rtl.cover.centerX, 0.01f)
    }
}
