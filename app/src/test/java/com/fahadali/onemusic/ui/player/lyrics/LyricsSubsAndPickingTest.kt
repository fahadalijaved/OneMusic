package com.fahadali.onemusic.ui.player.lyrics

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricLine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The lines under the lines (a translation) open under the shown lyrics and fold away, and picking lines to share stops following and
 * turns taps into picks. App time only (frames of 16 ms); made-up lines.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LyricsSubsAndPickingTest {
    private lateinit var host: LyricsHost
    private val lines = LyricsHost.madeUpLines(count = 20, everyMs = 4_000L)
    private val subs = lines.map { LyricLine(it.timeMs, it.text.uppercase() + " (fr)") }

    private val listener = object : LyricsView.Listener {
        val picked = mutableListOf<Int>()
        val sought = mutableListOf<Long>()
        override fun onSeekTo(positionMs: Long) {
            sought += positionMs
        }
        override fun onLinePicked(index: Int) {
            picked += index
        }
    }

    @Before fun open() {
        host = LyricsHost.open()
        host.view.listener = listener
        host.view.setReading(host.reading(30_000L, playing = false))
    }

    @After fun close() = host.close()

    private fun rowHeight(index: Int): Int {
        val row = (0 until host.view.list.childCount).map { host.view.list.getChildAt(it) }
            .first { host.view.list.getChildAdapterPosition(it) == index }
        return row.height
    }

    @Test fun aTranslationOpensUnderTheLinesAndFoldsAway() {
        host.view.show(LyricsContent.Lines("song", lines))
        host.settleLayouts()
        host.pass(300)
        val bare = rowHeight(6)
        assertEquals(0f, host.view.subOpen)

        host.view.show(LyricsContent.Lines("song", lines, subs = subs))
        host.settleLayouts()
        host.pass(LyricsMotion.SUB_OPEN_MS + 100)
        assertEquals(1f, host.view.subOpen)
        assertTrue("a line grows to hold its translation", rowHeight(6) > bare)

        host.view.show(LyricsContent.Lines("song", lines, subs = null))
        host.settleLayouts()
        host.pass(LyricsMotion.SUB_CLOSE_MS + 100)
        host.settleLayouts()
        host.pass(100)
        assertEquals(0f, host.view.subOpen)
        assertEquals(bare, rowHeight(6))
    }

    @Test fun aNewSongWithATranslationShowsItOpenAtOnce() {
        host.view.show(LyricsContent.Lines("other", lines, subs = subs))
        host.settleLayouts()
        host.pass(32)
        assertEquals(1f, host.view.subOpen)
    }

    @Test fun pickingTurnsTapsIntoPicksAndShowsTheBar() {
        host.view.show(LyricsContent.Lines("song", lines))
        host.settleLayouts()
        host.view.setPicking(true, emptySet())
        host.pass(LyricsMotion.PICK_MS + 50)
        assertTrue(host.view.isPicking)
        assertEquals(android.view.View.VISIBLE, host.view.pickBar.visibility)
        assertEquals("Select lines", host.view.pickBar.count.text.toString())
        assertFalse(host.view.pickBar.share.isEnabled)

        host.view.onLineTap(5)
        assertEquals(listOf(5), listener.picked)
        assertTrue("a tap while picking does not seek", listener.sought.isEmpty())

        host.view.setPicking(true, setOf(5, 7))
        assertEquals("2 selected", host.view.pickBar.count.text.toString())
        assertTrue(host.view.pickBar.share.isEnabled)

        host.view.setPicking(false, emptySet())
        host.pass(LyricsMotion.PICK_MS + 50)
        assertFalse(host.view.isPicking)
        assertEquals(android.view.View.GONE, host.view.pickBar.visibility)
        host.view.onLineTap(5)
        assertEquals(1, listener.sought.size)
    }
}
