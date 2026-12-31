package com.fahadali.onemusic.ui.player.lyrics

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricLine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * The lyrics list following the song, on app time: the line being heard is brought to where it is read; a drag by hand starts
 * browsing, which ends 600 ms after the list stops when the line is on screen and after 5 s when it is not, and never while paused;
 * a drag asks for the controls to hide or come back; a tap seeks with the offset; the frame loop runs only while shown and playing.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w393dp-h852dp-port-xxhdpi")
class LyricsFollowTest {

    private val seeks = ArrayList<Long>()
    private val controls = ArrayList<Boolean>()
    private lateinit var host: LyricsHost
    private val view: LyricsView get() = host.view

    private fun open(lines: List<LyricLine>, at: Long, playing: Boolean) {
        host = LyricsHost.open()
        view.listener = object : LyricsView.Listener {
            override fun onSeekTo(positionMs: Long) {
                seeks += positionMs
            }

            override fun onControlsWanted(shown: Boolean) {
                controls += shown
            }
        }
        view.setReading(host.reading(at, playing))
        view.show(LyricsContent.Lines("song", lines))
        host.settleLayouts()
        host.step(10)
    }

    @After
    fun tearDown() = host.close()

    private fun rowOf(index: Int): View? {
        for (i in 0 until view.list.childCount) {
            val row = view.list.getChildAt(i) as? LyricRowView ?: continue
            if (row.index == index) return row
        }
        return null
    }

    /** A slow drag by hand on the lyrics, [dy] px (negative: the finger goes up, reading on), held still before it lets go. */
    private fun drag(dy: Int) {
        val x = view.width / 2f
        val y0 = view.height * 0.4f
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            view.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, y0)
        val steps = 12
        for (s in 1..steps) {
            host.step(1)
            send(MotionEvent.ACTION_MOVE, y0 + dy * s / steps.toFloat())
        }
        // Held still, so it lets go with no fling.
        host.pass(200)
        send(MotionEvent.ACTION_MOVE, y0 + dy)
        send(MotionEvent.ACTION_UP, y0 + dy)
        host.step(2)
    }

    @Test
    fun theNextLineIsBroughtToWhereItIsRead() {
        val lines = LyricsHost.madeUpLines(everyMs = 5_000L)
        open(lines, at = 12_500L, playing = true)
        val current = rowOf(1)
        assertNotNull(current)
        assertEquals(view.list.paddingTop.toFloat(), current!!.top.toFloat(), 2f)
        // The line at 15 s: the list starts moving a beat ahead of it and lands as it is sung.
        host.pass(3_200)
        assertTrue(view.positionMs >= 15_600L)
        val next = rowOf(2)!!
        assertEquals(view.list.paddingTop.toFloat(), next.top.toFloat(), 2f)
        assertEquals(0f, next.translationY, 0.01f)
        assertEquals(1f, next.alpha, 0.01f)
        assertEquals("the line left behind dims", LyricsMotion.FALLOFF_ALPHA_PHONE[1], rowOf(1)!!.alpha, 0.05f)
    }

    @Test
    fun browsingEndsShortlyAfterTheListStopsWhenTheLineIsOnScreen() {
        open(LyricsHost.madeUpLines(everyMs = 30_000L), at = 36_000L, playing = true)
        drag(-120)
        assertTrue(view.isBrowsing)
        assertEquals(LyricsMotion.BROWSING_ALPHA, rowOf(3)!!.alpha, 0.05f)
        host.pass(450)
        assertTrue("still browsing just after letting go", view.isBrowsing)
        host.pass(300)
        assertFalse(view.isBrowsing)
        // Followed back: the line is where it is read again.
        host.pass(800)
        assertEquals(view.list.paddingTop.toFloat(), rowOf(1)!!.top.toFloat(), 2f)
    }

    @Test
    fun browsingAwayFromTheLineEndsAfterFiveSeconds() {
        open(LyricsHost.madeUpLines(everyMs = 30_000L), at = 36_000L, playing = true)
        drag(-1_400)
        drag(-1_400)
        assertTrue(view.isBrowsing)
        assertTrue(rowOf(1) == null || rowOf(1)!!.bottom <= 0)
        host.pass(2_000)
        assertTrue(view.isBrowsing)
        host.pass(3_300)
        assertFalse(view.isBrowsing)
    }

    @Test
    fun pausedBrowsingStaysWhereItWasLeft() {
        open(LyricsHost.madeUpLines(everyMs = 30_000L), at = 36_000L, playing = false)
        drag(-300)
        assertTrue(view.isBrowsing)
        host.pass(6_000)
        assertTrue(view.isBrowsing)
        // Playing again brings following back.
        view.setReading(host.reading(36_000L, playing = true))
        host.pass(800)
        assertFalse(view.isBrowsing)
    }

    @Test
    fun aDragAsksForTheControlsToHideAndComeBack() {
        open(LyricsHost.madeUpLines(everyMs = 30_000L), at = 36_000L, playing = false)
        drag(-200)
        assertEquals(false, controls.firstOrNull())
        controls.clear()
        drag(200)
        assertTrue(controls.contains(true))
    }

    @Test
    fun aTapSeeksToTheLineWithTheOffset() {
        val lines = LyricsHost.madeUpLines(everyMs = 5_000L)
        open(lines, at = 12_500L, playing = false)
        view.setOffsetMs(300)
        host.step(2)
        rowOf(3)!!.performClick()
        assertEquals(listOf(lines[3].timeMs + 300), seeks)
    }

    @Test
    fun withTheControlsHiddenATapOnTheLowerHalfBringsThemBack() {
        open(LyricsHost.madeUpLines(everyMs = 5_000L), at = 12_500L, playing = false)
        view.controlsShown = false
        val x = view.width / 2f
        val y = view.height * 0.75f
        val t = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val e = MotionEvent.obtain(t, t + 40, action, x, y, 0)
            view.dispatchTouchEvent(e)
            e.recycle()
        }
        host.step(2)
        assertEquals(listOf(true), controls)
        assertTrue("the tap did not seek", seeks.isEmpty())
    }

    @Test
    fun theFrameLoopRunsOnlyWhileShownAndPlaying() {
        open(LyricsHost.madeUpLines(everyMs = 5_000L), at = 12_500L, playing = false)
        assertFalse(view.frameLoop.posted)
        view.setReading(host.reading(12_500L, playing = true))
        assertTrue(view.frameLoop.posted)
        host.step(5)
        view.shown = false
        assertFalse(view.frameLoop.posted)
        view.shown = true
        assertTrue(view.frameLoop.posted)
        view.setReading(host.reading(13_000L, playing = false))
        host.step(3)
        assertFalse(view.frameLoop.posted)
        view.setReading(host.reading(13_000L, playing = true))
        host.step(2)
        host.close()
        assertFalse("detached", view.frameLoop.posted)
        host = LyricsHost.open()
    }

    @Test
    fun aPausedSeekLandsAtOnce() {
        val lines = LyricsHost.madeUpLines(everyMs = 5_000L)
        open(lines, at = 12_500L, playing = false)
        view.setReading(host.reading(52_000L, playing = false, jumps = 1))
        assertEquals(52_000L, view.positionMs)
        host.pass(1_200)
        val row = rowOf(9)
        assertNotNull(row)
        assertTrue(abs(row!!.top - view.list.paddingTop) <= 2)
    }
}
