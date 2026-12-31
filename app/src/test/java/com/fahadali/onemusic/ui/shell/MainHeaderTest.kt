package com.fahadali.onemusic.ui.shell

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.library.SelectionTop
import dev.oneuiproject.oneui.layout.ToolbarLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The main screen's header ([FloatingHeader]): "OneMusic", Search, More options and the tab row over the page, which stand in two
 * floating pills once the page has left its top and are back when it returns. Unfolded, with the side menu, the toolbar says the open tab's
 * name instead. Selection mode has a bar in place of the header's first row, or a pill in place of its two, and gives them back.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class MainHeaderTest {

    private fun launch(test: (MainActivity) -> Unit) {
        Screens.prepare()
        OnlineFakes.install()
        LibraryScreens.seedSongs(many = true)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(800)
                test(a)
            }
        }
    }

    private fun MainActivity.frame() = findViewById<ToolbarLayout>(R.id.shell_frame)

    private fun MainActivity.header() = findViewById<FloatingHeader>(R.id.floating_header)
    private fun MainActivity.strip() = findViewById<TabPillStrip>(R.id.tab_strip)

    /** The header stands over the page and the library's toolbar is out of the way. */
    private fun MainActivity.assertHeaderShows() {
        assertTrue(header().isShown)
        assertTrue(strip().isShown)
        assertFalse(frame().appBarLayout.isShown)
    }

    private fun View.windowTop() = IntArray(2).also { getLocationInWindow(it) }[1]

    /** The open page's list, dragged up by [distance] pixels with the finger (nested scrolling as a real drag does it). */
    private fun MainActivity.dragPageUp(distance: Float): RecyclerView {
        val page = supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(currentTab!!))!!.requireView()
        val list = allLists(page).first { it.isShown }
        val at = IntArray(2).also { list.getLocationInWindow(it) }
        val x = at[0] + list.width / 2f
        val y0 = at[1] + list.height * 0.7f
        val t0 = SystemClock.uptimeMillis()
        val root = window.decorView
        fun ev(action: Int, t: Long, y: Float) = MotionEvent.obtain(t0, t, action, x, y, 0).also { root.dispatchTouchEvent(it); it.recycle() }
        ev(MotionEvent.ACTION_DOWN, t0, y0)
        val steps = 16
        for (i in 1..steps) ev(MotionEvent.ACTION_MOVE, t0 + 20L * i, y0 - distance * i / steps)
        ev(MotionEvent.ACTION_UP, t0 + 20L * steps + 400, y0 - distance)
        Screens.settle(600)
        return list
    }

    private fun allLists(v: View): List<RecyclerView> = when {
        v is RecyclerView && v.layoutManager?.canScrollVertically() == true -> listOf(v)
        v is android.view.ViewGroup -> (0 until v.childCount).flatMap { allLists(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun theHeaderIsOpenAtTheTopOfEveryTab() = launch { a ->
        for (tab in a.shownTabs) {
            a.selectTab(tab)
            Screens.settle(300)
            assertEquals(tab, a.currentTab)
            a.assertHeaderShows()
            assertEquals("open on $tab", 0, a.header().offset)
            assertTrue("the app's name shows", a.findViewById<View>(R.id.header_title_block).isShown)
        }
    }

    @Test
    fun scrollingAPageClosesTheHeaderIntoTwoPills() = launch { a ->
        a.selectTab(MainTab.TRACKS)
        Screens.settle(800)
        val header = a.header()
        val actions = a.findViewById<View>(R.id.header_actions)
        val list = a.dragPageUp(a.window.decorView.height * 0.4f)
        assertTrue("the list itself scrolled", list.computeVerticalScrollOffset() > 0)
        assertEquals("closed", header.range, header.offset)
        assertFalse("the app's name has gone", a.findViewById<View>(R.id.header_title_block).isShown)
        val strip = a.strip()
        assertEquals("the tabs are level with the buttons", actions.top + actions.height / 2f, strip.top + strip.height / 2f, 2f)
        assertTrue("and end before them", strip.right <= actions.left)
        assertTrue("both pills show", listOf(R.id.header_tabs_plate, R.id.header_actions_plate).all { a.findViewById<View>(it).alpha == 1f })
        assertTrue("the page runs up under the header", list.windowTop() <= 0)
        // Another tab, at its top, opens it; back on this one it is closed as it was left.
        a.selectTab(MainTab.ALBUMS)
        Screens.settle(1200)
        assertEquals("open on a page at its top", 0, header.offset)
        a.selectTab(MainTab.TRACKS)
        Screens.settle(1200)
        assertEquals("closed on the page that is scrolled", header.range, header.offset)
        // Tapping the open tab scrolls the page back to its top.
        a.selectTab(MainTab.TRACKS)
        Screens.settle(1500)
        assertEquals("open at the top", 0, header.offset)
    }

    /** Name, row and glass follow the finger all the way: nothing of the header is ever swapped for something else. */
    @Test
    fun theRowGoesUpWithTheFingerIntoItsPill() = launch { a ->
        val header = a.header()
        val strip = a.strip()
        val name = a.findViewById<View>(R.id.header_title_block)
        val tabs = a.findViewById<View>(R.id.header_tabs_plate)
        val actions = a.findViewById<View>(R.id.header_actions_plate)
        val dp = a.resources.displayMetrics.density
        fun atRest() {
            assertTrue(name.isShown)
            assertEquals(1f, name.alpha, 0f)
            assertEquals("no glass", 0f, tabs.alpha, 0f)
            assertEquals("a row of its own under the name", header.roomHeight - 56 * dp, strip.top.toFloat(), 1f)
            assertEquals(56 * dp, strip.height.toFloat(), 1f)
            assertEquals("as wide as the screen", header.width, strip.width)
        }
        atRest()
        fun middle() = strip.top + strip.height / 2f
        val from = middle()
        var alpha = 1f
        var glass = 0f
        var width = strip.width
        for (px in 1..header.range) {
            header.setOffset(px)
            assertEquals("with the finger, at $px", from - px, middle(), 1.5f)
            assertTrue("a little at a time, at $px", alpha - name.alpha in 0f..0.05f && tabs.alpha - glass in 0f..0.05f && width - strip.width in 0..(6 * dp).toInt())
            alpha = name.alpha
            glass = tabs.alpha
            width = strip.width
        }
        assertTrue(header.closed)
        assertFalse(name.isShown)
        assertEquals(1f, glass, 0f)
        assertEquals("level with the buttons", actions.top, tabs.top)
        assertEquals("in its pill, 4dp from the ends", tabs.left + 4 * dp, strip.left.toFloat(), 1f)
        assertEquals(tabs.right - 4 * dp, strip.right.toFloat(), 1f)
        assertEquals(12 * dp, tabs.left.toFloat(), 1f)
        assertTrue("apart", tabs.right < actions.left)
        header.setOffset(0)
        atRest()
    }

    /** With the page at its top the bar for selecting has the name's place; scrolled, a pill with the number has the place of the header's two. */
    @Test
    fun selectingHasABarOrAPill() = launch { a ->
        a.selectTab(MainTab.TRACKS)
        Screens.settle(800)
        val list = allLists(a.supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.TRACKS))!!.requireView()).first { it.isShown }
        val actions = a.findViewById<View>(R.id.edit_bar)
        val row = (0 until list.childCount).map(list::getChildAt).first { it.findViewById<View>(R.id.row_more)?.isShown == true }
        row.performLongClick()
        Screens.settle(600)
        assertTrue(a.selectionBar.active)
        val top = SelectionTop.of(a.frame())!!
        val count = a.findViewById<android.widget.TextView>(R.id.selection_pill_count)
        assertTrue("the actions are there with the first song", actions.isShown)
        assertFalse("the full bar at the top", top.pilled)
        assertFalse(count.isShown)
        assertFalse("in the name's place", a.findViewById<View>(R.id.header_title_block).isShown)
        assertFalse(a.findViewById<View>(R.id.header_actions).isShown)
        assertTrue("the tab row stays under it", a.strip().isShown)
        assertEquals("grey", a.strip().disabledColor, a.strip().labelAt(0)!!.currentTextColor)
        val title = a.findViewById<android.widget.TextView>(dev.oneuiproject.oneui.design.R.id.toolbar_layout_action_mode_title)
        assertTrue(title.isShown)
        assertEquals("the words start 58dp in", 58 * a.resources.displayMetrics.density, IntArray(2).also(title::getLocationInWindow)[0].toFloat(), 1.5f)

        list.scrollBy(0, 900)
        Screens.settle(500)
        assertTrue("a pill once the page has scrolled", top.pilled)
        assertTrue(count.isShown)
        assertEquals("1", count.text.toString())
        assertFalse(title.isShown)
        assertFalse("and no tabs", a.strip().isShown)
        assertEquals("no other glass", 0f, a.findViewById<View>(R.id.header_actions_plate).alpha)
        (count.parent as View).let { (it.parent as View).performClick() }
        Screens.settle(300)
        assertTrue("its check box picks them all", count.text.toString().toInt() > 1)

        list.scrollToPosition(0)
        Screens.settle(500)
        assertFalse("the bar again at the top", top.pilled)
        a.selectionBar.end()
        Screens.settle(500)
        a.assertHeaderShows()
        assertTrue(a.findViewById<View>(R.id.header_title_block).isShown)
        assertFalse(count.isShown)
        assertEquals("the words are back in their colour", a.strip().secondaryColor, a.strip().labelAt(a.strip().tabCount - 1)!!.currentTextColor)
    }

    @Test
    fun aListLaidOutAgainStaysWhereItIs() = launch { a ->
        a.selectTab(MainTab.TRACKS)
        Screens.settle(800)
        val page = a.supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.TRACKS))!!.requireView()
        val list = allLists(page).first { it.isShown }
        // As a letter of the A-Z bar does it: the row exactly under the header.
        (list.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(20, 0)
        Screens.settle(200)
        val row = list.findViewHolderForAdapterPosition(20)!!.itemView
        assertEquals(list.paddingTop.toFloat(), row.top.toFloat(), 1f)
        repeat(4) {
            list.requestLayout()
            Screens.settle(60)
        }
        assertEquals("still there", list.paddingTop.toFloat(), list.findViewHolderForAdapterPosition(20)!!.itemView.top.toFloat(), 1f)
    }

    @Test
    fun theFirstRowStartsUnderTheOpenHeader() = launch { a ->
        a.selectTab(MainTab.TRACKS)
        Screens.settle(800)
        val page = a.supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.TRACKS))!!.requireView()
        val list = allLists(page).first { it.isShown }
        assertEquals(a.header().windowTop() + a.header().roomHeight, list.getChildAt(0).windowTop())
    }

    @Test
    fun searchTakesTheHeadersPlaceAndGivesItBack() = launch { a ->
        a.header().search.performClick()
        Screens.settle(500)
        assertTrue(a.searching)
        // On a phone the field is at the bottom, under the mini player.
        val field = a.findViewById<View>(R.id.search_dock)
        assertTrue(field.isShown)
        assertFalse(a.frame().appBarLayout.isShown)
        assertFalse(a.header().isShown)
        val bar = a.findViewById<View>(R.id.mini_player)
        assertTrue("the mini player is over it", bar.windowTop() + bar.height <= field.windowTop())
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(300)
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(500)
        assertFalse(a.searching)
        a.assertHeaderShows()
    }

    @Test
    fun selectingPutsTheSelectionToolbarInItsPlace() {
        Screens.prepare()
        OnlineFakes.install()
        ActivityScenario.launch<MainActivity>(MainActivity.managePlaylists(Screens.app())).use { sc ->
            sc.onActivity { a ->
                Screens.settle(1000)
                assertTrue("selecting", a.selectionBar.active)
                assertTrue(a.frame().isActionMode)
                assertTrue(a.frame().appBarLayout.isShown)
                assertFalse("nothing is picked: no actions, and no mini player", a.findViewById<View>(R.id.floating_bottom).isShown)
                assertTrue("the tabs stay, dead", a.strip().isShown && !a.strip().isEnabled)
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(500)
                assertFalse(a.selectionBar.active)
                a.assertHeaderShows()
                assertTrue("the mini player is back", a.findViewById<View>(R.id.mini_player).isShown)
            }
        }
    }

    @Test
    @Config(qualifiers = Screens.UNFOLDED)
    fun unfoldedTheTitleIsTheOpenTab() = launch { a ->
        assertTrue(a.findViewById<View>(R.id.side_menu) != null)
        for (tab in a.shownTabs.take(3)) {
            a.selectTab(tab)
            Screens.settle(300)
            assertFalse("the toolbar never expands", a.frame().isExpandable)
            assertEquals(a.getString(tab.labelRes), a.frame().toolbar.title?.toString())
        }
    }
}
