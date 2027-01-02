package com.fahadali.onemusic.ui.shell

import android.animation.ValueAnimator
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.crossfade
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.common.GlassPlate
import com.fahadali.onemusic.ui.common.PageFrameLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingBottomLayout
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** Search coming and going on a phone: the tabs stay in view under the page until it is there, and the bars never jump. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SearchMotionTest {

    private fun screen(atBottom: Boolean = false, test: (MainActivity) -> Unit) {
        Screens.watchdog("search-motion")
        Screens.prepare()
        Screens.app().graph.settings[Keys.SEARCH_AT_BOTTOM] = atBottom
        LibraryScreens.seedSongs(nowPlaying = 1)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                test(a)
            }
        }
    }

    @After
    fun tearDown() = frames(byHand = false)

    /** Animations on, and a frame only when the test asks for one. */
    private fun frames(byHand: Boolean) {
        ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, if (byHand) 1f else 0f)
        ShadowChoreographer.setPaused(byHand)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(if (byHand) 16 else 1))
    }

    /** How far a bar's lower edge is off the screen's. */
    private fun under(a: MainActivity, id: Int): Int {
        val v = a.findViewById<View>(id)
        val at = IntArray(2)
        v.getLocationInWindow(at)
        return a.window.decorView.height - (at[1] + v.height - (v as ViewGroup).paddingBottom)
    }

    private fun keyboard(frame: PageFrameLayout, height: Int, bar: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar))
            .build()
        // As the keyboard's movement brings them, frame by frame.
        PageFrameLayout::class.java.getMethod("applyWindowInsets", WindowInsetsCompat::class.java).invoke(frame, insets)
        val root = frame.rootView
        root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, root.width, root.height)
    }

    @Test
    @Config(qualifiers = "w475dp-h750dp-port-night-420dpi")
    fun resultsStayAboveBothPillsWithTheKeyboardOnTheCoverScreen() = screen(atBottom = true) { a ->
        val frame = a.findViewById<PageFrameLayout>(R.id.shell_frame)
        val player = a.findViewById<View>(R.id.mini_player)
        val dock = a.findViewById<View>(R.id.search_dock)
        val density = a.resources.displayMetrics.density
        fun View.at() = IntArray(2).also(::getLocationInWindow)
        for (style in listOf(false, true)) {
            a.graph.settings[Keys.MINI_NOW_BAR] = style
            Screens.settle(400)
            a.findViewById<View>(R.id.search_circle).performClick()
            Screens.settle(800)
            val results = a.findViewById<View>(R.id.search_host).findViewById<View>(R.id.library_list)
            for (ime in listOf(0, 190, 365, 0)) {
                val height = (ime * density).toInt()
                keyboard(frame, height, (20 * density).toInt())
                assertEquals(player.at()[0] + player.width / 2f, dock.at()[0] + dock.width / 2f, 1f)
                assertEquals(if (style) a.resources.getDimensionPixelSize(R.dimen.now_bar_max_width) else dock.width, player.width)
                assertTrue(results.height > 0 && results.at()[1] + results.height <= player.at()[1])
                assertTrue(player.at()[1] + player.height < dock.at()[1])
                assertTrue(dock.at()[1] + dock.height <= frame.rootView.height - height)
            }
            a.onBackPressedDispatcher.onBackPressed()
            Screens.settle(800)
        }
    }

    @Test
    fun theBarsStandOnTheKeyboardAtEveryMomentOfItsMovement() = screen { a ->
        a.startSearch()
        Screens.settle(800)
        val frame = a.findViewById<PageFrameLayout>(R.id.shell_frame)
        // The gesture bar Screens.systemBars gives the phone.
        val bar = (20 * a.resources.displayMetrics.density).toInt()
        for (id in listOf(R.id.search_dock, R.id.floating_bottom)) {
            keyboard(frame, 0, bar)
            val gap = under(a, id) - bar
            for (height in (0..900 step 15) + (900 downTo 0 step 15)) {
                keyboard(frame, height, bar)
                assertEquals("keyboard at $height", maxOf(height, bar) + gap, under(a, id))
            }
        }
    }

    @Test
    fun endingSearchLeavesTheTabsAndNoPageBehind() = screen { a ->
        a.startSearch()
        Screens.settle(800)
        assertEquals(View.INVISIBLE, a.findViewById<View>(R.id.main_column).visibility)
        assertEquals(1f, a.findViewById<View>(R.id.search_host).alpha, 0f)
        a.onBackPressedDispatcher.onBackPressed()
        assertEquals("the tabs are there at once", View.VISIBLE, a.findViewById<View>(R.id.main_column).visibility)
        // And again before it is gone.
        a.startSearch()
        Screens.settle(800)
        assertTrue(a.searching)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.search_host).visibility)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(800)
        assertEquals(View.GONE, a.findViewById<View>(R.id.search_host).visibility)
        assertEquals(0f, a.findViewById<View>(R.id.floating_bottom).translationY, 0.5f)
    }

    /** What of the bars is where, one frame after the other. */
    private inner class Bars(private val a: MainActivity) {
        init {
            frames(byHand = true)
        }

        val bar: FloatingBottomLayout = a.findViewById(R.id.floating_bottom)
        val player: View = a.findViewById(R.id.mini_player)
        val dock: ViewGroup = a.findViewById(R.id.search_dock)
        val circle: View? = a.findViewById(R.id.search_circle)
        private val dp = a.resources.displayMetrics.density
        private var top = top()
        private var width = player.width
        private val plate = (0 until dock.childCount).map(dock::getChildAt).filterIsInstance<GlassPlate>().single()
        private var glassWidth = -1

        private fun left(view: View) = IntArray(2).also(view::getLocationInWindow)[0].toFloat()

        /** At rest: at its full size, with its glass under it. */
        fun stands(at: String) {
            val glass = bar.projectionView.prjBgViewList.first { it.isShown && it.width > 0 }
            assertEquals("whole, $at", 1f to 1f, bar.scaleX to bar.scaleY)
            assertEquals("its glass under it, $at", left(player), left(glass), 2f)
            assertEquals("as wide, $at", player.width.toFloat(), glass.width.toFloat(), 2f)
        }

        fun top() = IntArray(2).also(player::getLocationInWindow)[1]

        /** The next [frames]: the player's bar is there in every one, and in none of them far from where it was in the last. */
        fun watch(frames: Int, each: () -> Unit = {}) = repeat(frames) { i ->
            Screens.stepFrames(1)
            assertEquals("there in frame $i", View.VISIBLE to 1f, bar.visibility to bar.alpha)
            assertTrue("no jump in frame $i: $top to ${top()}", abs(top() - top) <= 9 * dp)
            assertTrue("nor in its width: $width to ${player.width}", abs(player.width - width) <= 10 * dp)
            val glass = bar.projectionView.prjBgViewList.first { it.isShown && it.width > 0 }
            assertEquals("its glass is as wide as what stands on it, in frame $i", player.width.toFloat(), glass.width.toFloat(), 2f)
            assertEquals("and stands under it, in frame $i", left(player), left(glass), 2f)
            top = top()
            width = player.width
            // The round button or the field, never the one over the other: two glasses and two shadows are a grey spot.
            if (circle != null) assertTrue("one of the two in frame $i", (circle.isShown && circle.alpha > 0f) != dock.isShown)
            if (dock.isShown && glassWidth >= 0) assertTrue("the field goes on from where it is in frame $i: $glassWidth to ${plate.width}", abs(plate.width - glassWidth) <= 60 * dp)
            glassWidth = if (dock.isShown) plate.width else -1
            each()
        }
    }

    @Test
    fun theMiniPlayerIsThereThroughoutAndNeverJumps() = screen(atBottom = true) { a ->
        Screens.settle(1500)
        val bars = Bars(a)
        val circle = bars.circle!!
        val rest = bars.top() to bars.player.width
        val seat = circle.x to circle.y
        repeat(2) {
            circle.performClick()
            assertTrue(a.searching)
            bars.watch(60)
            assertTrue("over the field", bars.top() + bars.player.height <= IntArray(2).also(bars.dock::getLocationInWindow)[1])
            assertEquals("as wide as the field", bars.dock.width, bars.player.width)
            a.onBackPressedDispatcher.onBackPressed()
            assertFalse(a.searching)
            bars.watch(60) {
                if (circle.alpha > 0f && circle.isShown) {
                    assertEquals("the round button is where it was", seat.first, circle.x, 1.5f)
                    assertEquals(seat.second, circle.y, 1.5f)
                }
            }
            assertFalse(bars.dock.isShown)
            assertEquals(1f, circle.alpha, 0f)
            assertEquals(rest, bars.top() to bars.player.width)
            assertFalse("the library moves its glass itself again", bars.bar.skipAnimation)
        }
    }

    /** The Now bar is as wide with the round button beside it as without: it only moves, and its glass with it (#12). */
    @Test
    fun theNowBarTakesItsGlassAlong() {
        val settings = Screens.app().graph.settings
        settings[Keys.MINI_NOW_BAR] = true
        try {
            screen(atBottom = true) { a ->
                Screens.settle(1500)
                val bars = Bars(a)
                repeat(2) {
                    bars.circle!!.performClick()
                    bars.watch(60)
                    a.onBackPressedDispatcher.onBackPressed()
                    bars.watch(60)
                }
            }
        } finally {
            settings[Keys.MINI_NOW_BAR] = false
        }
    }

    /** #12: the bar went aside in a movement, power saving turned movements off, and search brings it back: whole, and on its glass. */
    @Test
    fun theNowBarComesBackWholeWithMovementsOff() {
        val settings = Screens.app().graph.settings
        settings[Keys.MINI_NOW_BAR] = true
        try {
            screen(atBottom = true) { a ->
                Screens.settle(1500)
                val bars = Bars(a)
                // Away and back again before it is gone: the one spring ends the other.
                bars.bar.crossfade(false, View.INVISIBLE, pop = true)
                Screens.stepFrames(3)
                bars.bar.crossfade(true, View.INVISIBLE, pop = true)
                Screens.stepFrames(60)
                bars.stands("turned round")
                bars.bar.crossfade(false, View.INVISIBLE, pop = true)
                Screens.stepFrames(60)
                assertEquals(View.INVISIBLE, bars.bar.visibility)
                frames(byHand = false)
                bars.bar.crossfade(true, View.INVISIBLE, pop = true)
                Screens.settle(500)
                bars.stands("back")
                bars.circle!!.performClick()
                Screens.settle(800)
                bars.stands("searching")
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(800)
                bars.stands("after it")
            }
        } finally {
            settings[Keys.MINI_NOW_BAR] = false
        }
    }

    /** From the header's Search the field has nothing to grow out of: it rises with the bar, and goes down with it. */
    @Test
    fun withoutTheRoundButtonTheFieldRisesWithTheBar() = screen { a ->
        val bars = Bars(a)
        val rest = bars.top()
        val wide = bars.player.width
        a.startSearch()
        bars.watch(3)
        assertTrue("on its way up", bars.dock.translationY > 0f)
        bars.watch(60)
        assertEquals(0f, bars.dock.translationY, 0.5f)
        assertTrue("the bar is over it", bars.top() + bars.player.height <= IntArray(2).also(bars.dock::getLocationInWindow)[1])
        assertEquals("one width", wide to wide, bars.player.width to bars.dock.width)
        a.onBackPressedDispatcher.onBackPressed()
        bars.watch(60)
        assertFalse(bars.dock.isShown)
        assertEquals(rest, bars.top())
    }

    /** Turned round in the middle, the bar goes on from where it is. */
    @Test
    fun backInTheMiddleOfItGoesOnFromThere() = screen(atBottom = true) { a ->
        Screens.settle(1500)
        val bars = Bars(a)
        val rest = bars.top()
        bars.circle!!.performClick()
        bars.watch(6)
        a.onBackPressedDispatcher.onBackPressed()
        bars.watch(5)
        a.startSearch()
        bars.watch(5)
        a.onBackPressedDispatcher.onBackPressed()
        bars.watch(60)
        assertEquals(rest, bars.top())
        assertEquals(1f, bars.circle.alpha, 0f)
    }

    /** The shadow is that of the glass, which shrinks: the field's own, as wide as the screen, stayed behind as a grey slab. */
    @Test
    fun onlyTheGlassCastsAShadow() = screen { a ->
        val dock = a.findViewById<ViewGroup>(R.id.search_dock)
        assertEquals(0f, dock.elevation, 0f)
        val plate = (0 until dock.childCount).map(dock::getChildAt).filterIsInstance<GlassPlate>().single()
        assertTrue(plate.elevation > 0f)
    }
}
