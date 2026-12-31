package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.QueueScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import kotlin.math.abs

/**
 * Stream details as a sheet: a downward swipe over its content closes it when the content is at the top (the library's sheet used to
 * spring back open after such a drag), an upward one leaves it open, and its rows are plain text with no pressed look.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class StreamDetailsSheetTest {

    private var service: SessionLink.Listener? = null
    private lateinit var player: QueueScreens.LivePlayer

    private val streaming = StreamStatus(
        phase = StreamPhase.STREAMING, codecMime = "audio/opus", containerMime = "audio/webm", kbps = 160, sampleRateHz = 48_000,
        channels = 2, sizeBytes = 3_620_000, throughputBps = 1_080_000, transferring = true, aheadMs = 59_000, downloadedBytes = 2_400_000,
        cachedBytes = 2_400_000, client = "ANDROID_VR", itag = 251, resolveMs = 1_840, askMs = 1_560, checkMs = 410,
    )

    private fun open(streaming: StreamStatus = this.streaming, test: (QueueActivity, StreamDetailsSheet) -> Unit) {
        Screens.prepare()
        val songs = QueueScreens.queue()
        player = QueueScreens.LivePlayer(songs, 2)
        Screens.app().graph.playbackClient = PlaybackClient(
            SessionConnector { listener ->
                service = listener
                Futures.immediateFuture(QueueScreens.LiveLink(player))
            },
            MainScope(),
        )
        ActivityScenario.launch<QueueActivity>(Intent(Screens.app(), QueueActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected }
                // A few readings a quarter of a second apart, as the service sends them: enough for the speed graph.
                for (speed in listOf(900_000L, 1_200_000L, 1_080_000L)) {
                    service!!.onCommand(SessionCommands.STREAM_STATUS, streaming.copy(mediaId = songs[2].videoId, throughputBps = speed).toBundle())
                    Screens.settle(250)
                }
                StreamDetailsSheet.show(a.supportFragmentManager, 0xFFE0101E.toInt())
                Screens.settle(1200)
                val sheet = a.supportFragmentManager.findFragmentByTag(StreamDetailsSheet.TAG) as StreamDetailsSheet
                assertEquals(BottomSheetBehavior.STATE_EXPANDED, behavior(sheet).state)
                test(a, sheet)
            }
        }
    }

    private fun behavior(sheet: StreamDetailsSheet) = (sheet.requireDialog() as BottomSheetDialog).behavior

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** A finger on the sheet's content [from] px below its top, moved by [by] px over [steps] frames, then lifted. */
    private fun drag(sheet: StreamDetailsSheet, from: Int, by: Int, steps: Int = 30) {
        val decor = sheet.requireDialog().window!!.decorView
        val content = sheet.requireView()
        val at = IntArray(2)
        content.getLocationInWindow(at)
        val x = at[0] + content.width / 2f
        val y0 = (at[1] + from).toFloat()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) {
            val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            decor.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, y0)
        for (i in 1..steps) {
            idle(16)
            send(MotionEvent.ACTION_MOVE, y0 + by * i / steps.toFloat())
        }
        idle(16)
        send(MotionEvent.ACTION_UP, y0 + by)
    }

    @Test
    fun aDownwardSwipeOverTheContentClosesTheSheet() = open { a, sheet ->
        val scroll = sheet.requireView().findViewById<View>(R.id.stream_scroll)
        assertFalse("content at the top", scroll.canScrollVertically(-1))
        drag(sheet, from = 400, by = 700)
        Screens.settle(1200)
        assertNull("the sheet closed", a.supportFragmentManager.findFragmentByTag(StreamDetailsSheet.TAG))
    }

    @Test
    fun anUpwardSwipeLeavesItOpen() = open { a, sheet ->
        drag(sheet, from = 600, by = -300)
        Screens.settle(1200)
        assertNotNull(a.supportFragmentManager.findFragmentByTag(StreamDetailsSheet.TAG))
        assertEquals(BottomSheetBehavior.STATE_EXPANDED, behavior(sheet).state)
    }

    @Test
    fun itShowsTheStatusAndItsRowsAreNotButtons() = open { _, sheet ->
        val texts = Screens.texts(sheet.requireView())
        assertTrue(texts.toString(), texts.containsAll(listOf("Streaming", "Speed", "Ahead", "Download speed", "Source", "Stream")))
        assertTrue(texts.toString(), texts.none { it.contains("Not known") || it.contains("Nothing yet") })
        val rows = sheet.requireView().findViewById<ViewGroup>(R.id.stream_rows)
        assertTrue(rows.childCount > 0)
        for (i in 0 until rows.childCount) {
            val row = rows.getChildAt(i)
            assertNull("row $i has no pressed background", row.background)
            assertFalse(row.isClickable)
        }
    }

    /** Part after part, and then all of it: the sheet's top stays where it is, and only what the end adds unfolds. */
    @Test
    fun theSheetNeverHopsWhileTheSongComes() = open(streaming.copy(cachedBytes = 0)) { _, sheet ->
        frames(byHand = true)
        try {
            val id = Screens.app().graph.playbackClient.snapshot.value.current!!.videoId
            val ground = sheet.requireView().parent as View
            fun send(st: StreamStatus) = service!!.onCommand(SessionCommands.STREAM_STATUS, st.copy(mediaId = id).toBundle())
            fun top() = IntArray(2).also(ground::getLocationInWindow)[1]
            val still = top()
            for (i in 0..5) {
                send(streaming.copy(cachedBytes = 0, transferring = i % 2 == 0, aheadMs = 60_000L + i * 20_000))
                repeat(12) {
                    idle(16)
                    assertEquals("in rest $i", still, top())
                }
            }
            send(streaming.copy(phase = StreamPhase.SAVED, transferring = false, loadedToEnd = true, cachedBytes = 3_620_000, justSaved = true))
            var last = top()
            var steps = 0
            repeat(60) {
                idle(16)
                assertTrue("a hop from $last to ${top()}", abs(top() - last) <= 9 * sheet.resources.displayMetrics.density)
                if (top() != last) steps++
                last = top()
            }
            assertTrue("the new detail unfolds, in $steps steps", last < still && steps >= 6)
            val texts = Screens.texts(sheet.requireView())
            assertTrue(texts.toString(), texts.containsAll(listOf("Ready offline", "Last speed", "Download speed", "Whole song")))
        } finally {
            frames(byHand = false)
        }
    }

    /** The next songs start with the sheet open, each in its own way: it grows and shrinks evenly, and says nothing of the song before. */
    @Test
    fun theNextSongsWithTheSheetOpenMakeItMoveEvenly() = open(streaming.copy(cachedBytes = 0)) { _, sheet ->
        frames(byHand = true)
        try {
            val ground = sheet.requireView().parent as View
            val dp = sheet.resources.displayMetrics.density
            fun top() = IntArray(2).also(ground::getLocationInWindow)[1]
            // Each step a small part of the way there: nothing snaps.
            fun watch(what: String, frames: Int = 40) {
                val tops = listOf(top()) + (1..frames).map { idle(16); top() }
                val way = tops.max() - tops.min()
                val most = tops.zipWithNext { a, b -> abs(b - a) }.max()
                assertTrue("$what: $most of $way at once, $tops", most <= maxOf(4 * dp, 0.2f * way))
            }
            fun texts() = Screens.texts(sheet.requireView())
            fun next(): (StreamStatus) -> Unit {
                player.seekTo(player.current + 1, 0)
                idle(16)
                val id = Screens.app().graph.playbackClient.snapshot.value.current!!.videoId
                return { st -> service!!.onCommand(SessionCommands.STREAM_STATUS, st.copy(mediaId = id).toBundle()) }
            }
            val none = StreamStatus()
            val whole = streaming.copy(phase = StreamPhase.SAVED, throughputBps = 0, transferring = false, loadedToEnd = true, downloadedBytes = 0, cachedBytes = 3_620_000)

            // Found, loaded, streamed.
            var send = next()
            send(none.copy(phase = StreamPhase.FINDING, findingMs = 200))
            watch("finding")
            assertFalse(texts().toString(), texts().any { it.startsWith("1.1") })
            send(streaming.copy(phase = StreamPhase.BUFFERING, cachedBytes = 0, downloadedBytes = 40_000))
            watch("loading")
            send(streaming.copy(cachedBytes = 0))
            watch("streaming")
            // On the phone all along: said to stream until that is known.
            send = next()
            send(whole.copy(phase = StreamPhase.STREAMING, loadedToEnd = false, cachedBytes = 0))
            watch("not known yet", 10)
            send(whole)
            watch("on the phone")
            assertTrue(texts().toString(), texts().none { it == "Speed" || it == "Last speed" || it == "Ahead" || it == "Download speed" })
            // And one that streams again: the second row of figures comes back whole.
            send = next()
            send(streaming.copy(cachedBytes = 0))
            watch("streaming again")
            val second = sheet.requireView().findViewById<ViewGroup>(R.id.stream_tiles_second)
            val first = sheet.requireView().findViewById<ViewGroup>(R.id.stream_tiles_first)
            assertEquals(first.height, second.height)
            assertTrue(first.height > 40 * dp)
        } finally {
            frames(byHand = false)
        }
    }

    /** Animations on, and a frame only when the test asks for one. */
    private fun frames(byHand: Boolean) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, if (byHand) 1f else 0f)
        ShadowChoreographer.setPaused(byHand)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(if (byHand) 16 else 1))
    }
}
