package com.fahadali.onemusic.ui.common

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The floating pill's live blur ([FloatingGlass]): a scroll or a layout in the window opens a short window in which the pill is redrawn
 * before every frame, nothing is redrawn once it closes, a settled page sets the blur up again twice, leaving the window unhooks
 * everything, and under Now Playing the pill is left alone until the sheet folds back, when it is set up again in that same frame. The blur itself is a stand-in (Robolectric has no Samsung blur); the view tree is the real one.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = Application::class)
class FloatingGlassTest {

    private class CountingGlass : FloatingGlass.Glass {
        var redraws = 0
        var rearms = 0
        override var current = true
        override fun redraw() {
            redraws++
        }

        override fun rearm(): Boolean {
            rearms++
            return true
        }
    }

    private val pill = CountingGlass()
    private var now = 1_000L
    private lateinit var activity: Activity
    private lateinit var root: FrameLayout
    private lateinit var host: View
    private lateinit var glass: FloatingGlass

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        root = FrameLayout(activity)
        host = View(activity)
        root.addView(host)
        activity.setContentView(root)
        idle(Duration.ZERO)
        assertTrue(host.isAttachedToWindow)
        glass = FloatingGlass(host, pill) { now }
        // Attaching opens a window of its own; start from a still screen.
        now += 10_000
        pill.redraws = 0
    }

    private fun tree(): ViewTreeObserver = activity.window.decorView.viewTreeObserver

    /** What the window does before drawing a frame after a view scrolled (a list, a carousel, the pager's pages). */
    private fun scroll() {
        ViewTreeObserver::class.java.getDeclaredMethod("dispatchOnScrollChanged").apply { isAccessible = true }.invoke(tree())
    }

    private fun preDraw() {
        tree().dispatchOnPreDraw()
    }

    private fun idle(time: Duration) = shadowOf(Looper.getMainLooper()).idleFor(time)

    @Test
    fun aScrollOpensTheWindowAndThePillIsRedrawnBeforeEachFrameUntilItCloses() {
        preDraw()
        assertEquals("nothing moved: nothing redrawn", 0, pill.redraws)
        assertFalse(glass.refreshing)

        scroll()
        assertTrue(glass.refreshing)
        assertEquals("redrawn at once", 1, pill.redraws)

        now += 100
        preDraw()
        preDraw()
        assertEquals("redrawn before each frame", 3, pill.redraws)

        now += FloatingGlass.WINDOW_MS
        assertFalse(glass.refreshing)
        preDraw()
        preDraw()
        assertEquals("not redrawn once the window closed", 3, pill.redraws)
    }

    @Test
    fun everyScrollKeepsTheWindowOpen() {
        scroll()
        repeat(5) {
            now += FloatingGlass.WINDOW_MS - 50
            scroll()
            preDraw()
        }
        assertTrue(glass.refreshing)
        now += FloatingGlass.WINDOW_MS
        val before = pill.redraws
        preDraw()
        assertEquals(before, pill.redraws)
    }

    @Test
    fun aLayoutOpensTheWindowToo() {
        tree().dispatchOnGlobalLayout()
        assertEquals(1, pill.redraws)
        preDraw()
        assertEquals(2, pill.redraws)
    }

    @Test
    fun aSettledPageSetsTheBlurUpAgainTwice() {
        glass.settle()
        assertEquals("redrawn at once", 1, pill.redraws)
        idle(Duration.ofMillis(FloatingGlass.REARM_FIRST_MS - 20))
        assertEquals(0, pill.rearms)
        idle(Duration.ofMillis(40))
        assertEquals(1, pill.rearms)
        idle(Duration.ofMillis(FloatingGlass.REARM_AGAIN_MS))
        assertEquals(2, pill.rearms)
    }

    @Test
    fun comingBackIntoViewOnlyRedraws() {
        glass.wake()
        assertEquals("redrawn at once", 1, pill.redraws)
        assertTrue("and before every frame while the window slides in", glass.refreshing)
        idle(Duration.ofSeconds(2))
        assertEquals("the glass is not taken off and put on again", 0, pill.rearms)

        // Reduce transparency was turned on, or the look changed, while the app was away.
        pill.current = false
        glass.wake()
        assertEquals(1, pill.rearms)
        idle(Duration.ofSeconds(2))
        assertEquals("once", 1, pill.rearms)
    }

    @Test
    fun settlingAgainReplacesThePendingSetUps() {
        glass.settle()
        idle(Duration.ofMillis(60))
        glass.settle()
        idle(Duration.ofSeconds(2))
        assertEquals(2, pill.rearms)
    }

    @Test
    fun leavingTheWindowUnhooksEverything() {
        glass.settle()
        root.removeView(host)
        assertFalse(host.isAttachedToWindow)
        pill.redraws = 0

        scroll()
        tree().dispatchOnGlobalLayout()
        assertEquals("scroll and layout listeners removed", 0, pill.redraws)

        glass.kick()
        preDraw()
        assertEquals("pre-draw listener removed", 1, pill.redraws)

        idle(Duration.ofSeconds(2))
        assertEquals("pending set-ups dropped", 0, pill.rearms)

        // Back in a window: hooked again.
        root.addView(host)
        now += 10_000
        pill.redraws = 0
        scroll()
        assertEquals(1, pill.redraws)
    }

    @Test
    fun underNowPlayingThePillIsLeftAloneAndSetUpAgainTheMomentItFolds() {
        val heard = ArrayList<Boolean>()
        glass.onBlur = { heard += it }
        // A set-up was waiting (the screen came back) when the sheet came over the pill: it is called off.
        glass.settle()
        pill.redraws = 0
        glass.cover(true)
        assertTrue(glass.covered)
        idle(Duration.ofSeconds(2))
        assertEquals("no set-up under the sheet", 0, pill.rearms)

        // Nothing under the sheet redraws or sets up the pill: a scroll, a layout, a settled page, the screen coming back.
        scroll()
        tree().dispatchOnGlobalLayout()
        glass.settle()
        preDraw()
        idle(Duration.ofSeconds(2))
        assertEquals(0, pill.redraws)
        assertEquals(0, pill.rearms)
        assertFalse(glass.refreshing)

        // Folded back: set up again at once, in this frame, then as after any settled page.
        glass.cover(false)
        assertFalse(glass.covered)
        assertEquals("set up in the frame the sheet folded", 1, pill.rearms)
        assertEquals(listOf(true), heard)
        assertTrue(glass.refreshing)
        idle(Duration.ofSeconds(2))
        assertEquals(3, pill.rearms)
    }

    /** A page (its root as the app's) with a cover behind the pill, one further down, and a view standing on the pill. */
    private inner class Page {
        val cover = ImageView(activity)
        val below = ImageView(activity)
        val words = View(activity)
        val bar = FrameLayout(activity)
        val counted = CountingGlass()
        val glass: FloatingGlass

        init {
            val page = WholeHeightLayout(activity)
            page.addView(cover, FrameLayout.LayoutParams(200, 200))
            page.addView(below, FrameLayout.LayoutParams(200, 200).apply { topMargin = 300 })
            page.addView(bar, FrameLayout.LayoutParams(400, 100))
            bar.addView(words, FrameLayout.LayoutParams(50, 50))
            root.removeAllViews()
            root.addView(page, FrameLayout.LayoutParams(600, 800))
            glass = FloatingGlass(bar, counted) { now }
            idle(Duration.ZERO)
            root.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 600, 800)
            still()
        }

        /** Nothing has moved for a while, and the last frame is drawn (a view not drawn since it last asked does not ask again). */
        fun still() {
            now += 10_000
            preDraw()
            root.draw(Canvas(Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)))
            counted.redraws = 0
        }
    }

    @Test
    fun aCoverThatLoadsBehindTheStillPillIsSeenInItsFrame() {
        val page = Page()
        page.cover.setImageDrawable(ColorDrawable(Color.RED))
        preDraw()
        assertEquals("redrawn in the frame the cover comes in", 1, page.counted.redraws)
        preDraw()
        assertEquals("and no more after it", 1, page.counted.redraws)
    }

    @Test
    fun aCoverElsewhereAndThePillItselfDoNotRedrawIt() {
        val page = Page()
        page.below.setImageDrawable(ColorDrawable(Color.RED))
        preDraw()
        assertEquals("not behind the pill", 0, page.counted.redraws)
        page.words.invalidate()
        page.bar.invalidate()
        preDraw()
        assertEquals("the pill and what stands on it", 0, page.counted.redraws)
    }

    @Test
    fun twoGlassesDoNotKeepEachOtherGoing() {
        val page = Page()
        val other = FrameLayout(activity)
        (page.bar.parent as FrameLayout).addView(other, FrameLayout.LayoutParams(400, 100))
        other.layout(0, 0, 400, 100)
        val drawing = object : FloatingGlass.Glass {
            var redraws = 0
            override fun redraw() {
                redraws++
                other.invalidate()
            }

            override fun rearm() = true
        }
        FloatingGlass(other, drawing) { now }
        page.still()
        drawing.redraws = 0
        page.cover.invalidate()
        repeat(4) { preDraw() }
        assertEquals(1, page.counted.redraws)
        assertEquals(1, drawing.redraws)
    }

    @Test
    fun aCoverUnderNowPlayingOrAfterThePillHasGoneIsNotItsBusiness() {
        val page = Page()
        page.cover.invalidate()
        preDraw()
        assertEquals("behind it while it shows", 1, page.counted.redraws)
        page.still()
        page.glass.cover(true)
        page.cover.invalidate()
        preDraw()
        assertEquals(0, page.counted.redraws)
        page.glass.cover(false)
        idle(Duration.ofSeconds(2))
        page.still()
        (page.bar.parent as FrameLayout).removeView(page.bar)
        page.still()
        page.cover.invalidate()
        preDraw()
        assertEquals(0, page.counted.redraws)
    }
}
