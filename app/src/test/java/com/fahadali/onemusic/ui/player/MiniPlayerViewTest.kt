package com.fahadali.onemusic.ui.player

import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.motion.PlayPauseDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The mini player's view: what each state shows, which buttons work, and the track swipe. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class MiniPlayerViewTest {

    private val playing = MiniPlayerState(
        idle = false,
        title = "Blue",
        artist = "Someone",
        playing = true,
        canPrevious = true,
        canNext = true,
        durationMs = 180_000,
    )

    private class Calls : MiniPlayerView.Listener {
        val log = ArrayList<String>()
        override fun onPlayPause() { log += "playPause" }
        override fun onNext() { log += "next" }
        override fun onPrevious() { log += "previous" }
        override fun onPlayIdle() { log += "playIdle" }
        override fun onOpen() { log += "open" }
        override fun onQueue() { log += "queue" }
    }

    private fun view(roomDp: Int = 361): Pair<MiniPlayerView, Calls> {
        val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_OneMusic)
        val view = MiniPlayerView(context)
        val calls = Calls()
        view.listener = calls
        view.fit(roomDp)
        return view to calls
    }

    private fun View.fit(roomDp: Int) {
        val room = (roomDp * resources.displayMetrics.density).toInt()
        measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun View.widthDp() = Math.round(width / resources.displayMetrics.density)

    private fun MiniPlayerView.shows(id: Int) = findViewById<View>(id).visibility == View.VISIBLE

    private val MiniPlayerView.title get() = findViewById<TextView>(R.id.mini_title).text.toString()
    private val MiniPlayerView.subtitle get() = findViewById<TextView>(R.id.mini_subtitle)
    private val MiniPlayerView.play get() = findViewById<ImageButton>(R.id.mini_play)

    @Test
    fun idleSaysNothingIsPlayingAndPlaysTheTabOnlyWhenItHasSongs() {
        val (view, calls) = view()
        view.bind(MiniPlayerState())
        assertEquals("Not playing", view.title)
        assertEquals(View.GONE, view.subtitle.visibility)
        assertFalse(view.play.isEnabled)
        assertFalse(view.findViewById<View>(R.id.mini_next).isEnabled)
        assertFalse(view.findViewById<View>(R.id.mini_previous).isEnabled)
        assertFalse(view.findViewById<View>(R.id.mini_queue).isEnabled)
        for (id in listOf(R.id.mini_previous, R.id.mini_next, R.id.mini_queue)) assertTrue("still there, faded", view.shows(id))
        assertEquals(View.INVISIBLE, view.findViewById<View>(R.id.mini_progress).visibility)
        view.setIdlePlayEnabled(true)
        assertTrue(view.play.isEnabled)
        view.play.performClick()
        assertEquals(listOf("playIdle"), calls.log)
    }

    @Test
    fun nowBarKeepsTransportOnNarrowScreensAndRestoresTheStandardLayout() {
        val (view, calls) = view()
        view.bind(playing)
        view.nowBar = true
        for (width in listOf(184, 200, 262, 280, 311, 720)) {
            view.fit(width)
            assertEquals(minOf(width, 280), view.widthDp())
            assertEquals("Blue • Someone", view.title)
            assertFalse(view.shows(R.id.mini_subtitle))
            assertFalse(view.shows(R.id.mini_queue))
            assertFalse(view.shows(R.id.mini_progress))
            assertTrue(view.shows(R.id.mini_wave))
            val words = view.findViewById<View>(R.id.mini_words)
            val buttons = view.findViewById<View>(R.id.mini_transport)
            assertEquals(view.resources.getDimensionPixelSize(R.dimen.mini_player_height), view.height)
            assertTrue(buttons.height > 0 && words.bottom <= buttons.top)
            for (id in listOf(R.id.mini_previous, R.id.mini_play, R.id.mini_next)) {
                assertTrue(view.shows(id))
                val button = view.findViewById<View>(id)
                assertEquals(buttons.width / 3f, button.width.toFloat(), 1f)
                assertTrue(button.width > 0)
            }
        }
        for (id in listOf(R.id.mini_previous, R.id.mini_play, R.id.mini_next)) view.findViewById<View>(id).performClick()
        assertEquals(listOf("previous", "playPause", "next"), calls.log)
        view.bind(playing.copy(artist = "", playing = false))
        assertEquals("Blue", view.title)
        assertFalse(view.findViewById<NowBarWave>(R.id.mini_wave).running)
        view.bind(MiniPlayerState())
        assertFalse(view.shows(R.id.mini_wave))
        view.nowBar = false
        view.bind(playing)
        view.fit(361)
        assertEquals("Blue", view.title)
        assertTrue(view.shows(R.id.mini_subtitle))
        assertTrue(view.shows(R.id.mini_progress))
        assertTrue(view.shows(R.id.mini_queue))
    }

    @Test
    fun aSongShowsItsTitleArtistAndPause() {
        val (view, calls) = view()
        view.bind(playing)
        assertEquals("Blue", view.title)
        assertEquals("Someone", view.subtitle.text.toString())
        assertEquals("Pause", view.play.contentDescription)
        assertEquals("Now playing: Blue by Someone", view.contentDescription)
        assertTrue((view.play.drawable as PlayPauseDrawable).playing)
        assertTrue(view.findViewById<View>(R.id.mini_queue).isEnabled)
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.mini_progress).visibility)
        view.play.performClick()
        view.findViewById<View>(R.id.mini_next).performClick()
        view.findViewById<View>(R.id.mini_previous).performClick()
        view.findViewById<View>(R.id.mini_queue).performClick()
        assertEquals(listOf("playPause", "next", "previous", "queue"), calls.log)
        view.bind(playing.copy(playing = false))
        assertEquals("Play", view.play.contentDescription)
    }

    @Test
    fun playAndPauseAreSwappedAtOnce() {
        val (view, _) = view()
        view.bind(playing.copy(playing = false))
        view.bind(playing)
        val glyph = view.play.drawable as PlayPauseDrawable
        assertTrue(glyph.playing)
        assertFalse(glyph.turning)
    }

    @Test
    fun aSongThatIsSlowToLoadHasTheSpinnerOverItsCoverAndPlayStaysAButton() {
        val (view, calls) = view()
        val spinner = view.findViewById<View>(R.id.mini_spinner)
        view.bind(playing.copy(buffering = true))
        assertEquals("a quick start never shows it", View.GONE, spinner.visibility)
        assertEquals("Pause", view.play.contentDescription)
        assertEquals("Loading", view.play.stateDescription)
        shadowOf(Looper.getMainLooper()).idleFor(MiniPlayerView.SLOW_MS + 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(View.VISIBLE, spinner.visibility)
        assertEquals("on the cover", view.cover, spinner.parent)
        view.play.performClick()
        assertEquals(listOf("playPause"), calls.log)
        view.bind(playing)
        assertEquals(View.GONE, spinner.visibility)
    }

    @Test
    fun itTakesAPhonesWidthAndIsAlwaysTheSameOnALargeScreen() {
        val (view, _) = view()
        view.bind(playing)
        assertEquals(361, view.widthDp())
        view.fit(410)
        assertEquals(410, view.widthDp())
        view.fit(416)
        assertEquals(370, view.widthDp())
        view.fit(690)
        assertEquals(370, view.widthDp())
        view.bind(MiniPlayerState())
        view.fit(361)
        assertEquals("with nothing playing too", 361, view.widthDp())
    }

    @Test
    fun aPhoneHasAllFourButtonsAndAShortTitleRoomTakesPreviousFirst() {
        val (view, _) = view()
        view.bind(playing)
        for (id in listOf(R.id.mini_previous, R.id.mini_play, R.id.mini_next, R.id.mini_queue)) assertTrue(view.shows(id))
        assertTrue("the title has room", view.findViewById<View>(R.id.mini_words).widthDp() >= 100)
        view.fit(260)
        assertFalse(view.shows(R.id.mini_previous))
        assertTrue(view.shows(R.id.mini_queue))
        view.fit(220)
        assertFalse(view.shows(R.id.mini_queue))
        assertTrue(view.shows(R.id.mini_next))
        view.fit(361)
        assertTrue("and gives it back", view.shows(R.id.mini_previous) && view.shows(R.id.mini_queue))
    }

    @Test
    fun theArtistHasTheTitlesColour() {
        val (view, _) = view()
        view.bind(playing)
        view.setSongTint(BarTint.Palette(fill = 0xFF402020.toInt(), text = 0xFFFAFAFA.toInt(), icon = 0xFFFAFAFA.toInt(), accent = 0xFFFF8080.toInt()), animate = false)
        assertEquals(0xFFFAFAFA.toInt(), view.findViewById<TextView>(R.id.mini_title).currentTextColor)
        assertEquals(0xFFFAFAFA.toInt(), view.subtitle.currentTextColor)
    }

    @Test
    fun anErrorTakesTheArtistLine() {
        val (view, _) = view()
        view.bind(playing.copy(error = true))
        assertEquals("Can't play this song", view.subtitle.text.toString())
    }

    private fun drag(view: View, fromX: Float, toX: Float, y: Float = 30f) {
        val start = SystemClock.uptimeMillis()
        val steps = 10
        fun event(action: Int, x: Float, t: Long) = MotionEvent.obtain(start, start + t, action, x, y, 0).also {
            view.dispatchTouchEvent(it)
            it.recycle()
        }
        event(MotionEvent.ACTION_DOWN, fromX, 0)
        for (i in 1..steps) event(MotionEvent.ACTION_MOVE, fromX + (toX - fromX) * i / steps, i * 16L)
        event(MotionEvent.ACTION_UP, toX, (steps + 1) * 16L)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun aSwipeLeftPlaysTheNextSongAndRightThePrevious() {
        val (view, calls) = view()
        view.bind(playing)
        val d = view.resources.displayMetrics.density
        drag(view, 300 * d, 200 * d)
        drag(view, 100 * d, 200 * d)
        assertEquals(listOf("next", "previous"), calls.log)
    }

    @Test
    fun aShortSwipeDoesNothing() {
        val (view, calls) = view()
        view.bind(playing)
        val d = view.resources.displayMetrics.density
        drag(view, 300 * d, 240 * d)
        assertTrue(calls.log.isEmpty())
    }

    @Test
    fun idleSwipesDoNothing() {
        val (view, calls) = view()
        view.bind(MiniPlayerState())
        val d = view.resources.displayMetrics.density
        drag(view, 300 * d, 100 * d)
        assertTrue(calls.log.isEmpty())
    }

    @Test
    fun aSlowStartShowsTheStatusOverTheArtistThenGivesItBack() {
        val (view, _) = view()
        view.bind(playing)
        val status = view.findViewById<View>(R.id.mini_status)
        val buffering = StreamStatus(phase = StreamPhase.BUFFERING, mediaId = "a", throughputBps = 840_000)
        view.setStream(buffering)
        assertEquals("a quick start never shows it", 0f, status.alpha)
        shadowOf(Looper.getMainLooper()).idleFor(MiniPlayerView.SLOW_MS + 50, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(1f, status.alpha)
        assertEquals(0f, view.subtitle.alpha)
        view.setStream(buffering.copy(phase = StreamPhase.STREAMING))
        assertEquals(0f, status.alpha)
        assertEquals(1f, view.subtitle.alpha)
    }

    @Test
    fun `a light runs round the edge for a new song, where it is wanted`() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().visible().get()
        val view = MiniPlayerView(ContextThemeWrapper(a, R.style.Theme_OneMusic))
        a.setContentView(view)
        Screens.settle(100)
        view.bind(playing)
        view.bind(playing.copy(title = "Green"))
        assertEquals("off as it comes", 0L, view.lightUntil)
        view.lightOn = true
        view.bind(playing.copy(title = "Red"))
        assertTrue(view.lightUntil > SystemClock.uptimeMillis())
        view.lightOn = false
        assertEquals(0L, view.lightUntil)
    }

    @Test
    fun `a song that loads quickly has its whole round, one that hangs does not keep the light`() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().visible().get()
        val view = MiniPlayerView(ContextThemeWrapper(a, R.style.Theme_OneMusic))
        a.setContentView(view)
        view.lightOn = true
        view.bind(playing)
        val begun = SystemClock.uptimeMillis()
        view.bind(playing.copy(title = "Green", buffering = true))
        assertTrue("it hangs", view.lightUntil - begun in 5_000L..15_000L)
        view.bind(playing.copy(title = "Green"))
        val round = com.fahadali.onemusic.ui.common.RunningLight.ROUND_MS
        assertTrue("the whole round", view.lightUntil - begun in round..round + 1_000L)
    }
}
