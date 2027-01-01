package com.fahadali.onemusic.ui.shell

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Search as a round button beside the mini player ([Keys.SEARCH_AT_BOTTOM]), switched while the screen is there. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SearchCircleTest {

    private val settings get() = Screens.app().graph.settings

    private fun onMain(check: (MainActivity) -> Unit) {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = 1)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1500)
                check(a)
            }
        }
    }

    private fun View.at(): IntArray = IntArray(2).also(::getLocationInWindow)

    @Test
    @Config(qualifiers = "w475dp-h750dp-port-night-420dpi")
    fun bottomSearchOnWideCover() = checkNowBarSearch()

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun bottomSearchOnInnerScreen() = checkNowBarSearch()

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xxhdpi")
    fun bottomSearchOnNarrowPhone() = checkNowBarSearch()

    @Test
    fun bottomSearchOnPhone() = checkNowBarSearch()

    private fun checkNowBarSearch() = onMain { a ->
        settings[Keys.SEARCH_AT_BOTTOM] = true
        val player = a.findViewById<View>(R.id.mini_player)
        val dock = a.findViewById<View>(R.id.search_dock)
        for (nowBar in listOf(true, false)) {
            settings[Keys.MINI_NOW_BAR] = nowBar
            Screens.settle(700)
            val fab = a.findViewById<View>(R.id.search_circle)
            val compactWidth = a.resources.getDimensionPixelSize(R.dimen.now_bar_max_width)
            fun aligned() {
                if (nowBar) {
                    val floating = a.findViewById<View>(R.id.floating_bottom)
                    val room = floating.width - floating.paddingLeft - floating.paddingRight
                    assertEquals(minOf(room, compactWidth), player.width)
                }
                assertTrue(fab.isShown)
                assertTrue(fab.at()[0] > player.at()[0] + player.width)
                assertTrue(fab.at()[0] + fab.width <= a.window.decorView.width)
                assertEquals(fab.height, player.height)
                assertEquals(fab.at()[1], player.at()[1])
            }
            aligned()
            if (nowBar && System.getProperty("screens.out") != null) Screens.shot(a, "now-bar-search-button")
            fab.performClick()
            Screens.settle(800)
            assertTrue(a.searching && dock.isShown)
            assertEquals(player.at()[0] + player.width / 2f, dock.at()[0] + dock.width / 2f, 1f)
            assertEquals(if (nowBar) compactWidth else dock.width, player.width)
            if (nowBar) assertTrue(dock.width > player.width)
            assertTrue(player.at()[1] + player.height < dock.at()[1])
            val results = a.findViewById<View>(R.id.search_host).findViewById<View>(R.id.library_list)
            assertTrue(results.height > 0 && results.at()[1] + results.height <= player.at()[1])
            if (nowBar && System.getProperty("screens.out") != null) Screens.shot(a, "now-bar-search-expanded")
            a.onBackPressedDispatcher.onBackPressed()
            Screens.settle(800)
            aligned()
        }
        settings[Keys.MINI_NOW_BAR] = true
        settings[Keys.SEARCH_AT_BOTTOM] = false
        Screens.settle(700)
        assertEquals(a.resources.getDimensionPixelSize(R.dimen.now_bar_max_width), player.width)
        if (a.findViewById<View?>(R.id.side_menu) == null) {
            a.startSearch()
            Screens.settle(800)
            assertEquals(a.resources.getDimensionPixelSize(R.dimen.now_bar_max_width), player.width)
            assertEquals(player.at()[0] + player.width / 2f, dock.at()[0] + dock.width / 2f, 1f)
            a.onBackPressedDispatcher.onBackPressed()
            Screens.settle(800)
            assertEquals(a.resources.getDimensionPixelSize(R.dimen.now_bar_max_width), player.width)
        }
    }

    @Test
    fun `it takes the place of the header's and of the queue button, and gives it back`() = onMain { a ->
        val bar = a.findViewById<ViewGroup>(R.id.floating_bottom)
        val player = a.findViewById<View>(R.id.mini_player)
        val header = a.findViewById<View>(R.id.header_search)
        val queue = a.findViewById<View>(R.id.mini_queue)
        assertNull("off by default", a.findViewById<View>(R.id.search_circle))
        assertTrue(header.isVisible && queue.isVisible)
        val wide = player.width

        settings[Keys.SEARCH_AT_BOTTOM] = true
        Screens.settle(1500)
        val circle = a.findViewById<View>(R.id.search_circle)
        assertTrue(circle.isShown)
        assertFalse(header.isVisible || queue.isVisible)
        assertEquals("round, as high as the bar", player.height to player.height, circle.width to circle.height)
        assertEquals("beside it", player.at()[0] + player.width + (8 * a.resources.displayMetrics.density).toInt(), circle.at()[0])
        assertEquals("level with it", player.at()[1], circle.at()[1])
        assertEquals("its end where the bar's was", wide, circle.at()[0] + circle.width - player.at()[0])

        settings[Keys.SEARCH_AT_BOTTOM] = false
        Screens.settle(1500)
        assertFalse(circle.isShown)
        assertTrue(header.isVisible && queue.isVisible)
        assertEquals("the bar has its room back", wide, player.width)
        assertEquals(bar.paddingStart, bar.paddingEnd)
    }

    @Test
    fun `a tap opens search, and it is gone until search ends`() = onMain { a ->
        settings[Keys.SEARCH_AT_BOTTOM] = true
        Screens.settle(1500)
        val circle = a.findViewById<View>(R.id.search_circle)
        circle.performClick()
        Screens.settle(1500)
        assertTrue(a.searching)
        assertFalse(circle.isShown)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(1500)
        assertFalse(a.searching)
        assertTrue(circle.isShown)
    }

    @Test
    @Config(qualifiers = "w802dp-h890dp-port-450dpi")
    fun `unfolded it stands beside the bar too, and its field comes up at the bottom`() = onMain { a ->
        val toolbar = a.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.shell_frame).toolbar
        fun inToolbar() = toolbar.menu.findItem(R.id.action_search).isVisible
        val queue = a.findViewById<View>(R.id.mini_queue)
        val dock = a.findViewById<com.fahadali.onemusic.ui.search.SearchDock>(R.id.search_dock)
        assertTrue(inToolbar())

        settings[Keys.SEARCH_AT_BOTTOM] = true
        Screens.settle(1500)
        val circle = a.findViewById<View>(R.id.search_circle)
        assertTrue(circle.isShown)
        assertFalse("one Search, not two", inToolbar())
        assertTrue("there is room for the queue here", queue.isVisible)
        assertEquals("level with the bar", a.findViewById<View>(R.id.mini_player).at()[1], circle.at()[1])

        circle.performClick()
        Screens.settle(1500)
        assertTrue(a.searching && dock.isOpen)
        assertFalse(circle.isShown)
        assertEquals("as wide as the bar", a.findViewById<View>(R.id.mini_player).width, dock.width)
        assertTrue("the side menu waits", a.findViewById<SideMenu>(R.id.side_menu).locked)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(1500)
        assertFalse(a.searching || a.findViewById<SideMenu>(R.id.side_menu).locked)
        assertTrue("the toolbar is back", toolbar.isShown)
        assertTrue(circle.isShown)

        settings[Keys.SEARCH_AT_BOTTOM] = false
        Screens.settle(1500)
        assertTrue(inToolbar())
        a.startSearch()
        Screens.settle(1500)
        assertTrue("the toolbar has the field again", a.searching && !dock.isOpen)
    }
}
