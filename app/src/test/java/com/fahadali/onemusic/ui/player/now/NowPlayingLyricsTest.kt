package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import android.graphics.RectF
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.player.lyrics.FakeLyrics
import com.fahadali.onemusic.ui.shell.MainActivity
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/**
 * Lyrics in Now Playing: the sheet opens on the cover and the crossfade to the lyrics runs only once it has landed; lyrics stay
 * through a rotation, end when the sheet folds away and come back the next time if they were left open; with the controls slid away (full screen) any sheet motion gives them back
 * to the panel first. Time passes on the app's clock only ([pass]).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class NowPlayingLyricsTest {

    /** [queueBeside]: a large screen's queue is left open beside the player. */
    private fun launch(queueBeside: Boolean = false, test: (ActivityScenario<MainActivity>) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1)
        Screens.app().graph.device[DeviceKeys.QUEUE_BESIDE] = queueBeside
        FakeLyrics(Screens.app().graph).install()
        // Animations on: the crossfade and the slide are what is looked at.
        animations(1f)
        try {
            ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
                sc.onActivity { a ->
                    Screens.systemBars(a)
                    Screens.settleUntil { !a.findViewById<MiniPlayerView>(R.id.mini_player).state.idle }
                    pass(300)
                }
                test(sc)
            }
        } finally {
            animations(0f)
        }
    }

    private fun animations(scale: Float) {
        android.provider.Settings.Global.putFloat(Screens.app().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, scale)
    }

    /** [ms] of the app's clock, a frame at a time. */
    private fun pass(ms: Long) = repeat(((ms + 15) / 16).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    private val MainActivity.lyrics get() = panel.page.lyrics
    private val MainActivity.artBox: View get() = panel.page.artBox
    private val MainActivity.controls: View get() = panel.sheet.findViewById(R.id.np_controls)

    /** The cover small in the row over the lyrics, all of it there. */
    private val MainActivity.cornered: Boolean get() = artBox.scaleX < 0.3f && artBox.translationY < 0f && artBox.alpha == 1f
    private val MainActivity.inPlace: Boolean get() = artBox.scaleX > 0.9f && artBox.translationX == 0f && artBox.translationY == 0f && artBox.alpha == 1f

    private fun tap(view: View) {
        val at = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, view.width * 0.8f, view.height / 2f, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            if (action == MotionEvent.ACTION_DOWN) pass(32)
        }
    }

    /** A tap where the big cover is, [across] of its page, found by whatever lies there now. */
    private fun MainActivity.tapSlot(across: Float) {
        val slot = panel.sheet.findViewById<View>(R.id.np_art_slot)
        val page = panel.sheet.findViewById<View>(R.id.np_column)
        val at = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, SystemClock.uptimeMillis(), action, slot.left + slot.width * across, slot.top + slot.height / 2f, 0)
            page.dispatchTouchEvent(event)
            event.recycle()
            if (action == MotionEvent.ACTION_DOWN) pass(32)
        }
    }

    private fun MainActivity.openAndLand() {
        panel.expand(animate = true)
        pass(1500)
        assertTrue("landed", panel.motion.expanded)
    }

    @Test
    fun theLyricsHaveAMenuOfTheirOwnBehindOneItem() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.panel.sheet.findViewById<View>(R.id.np_lyrics).performClick()
            pass(500)
            val more = a.panel.sheet.findViewById<View>(R.id.np_more)
            fun shown(only: NowPlayingMenu.Group? = null) = com.fahadali.onemusic.ui.oneui95.PopupMenu(a, more).menu.also {
                a.menuInflater.inflate(R.menu.now_playing, it)
                a.panel.page.menu.fill(it, LibraryScreens.songs()[1], only)
            }.let { menu -> (0 until menu.size()).map(menu::getItem).filter { it.isVisible }.map { it.itemId } }
            assertTrue(R.id.np_menu_lyrics in shown())
            assertFalse(R.id.np_menu_lyrics_timing in shown())
            val own = shown(NowPlayingMenu.Group.LYRICS)
            assertTrue("$own", own.containsAll(listOf(R.id.np_menu_lyrics_timing, R.id.np_menu_lyrics_source, R.id.np_menu_lyrics_translate)))
            assertTrue("nothing else in it", NowPlayingMenu.Group.LYRICS.items.containsAll(own))

            more.performClick()
            pass(500)
            val first = shadowOf(Screens.app()).latestPopupWindow
            val list = first.contentView.listIn()!!
            val at = shown().indexOf(R.id.np_menu_lyrics)
            list.performItemClick(list.getChildAt(at), at, list.adapter.getItemId(at))
            pass(700)
            val second = shadowOf(Screens.app()).latestPopupWindow
            assertTrue("a popup of its own in the menu's place", second !== first && second.isShowing && !first.isShowing)
            assertEquals(own.size, second.contentView.listIn()!!.adapter.count)
            second.dismiss()
        }
    }

    private fun View.listIn(): android.widget.ListView? =
        this as? android.widget.ListView ?: (this as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { g.getChildAt(it).listIn() } }

    @Test
    fun theLyricsButtonSendsTheCoverToItsCornerAndBack() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            assertTrue(a.panel.sheet.findViewById<View>(R.id.np_lyrics).performClick())
            pass(500)
            assertTrue(a.lyrics.on)
            assertTrue("the cover is in its corner", a.cornered)
            assertEquals(1f, a.lyrics.view!!.alpha)
            assertTrue("the lyrics run while they show", a.lyrics.view!!.shown)
            assertTrue("the button reads as on", a.panel.sheet.findViewById<View>(R.id.np_lyrics).isSelected)
            assertEquals("the cover keeps its box and place", View.VISIBLE, a.artBox.visibility)

            a.panel.sheet.findViewById<View>(R.id.np_lyrics).performClick()
            pass(500)
            assertFalse(a.lyrics.on)
            assertTrue("the cover has its place", a.inPlace)
            assertFalse(a.lyrics.view!!.shown)
        }
    }

    @Test
    fun theSheetOpensOnTheCoverWhichMovesOnlyOnceLanded() = launch { sc ->
        sc.onActivity { a ->
            // Opened and folded once, so the sheet has its size and the next open moves.
            a.openAndLand()
            a.panel.collapse(animate = true)
            pass(1500)
            assertTrue(a.panel.motion.collapsed)
            // Asked for while the player is folded: nothing changes until the sheet is up and still.
            a.lyrics.toggle()
            assertTrue(a.lyrics.on)
            a.panel.expand(animate = true)
            var sawMotion = false
            repeat(200) {
                if (a.panel.motion.expanded) return@repeat
                if (a.panel.motion.moving) {
                    sawMotion = true
                    assertEquals("the cover flies, at full strength, while the sheet moves", 1f, a.artBox.alpha)
                    assertFalse("no lyrics frames during the motion", a.lyrics.view!!.shown)
                }
                pass(16)
            }
            assertTrue(sawMotion)
            assertTrue(a.panel.motion.expanded)
            pass(500)
            assertTrue("the cover is in its corner", a.cornered)
            assertEquals(1f, a.lyrics.view!!.alpha)
        }
    }

    @Test
    fun lyricsLeftOpenComeBackOnceThePlayerIsOpenAgain() = launch { sc ->
        sc.onActivity { a ->
            // Lines that play ask for a frame on every frame: one for each 16 ms, as on a screen, or the test never gets on.
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            FakeLyrics(a.graph).apply { answers[LyricsSource.offered.first()] = listOf(LyricLine(0, "One line"), LyricLine(5_000, "And another")) }.install()
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            assertTrue("the cover is in its corner", a.cornered)
            a.panel.collapse(animate = true)
            pass(1500)
            assertTrue(a.panel.motion.collapsed)
            assertFalse("lyrics mode ends with the fold", a.lyrics.on)
            a.openAndLand()
            pass(500)
            assertTrue(a.lyrics.on)
            assertTrue("the cover is in its corner", a.cornered)
            assertEquals(1f, a.lyrics.view!!.alpha)

            // Put away with the button, they stay away.
            a.lyrics.toggle()
            pass(500)
            a.panel.collapse(animate = true)
            pass(1500)
            a.openAndLand()
            pass(500)
            assertFalse(a.lyrics.on)
            assertTrue("the cover has its place", a.inPlace)
            assertEquals(0f, a.lyrics.view!!.alpha)
            assertFalse(a.panel.sheet.findViewById<View>(R.id.np_lyrics).isSelected)
        }
    }

    @Test
    fun aSongWithoutLyricsKeepsItsCoverThoughTheyWereLeftOpen() = launch { sc ->
        sc.onActivity { a ->
            a.graph.device[DeviceKeys.LYRICS_OPEN] = true
            a.openAndLand()
            pass(1000)
            assertFalse(a.lyrics.on)
            assertTrue("the cover has its place", a.inPlace)
            assertTrue("still wanted the next time", a.graph.device[DeviceKeys.LYRICS_OPEN])
            a.panel.sheet.findViewById<View>(R.id.np_queue).performClick()
            pass(500)
            assertFalse("the queue was chosen in their place", a.graph.device[DeviceKeys.LYRICS_OPEN])
        }
    }

    @Test
    fun lyricsStayThroughARotation() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
        }
        sc.recreate()
        sc.onActivity { a ->
            pass(800)
            assertTrue("still open", a.panel.motion.expanded)
            assertTrue("lyrics kept", a.lyrics.on)
            assertTrue("the cover is in its corner", a.cornered)
            assertNotNull(a.lyrics.view)
            assertEquals(1f, a.lyrics.view!!.alpha)
        }
    }

    @Test
    fun hiddenControlsAreHandedBackBeforeTheSheetMoves() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            // Reading on: the controls slide away, nothing is laid out again.
            a.lyrics.view!!.listener!!.onControlsWanted(false)
            pass(500)
            assertTrue(a.lyrics.controlsHidden)
            assertEquals(0f, a.controls.alpha)
            assertEquals(a.controls.height.toFloat(), a.controls.translationY)
            val clip = a.lyrics.view!!.clipBounds!!
            assertEquals("the lyrics reach the bottom", a.lyrics.view!!.height, clip.bottom)

            // The sheet starts to close: the controls are the panel's again (they fade with the page), never left hidden.
            a.panel.collapse(animate = true)
            pass(16)
            assertFalse(a.lyrics.controlsHidden)
            pass(1500)
            a.openAndLand()
            assertEquals(1f, a.controls.alpha)
            assertEquals(0f, a.controls.translationY)
        }
    }

    @Test
    fun aPauseBringsTheControlsBack() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            a.lyrics.view!!.listener!!.onControlsWanted(false)
            pass(500)
            assertTrue(a.lyrics.controlsHidden)
            a.lyrics.setReading(com.fahadali.onemusic.engine.playback.client.PositionReading(positionMs = 1_000, playing = false))
            pass(500)
            assertFalse(a.lyrics.controlsHidden)
            assertEquals(1f, a.controls.alpha)
            assertEquals(0f, a.controls.translationY)
        }
    }

    @Test
    fun theMoreMenuOffersTheLyricsSheetsOnlyWithLyricsOn() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            assertFalse(a.lyrics.menuShown)
            a.lyrics.toggle()
            assertTrue(a.lyrics.menuShown)
        }
    }

    @Test
    fun aTapOnTheCoverOpensTheLyricsAndOneOnTheSmallCoverBringsItBack() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.tapSlot(0.5f)
            assertTrue("at once: a second tap is not waited for", a.lyrics.on)
            pass(48)
            assertTrue("and seen to move in the first frames: ${a.artBox.scaleX}", a.artBox.scaleX < 0.9f)
            pass(500)
            assertTrue(a.cornered)
            val head = a.panel.sheet.findViewById<View>(R.id.np_head)
            val info = a.panel.sheet.findViewById<View>(R.id.np_info)
            assertEquals("the song's name is beside it", 1f, head.alpha)
            assertEquals("and no longer over the seek bar", View.INVISIBLE, info.visibility)
            val density = a.resources.displayMetrics.density
            val actions = drawn(a.panel.sheet.findViewById(R.id.np_options))
            val seek = drawn(a.panel.sheet.findViewById(R.id.np_seek)).top
            assertEquals("gap between actions and seek bar", 4 * density, seek - actions.bottom, 1.5f)
            val lyrics = a.lyrics.view!!
            assertEquals("lyrics end above the action row's lower edge", actions.bottom - 42 * density, drawn(lyrics).top + lyrics.clipBounds!!.bottom, 1.5f)

            tap(a.artBox)
            assertFalse("and back at once", a.lyrics.on)
            pass(500)
            assertTrue(a.inPlace)
            assertEquals(View.VISIBLE, info.visibility)
            assertEquals(View.INVISIBLE, head.visibility)
        }
    }

    @Test
    fun twoTapsMoveTheSongAndBringTheCoverBack() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            val slot = a.panel.sheet.findViewById<ViewGroup>(R.id.np_art_slot)
            // One frame for each 16 ms: the time between two taps counts.
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            fun said() = (0 until slot.childCount).map(slot::getChildAt).filterIsInstance<TextView>().single().text.toString()
            a.tapSlot(0.8f)
            pass(160)
            assertTrue("the cover is under way: ${a.artBox.scaleX}", a.artBox.scaleX < 0.6f)
            a.tapSlot(0.8f)
            assertFalse(a.lyrics.on)
            assertEquals(a.getString(R.string.cover_jump_on, 10), said())
            // One more is ten seconds more, quick as it is.
            pass(64)
            a.tapSlot(0.8f)
            assertEquals(a.getString(R.string.cover_jump_on, 20), said())
            pass(600)
            assertFalse(a.lyrics.on)
            assertFalse("nor are the lyrics what the player opens on next", a.graph.device[DeviceKeys.LYRICS_OPEN])
            assertTrue(a.inPlace)
            // Later it is a tap again.
            pass(1200)
            a.tapSlot(0.5f)
            assertTrue(a.lyrics.on)
        }
    }

    @Test
    fun theCoverAndTheButtonsThatMoveItTick() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            val slot = a.panel.sheet.findViewById<View>(R.id.np_art_slot)
            a.tapSlot(0.5f)
            assertEquals(HapticFeedbackConstants.CLOCK_TICK, shadowOf(slot).lastHapticFeedbackPerformed())
            pass(500)
            for (id in listOf(R.id.np_head, R.id.np_lyrics, R.id.np_queue)) {
                val view = a.panel.sheet.findViewById<View>(id)
                view.performClick()
                assertEquals(HapticFeedbackConstants.CLOCK_TICK, shadowOf(view).lastHapticFeedbackPerformed())
                pass(500)
            }
        }
    }

    @Test
    fun betweenTheLyricsAndTheQueueNoCoverComesThrough() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            val button = a.panel.sheet.findViewById<View>(R.id.np_queue)
            button.performClick()
            repeat(30) {
                pass(16)
                assertEquals("frame $it", 0f, a.artBox.alpha)
            }
            assertFalse(a.lyrics.on)
            // And back: it is in its corner as it comes into sight.
            a.panel.sheet.findViewById<View>(R.id.np_lyrics).performClick()
            repeat(30) {
                pass(16)
                assertTrue("frame $it", a.artBox.scaleX < 0.3f)
            }
            assertTrue(a.cornered)
            tap(a.artBox)
            pass(500)
            assertTrue(a.inPlace)
        }
    }

    @Test
    fun closedWithTheLyricsOnTheCoverFliesFromItsCorner() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            // One frame for each 16 ms from here: the way down is looked at.
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            a.panel.collapse(animate = true)
            var seen = 0
            while (!a.panel.motion.collapsed && seen < 200) {
                assertTrue("it does not grow back on the way (frame $seen)", a.artBox.scaleX < 0.3f)
                pass(16)
                seen++
            }
            assertTrue("the way down was seen", seen > 3)
            pass(1500)
            assertTrue(a.panel.motion.collapsed)
            assertTrue("and has its place again for the next open", a.inPlace)
        }
    }

    /** Where [view] is drawn on the screen, its own size and place included. */
    private fun drawn(view: View): RectF = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()).also { r ->
        var v: View? = view
        while (v != null) {
            v.matrix.mapRect(r)
            r.offset(v.left.toFloat(), v.top.toFloat())
            v = v.parent as? View
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = Screens.UNFOLDED)
    fun unfoldedTheCornerIsOverTheTitleAlsoWhenThePageIsMadeAgain() = launch { sc ->
        fun check(a: MainActivity) {
            val cover = drawn(a.artBox)
            val title = drawn(a.panel.sheet.findViewById(R.id.np_info))
            assertEquals(1f, a.artBox.alpha)
            assertEquals("over the middle of the title", title.centerX(), cover.centerX(), 1.5f)
            assertTrue("and over it", cover.bottom <= title.top)
            if (System.getProperty("screens.out") != null) Screens.shot(a, "unfolded-lyrics-cover")
            assertEquals("which stays", 1f, a.panel.sheet.findViewById<View>(R.id.np_info).alpha)
        }
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            check(a)
        }
        sc.recreate()
        sc.onActivity { a ->
            pass(800)
            assertTrue(a.lyrics.on)
            check(a)
            tap(a.artBox)
            pass(500)
            assertTrue(a.inPlace)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = Screens.UNFOLDED)
    fun unfoldedTheLyricsStandOverTheControlsBesideTheQueue() = launch(queueBeside = true) { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            val rows = a.panel.sheet.findViewById<View>(R.id.np_queue_slot)
            val button = a.panel.sheet.findViewById<View>(R.id.np_queue)
            assertTrue("the queue is open from the start", button.isSelected && drawn(rows).left >= 0f)
            a.lyrics.toggle()
            pass(500)
            assertTrue("both are up", a.lyrics.on && button.isSelected)
            assertTrue(a.cornered)
            assertTrue(drawn(a.lyrics.view!!).left >= drawn(rows).right - 1f)
            // The queue goes: the lyrics take the cover's side, the title comes back.
            button.performClick()
            pass(700)
            assertTrue(a.lyrics.on)
            assertEquals(1f, a.lyrics.view!!.alpha)
            assertTrue("the queue is off the page", drawn(rows).right <= 0f)
            assertTrue(drawn(a.lyrics.view!!).left < 1f)
            assertEquals(1f, a.panel.sheet.findViewById<View>(R.id.np_info).alpha)
            assertFalse("and stays away the next time", a.graph.device[DeviceKeys.QUEUE_BESIDE])
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w852dp-h393dp-land-xxhdpi")
    fun aPhoneOnItsSideHasNoCornerSoTheCoverFades() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            a.lyrics.toggle()
            pass(500)
            assertEquals(0f, a.artBox.alpha)
            tap(a.artBox)
            pass(300)
            assertTrue("it lies under them, but is not there to tap", a.lyrics.on)
            // To the queue: it does not come through on the way.
            a.panel.sheet.findViewById<View>(R.id.np_queue).performClick()
            repeat(30) {
                pass(16)
                assertTrue("frame $it", a.artBox.alpha < 0.05f)
            }
            a.panel.sheet.findViewById<View>(R.id.np_queue).performClick()
            pass(500)
            assertEquals(1f, a.artBox.alpha)
        }
    }

    @Test
    fun noSwipeToAnotherSongWhileTheCoverIsSmall() = launch { sc ->
        sc.onActivity { a ->
            a.openAndLand()
            val cover = drawn(a.artBox)
            val y = cover.centerY()
            assertTrue(a.panel.page.canSwipe(cover.centerX(), y))
            assertFalse("nor under it", a.panel.page.canSwipe(cover.centerX(), drawn(a.controls).centerY()))
            a.lyrics.toggle()
            pass(500)
            assertFalse(a.panel.page.canSwipe(cover.centerX(), y))
        }
    }
}
