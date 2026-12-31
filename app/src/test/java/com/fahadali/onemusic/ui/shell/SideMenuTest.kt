package com.fahadali.onemusic.ui.shell

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import com.google.android.material.R as MaterialR

/**
 * The side menu of large screens: a row for every tab that shows, icons only while it is closed, over the page while it is open, and
 * closed again by a touch beside it, Back, or choosing a tab. In a very wide window it stands open beside the page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w802dp-h890dp-port-450dpi")
class SideMenuTest {

    private fun launch(hidden: List<String> = emptyList(), seed: () -> Unit = {}, check: (MainActivity) -> Unit) {
        Screens.watchdog("side-menu")
        Screens.prepare()
        OnlineFakes.install()
        seed()
        val settings = Screens.app().graph.settings
        settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        settings[Keys.HIDDEN_TABS] = hidden
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(800)
                check(a)
            }
        }
    }

    private val MainActivity.pane get() = findViewById<ResponsivePaneLayout>(R.id.side_pane)
    private val MainActivity.menu get() = findViewById<SideMenu>(R.id.side_menu)
    private val MainActivity.drawer get() = findViewById<View>(MaterialR.id.responsive_pane_drawer)
    private val MainActivity.page get() = findViewById<View>(R.id.shell_frame)
    private fun MainActivity.dp(v: Float) = v * resources.displayMetrics.density
    private fun View.windowTop() = IntArray(2).also(::getLocationInWindow)[1]

    /** The names stay away for the first tenth of the way. */
    @Test
    fun theNamesComeInAfterTheMenu() = launch { a ->
        for ((open, alpha) in listOf(0f to 0f, 0.1f to 0f, 0.55f to 0.5f, 1f to 1f)) {
            a.menu.openness = open
            assertEquals("at $open", alpha, a.menu.words(MainTab.ALBUMS).alpha, 0.01f)
        }
    }

    private fun SideMenu.words(tab: MainTab) = (rowOf(tab) as ViewGroup).descendants.filterIsInstance<TextView>().first()

    private fun MainActivity.open() {
        menu.button.performClick()
        Screens.settle(900)
        assertTrue("open", pane.isOpen())
    }

    private fun MainActivity.touch(x: Float, y: Float, toX: Float = x) {
        val at = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, after: Long) = MotionEvent.obtain(at, at + after, action, x, y, 0).let { window.decorView.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, x, 0)
        if (toX != x) for (i in 1..10) {
            send(MotionEvent.ACTION_MOVE, x + (toX - x) * i / 10, i * 16L)
            // A frame passes: the pane is laid out as wide as it has been pulled.
            Screens.settle(16)
        }
        send(MotionEvent.ACTION_UP, toX, 200)
        Screens.settle(900)
    }

    @Test
    fun aRowForEveryTabThatShows() {
        launch { a ->
            assertEquals(MainTab.entries.toList(), a.menu.tabs)
            for (tab in MainTab.entries) {
                assertEquals(a.getString(tab.labelRes), a.menu.rowOf(tab)!!.contentDescription)
                assertEquals("only the open tab is marked", tab == a.currentTab, a.menu.rowOf(tab)!!.isSelected)
            }
        }
        launch(hidden = listOf("explore", "folders")) { a ->
            assertNull(a.menu.rowOf(MainTab.EXPLORE))
            assertNull(a.menu.rowOf(MainTab.FOLDERS))
            assertEquals(MainTab.entries.size - 2, a.menu.tabs.size)
        }
    }

    @Test
    fun closedItIsIconsOnThePage() = launch { a ->
        assertFalse(a.pane.isOpen())
        assertEquals(a.dp(72f), a.drawer.width.toFloat(), 1f)
        assertEquals("no ground", 0, a.drawer.background.alpha)
        assertEquals("no names", 0f, a.menu.words(MainTab.ALBUMS).alpha)
        assertTrue("Settings is there too, as an icon", a.menu.settings.isShown)
        val listening = ArrayList<View>().also { a.menu.findViewsWithText(it, a.getString(R.string.listening_title), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.single { it.isClickable }
        assertTrue("Your listening over it", listening.isShown && listening.windowTop() < a.menu.settings.windowTop())
        assertEquals(a.getString(R.string.action_settings), a.menu.settings.contentDescription)
        assertTrue("under the tabs", a.menu.settings.windowTop() > a.menu.rowOf(MainTab.entries.last())!!.windowTop())
        val at = IntArray(2).also(a.page::getLocationInWindow)
        assertEquals("the page keeps its room", a.dp(82f), at[0].toFloat(), 1.5f)
    }

    @Test
    fun itOpensOverThePageAndThePageStays() = launch { a ->
        val before = IntArray(2).also(a.page::getLocationInWindow)[0]
        val wide = a.page.width
        assertEquals(a.getString(R.string.side_menu_open), a.menu.button.contentDescription)
        a.open()
        assertEquals(a.dp(300f), a.drawer.width.toFloat(), 1f)
        assertEquals(before, IntArray(2).also(a.page::getLocationInWindow)[0])
        assertEquals(wide, a.page.width)
        assertEquals(1f, a.menu.words(MainTab.ALBUMS).alpha)
        assertEquals("the names begin after the icons", a.dp(12f), a.menu.words(MainTab.ALBUMS).let { it.left - (it.parent as ViewGroup).getChildAt(0).right }.toFloat(), 1f)
        assertTrue("a ground", a.drawer.background.alpha > 240)
        assertEquals(a.getString(R.string.side_menu_close), a.menu.button.contentDescription)
        a.menu.button.performClick()
        Screens.settle(900)
        assertFalse("its button closes it", a.pane.isOpen())
    }

    @Test
    fun choosingATabClosesIt() = launch { a ->
        a.open()
        a.menu.rowOf(MainTab.EXPLORE)!!.performClick()
        Screens.settle(900)
        assertEquals(MainTab.EXPLORE, a.currentTab)
        assertTrue(a.menu.rowOf(MainTab.EXPLORE)!!.isSelected)
        assertFalse(a.pane.isOpen())
    }

    @Test
    fun aTouchBesideItOnlyClosesIt() = launch(seed = { LibraryScreens.seedSongs() }) { a ->
        a.selectTab(MainTab.ALBUMS)
        Screens.settle(600)
        a.open()
        a.touch(a.dp(600f), a.dp(400f))
        assertFalse(a.pane.isOpen())
        assertEquals(MainTab.ALBUMS, a.currentTab)
        assertNull("nothing under it was opened", org.robolectric.Shadows.shadowOf(a).nextStartedActivity)
    }

    @Test
    fun aPullOpensItAndPushesItShut() = launch { a ->
        a.touch(a.dp(40f), a.dp(700f), toX = a.dp(260f))
        assertTrue("pulled open", a.pane.isOpen())
        a.touch(a.dp(280f), a.dp(700f), toX = a.dp(60f))
        assertFalse("pushed shut", a.pane.isOpen())
    }

    @Test
    fun backClosesItBeforeAnythingElse() = launch { a ->
        a.selectTab(MainTab.ARTISTS)
        Screens.settle(400)
        a.open()
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(900)
        assertFalse(a.pane.isOpen())
        assertEquals("the tab stays", MainTab.ARTISTS, a.currentTab)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(400)
        assertEquals("then Back is the page's again", a.shownTabs.first(), a.currentTab)
    }

    @Test
    fun searchingLocksIt() = launch { a ->
        a.open()
        a.startSearch()
        Screens.settle(900)
        assertFalse("closed for it", a.pane.isOpen())
        assertTrue(a.menu.locked)
        a.touch(a.dp(40f), a.dp(700f), toX = a.dp(260f))
        assertFalse("and stays so", a.pane.isOpen())
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(600)
        assertFalse(a.searching)
        assertFalse(a.menu.locked)
    }

    @Test
    fun itsPlacesAreClearOfTheBars() = launch { a ->
        assertNotNull(a.menu.button)
        assertTrue(a.drawer.bottom <= a.pane.height - a.dp(10f) + 1)
    }

    @Test
    @Config(qualifiers = "w1100dp-h700dp-land-320dpi")
    fun inAVeryWideWindowItStandsBesideThePage() = launch { a ->
        assertTrue("open from the start", a.pane.isOpen())
        assertEquals(1f, a.menu.words(MainTab.ALBUMS).alpha)
        val at = IntArray(2).also(a.page::getLocationInWindow)
        assertEquals("the page beside it", a.dp(310f), at[0].toFloat(), 1.5f)
        a.menu.rowOf(MainTab.ALBUMS)!!.performClick()
        Screens.settle(600)
        assertEquals(MainTab.ALBUMS, a.currentTab)
        assertTrue("and it stays", a.pane.isOpen())
        a.menu.button.performClick()
        Screens.settle(900)
        assertEquals("closed, the page has the room", a.dp(82f), IntArray(2).also(a.page::getLocationInWindow)[0].toFloat(), 1.5f)
    }
}
