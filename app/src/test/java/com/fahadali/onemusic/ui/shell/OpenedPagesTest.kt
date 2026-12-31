package com.fahadali.onemusic.ui.shell

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.window.OnBackInvokedCallback
import androidx.core.view.descendants
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.viewpager2.widget.ViewPager2
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.find
import com.fahadali.onemusic.screens.opened
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.downloads.DownloadsPageFragment
import com.fahadali.onemusic.ui.library.DetailActivity
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.player.MiniPlayerView
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The pages opened over the tabs: they come and go under a mini player that stands still, and are there again after a fold. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class OpenedPagesTest {

    private val album = DetailFragment.page(LibraryGroups.albumKey("Harbour Songs", "Lena Marsh"))
    private val artist = DetailFragment.page(LibraryGroups.artistKey("Lena Marsh"))
    private val genre = DetailFragment.page(LibraryGroups.genreKey("Folk"))

    private fun main(nowPlaying: Int? = 1, before: () -> Unit = {}, check: (ActivityScenario<MainActivity>) -> Unit) {
        Screens.watchdog("opened-pages")
        Screens.prepare()
        OnlineFakes.install()
        LibraryScreens.seedSongs(nowPlaying = nowPlaying, many = true)
        before()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use(check)
    }

    private fun onMain(nowPlaying: Int? = 1, check: (MainActivity) -> Unit) = main(nowPlaying) { sc ->
        sc.onActivity { a ->
            Screens.systemBars(a)
            Screens.settle(1000)
            check(a)
        }
    }

    private fun MainActivity.open(page: PageAddress) {
        openPage(page)
        Screens.settle(1200)
        assertEquals(page, opened<DetailFragment>().address)
    }

    private fun MainActivity.back() {
        onBackPressedDispatcher.onBackPressed()
        Screens.settle(800)
    }

    /** What the system does for a new intent to a screen on top. */
    private fun MainActivity.deliver(intent: Intent) {
        android.app.Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java).apply { isAccessible = true }.invoke(this, intent)
        Screens.settle(1200)
    }

    private fun View.at() = IntArray(2).also(::getLocationInWindow).toList()
    private val MainActivity.mini get() = findViewById<MiniPlayerView>(R.id.mini_player)
    private val MainActivity.tabs get() = findViewById<View>(R.id.main_column)
    private fun DetailFragment.songs() = find<RecyclerView>(R.id.library_list)
    private fun RecyclerView.first() = (layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()

    @Test
    fun aPageComesAndGoesUnderAMiniPlayerThatStandsStill() = onMain { a ->
        val at = a.mini.at() + a.mini.width
        a.open(album)
        val page = a.opened<DetailFragment>()
        assertEquals("where it was", at, a.mini.at() + a.mini.width)
        assertEquals("and the only one", 1, (a.window.decorView as ViewGroup).descendants.count { it is MiniPlayerView })
        assertEquals("up to the top of the screen", 0, page.requireView().at()[1])
        assertEquals("under the status bar", a.findViewById<View>(R.id.shell_frame).paddingTop, page.frame.paddingTop)
        // The last row ends over the go-to-top button, whose foot is 8dp over the bar.
        val dp = a.resources.displayMetrics.density
        assertEquals("the list ends over it", a.pageBottomRoom.value + 40 * dp, page.songs().paddingBottom.toFloat(), 1.5f)
        assertEquals("the tabs are not drawn", 0f, a.tabs.alpha, 0f)
        assertEquals("nor read out", View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, a.tabs.importantForAccessibility)
        a.back()
        assertNull(a.pages.top)
        assertEquals(at, a.mini.at() + a.mini.width)
        assertEquals(1f, a.tabs.alpha, 0f)
        assertEquals(0f, a.tabs.translationX, 0f)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, a.tabs.importantForAccessibility)
    }

    @Test
    fun theSamePageIsNotOpenedOverItself() = onMain { a ->
        a.open(album)
        a.openPage(album)
        a.back()
        assertNull(a.pages.top)
    }

    /** Only the last few keep their views; one further down is made again where it was. */
    @Test
    fun aLongWayBackFindsEveryPageWhereItWas() = onMain { a ->
        val long = DetailFragment.page(LibraryScreens.longPlaylist())
        a.open(long)
        val first = a.opened<DetailFragment>()
        first.frame.setExpanded(false, false)
        first.songs().scrollToPosition(30)
        Screens.settle(400)
        val at = first.songs().first()
        val rest = listOf(artist, album, genre, DetailFragment.page(LibraryGroups.artistKey("Ada Ferreira")))
        rest.forEach { a.open(it) }
        assertNull("far under: no view", first.view)
        assertNotNull(a.opened<DetailFragment>().view)
        for (page in rest.dropLast(1).reversed()) {
            a.back()
            assertEquals(page, a.opened<DetailFragment>().address)
        }
        a.back()
        assertEquals(long, a.opened<DetailFragment>().address)
        assertEquals(at, a.opened<DetailFragment>().songs().first())
        assertEquals("in its place", 0f, a.opened<DetailFragment>().requireView().translationX, 0f)
        assertEquals("and to be seen", 1f, a.opened<DetailFragment>().requireView().alpha, 0f)
        a.back()
        assertNull(a.pages.top)
    }

    @Test
    fun unfoldedAndRestartedItHasTheSamePages() = main { sc ->
        sc.onActivity { a ->
            Screens.settle(1000)
            a.open(artist)
            a.opened<DetailFragment>().find<ViewPager2>(R.id.artist_pager).setCurrentItem(1, false)
            Screens.settle(300)
            a.open(album)
        }
        RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
        sc.recreate()
        sc.onActivity { a ->
            Screens.settle(1500)
            assertTrue(Screens.rail(a))
            assertEquals(album, a.opened<DetailFragment>().address)
            assertTrue("its songs", a.opened<DetailFragment>().songs().childCount > 0)
            assertEquals("the tabs stay away", 0f, (a.tabs.parent.parent as View).alpha, 0f)
            assertEquals("as wide as the tabs' part", a.findViewById<View>(R.id.shell_frame).width, a.opened<DetailFragment>().requireView().width)
            a.back()
            assertEquals(artist, a.opened<DetailFragment>().address)
            assertEquals("on its second tab", 1, a.opened<DetailFragment>().find<ViewPager2>(R.id.artist_pager).currentItem)
            a.back()
            assertNull(a.pages.top)
            assertEquals(1f, (a.tabs.parent.parent as View).alpha, 0f)
        }
    }

    // The ways in.

    @Test
    fun fromOutsideAPageIsOpenedAloneAndAnotherScreenPutsItOnTop() = onMain { a ->
        a.open(artist)
        a.deliver(album.intent(a))
        assertEquals(album, a.opened<DetailFragment>().address)
        a.back()
        assertEquals("over what was there", artist, a.opened<DetailFragment>().address)
        a.deliver(genre.intent(a, alone = true))
        assertEquals(genre, a.opened<DetailFragment>().address)
        a.back()
        assertNull("a widget's page is the only one", a.pages.top)
    }

    @Test
    fun aShortcutsTabClosesThePages() = onMain { a ->
        a.open(artist)
        a.deliver(Intent(a, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, MainTab.ALBUMS.id))
        assertNull(a.pages.top)
        assertEquals(MainTab.ALBUMS, a.currentTab)
    }

    /** A shortcut made when the page was a screen of its own names that screen. */
    @Test
    fun theOldNameLeadsToThePage() {
        Screens.prepare()
        val key = album.args.getString(DetailFragment.KEY)
        val door = Robolectric.buildActivity(DetailActivity::class.java, Intent(Screens.app(), DetailActivity::class.java).putExtra(DetailFragment.KEY, key)).create().get()
        assertTrue(door.isFinishing)
        val asked = shadowOf(door).nextStartedActivity
        assertEquals(MainActivity::class.java.name, asked.component?.className)
        assertEquals(album to true, PageAddress.takeFrom(asked))
        assertNull("asked for once", PageAddress.takeFrom(asked))
    }

    @Test
    fun theDownloadsOpenAsAPage() = onMain { a ->
        DownloadsPageFragment.open(a)
        Screens.settle(1000)
        val page = a.opened<DownloadsPageFragment>()
        assertEquals(a.getString(R.string.downloads_title), page.frame.toolbar.title.toString())
        assertTrue("its list is under the bar", page.chrome.floatingBar != null)
    }

    // Back.

    /** What Android calls for Back: the last to ask for it, the most pressing first. */
    private fun MainActivity.systemBack() {
        // The window's own dispatcher holds them until Android's is there, then hands them on.
        val own = onBackInvokedDispatcher
        val dispatcher = own.javaClass.getDeclaredField("mActualDispatcher").apply { isAccessible = true }.get(own)!!
        val top = dispatcher.javaClass.getMethod("getTopCallback").apply { isAccessible = true }.invoke(dispatcher) as OnBackInvokedCallback
        top.onBackInvoked()
        Screens.settle(800)
    }

    /** As the manifest says, which Robolectric doesn't read: Back goes to those who asked for it, not as a key. */
    private fun backAsOnThePhone() {
        val app = Screens.app()
        for (info in listOf(app.applicationInfo, shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).applicationInfo!!)) {
            info.javaClass.getMethod("setEnableOnBackInvokedCallback", Boolean::class.javaPrimitiveType).invoke(info, true)
        }
    }

    @Test
    fun withThePlayerOverAFilteredPageBackIsThePlayers() = main(before = ::backAsOnThePhone) { sc ->
        sc.onActivity { a ->
            Screens.settle(1000)
            a.open(album)
            val page = a.opened<DetailFragment>()
            page.frame.toolbar.menu.performIdentifierAction(R.id.menu_filter, 0)
            Screens.settle(300)
            page.frame.findViewById<android.widget.EditText>(androidx.appcompat.R.id.search_src_text).setText("a")
            Screens.settle(500)
            a.panel.expand()
            Screens.settle(800)
        }
        // Turned or folded, the filter comes back after the player: Back is still the player's.
        sc.recreate()
        sc.onActivity { a ->
            Screens.settle(1500)
            assertTrue(a.panel.isOpen)
            assertTrue(a.opened<DetailFragment>().frame.isSearchMode)
            a.systemBack()
            assertFalse("the player closes", a.panel.isOpen)
            assertTrue("and the filter stays", a.opened<DetailFragment>().frame.isSearchMode)
            a.systemBack()
            assertFalse("the page's words or its filter go next", a.panel.isOpen)
        }
    }

    // A playlist's order.

    @Test
    fun aRowBeingReorderedMovesWithoutADragToo() = onMain { a ->
        val lists = a.graph.playlists
        val songs = (runBlocking { a.graph.librarySource.current() } as LibraryState.Ready).songs.take(4)
        val id = checkNotNull(runBlocking { lists.create("In order", songs) })
        a.open(DetailFragment.page(id))
        val page = a.opened<DetailFragment>()
        page.frame.toolbar.menu.performIdentifierAction(R.id.menu_edit, 0)
        Screens.settle(800)
        val row = checkNotNull(page.songs().findViewHolderForAdapterPosition(page.songs().first() + 1)).itemView
        fun moves() = row.createAccessibilityNodeInfo().actionList.filter { it.label == a.getString(R.string.queue_move_up) || it.label == a.getString(R.string.queue_move_down) }
        assertEquals(2, moves().size)
        val order = { runBlocking { checkNotNull(lists.get(id)).entries.map { it.song.title } } }
        val before = order()
        assertTrue(row.performAccessibilityAction(moves().first { it.label == a.getString(R.string.queue_move_down) }.id, null))
        Screens.settle(800)
        val after = order()
        assertEquals("the same songs", before.sorted(), after.sorted())
        assertTrue("in another order: $after", before != after)
    }

    @Test
    fun backEndsTheSearchThenThePageThenGoesToTheFirstTab() = onMain { a ->
        a.selectTab(MainTab.ALBUMS)
        Screens.settle(500)
        a.open(album)
        val page = a.opened<DetailFragment>()
        page.frame.toolbar.menu.performIdentifierAction(R.id.menu_filter, 0)
        Screens.settle(500)
        assertTrue(page.frame.isSearchMode)
        a.back()
        assertFalse(page.frame.isSearchMode)
        assertEquals(album, a.opened<DetailFragment>().address)
        a.back()
        assertNull(a.pages.top)
        assertEquals("the tab it was opened from", MainTab.ALBUMS, a.currentTab)
        a.back()
        assertEquals(a.shownTabs.first(), a.currentTab)
    }

    @Test
    fun aPagesSelectionHasTheMainScreensActions() = onMain { a ->
        a.open(album)
        val page = a.opened<DetailFragment>()
        val actions = a.findViewById<View>(R.id.edit_bar)
        val row = (0 until page.songs().childCount).map(page.songs()::getChildAt).first { it.findViewById<View>(R.id.row_more)?.isShown == true }
        assertTrue(row.performLongClick())
        Screens.settle(600)
        assertTrue(page.selecting)
        assertTrue(actions.isShown)
        assertFalse(a.mini.isShown)
        a.back()
        assertFalse(page.selecting)
        assertFalse(actions.isShown)
        assertTrue(a.mini.isShown)
        assertEquals("the page is still there", album, a.opened<DetailFragment>().address)
        // And a tab's selection has them after that.
        a.back()
        a.selectTab(MainTab.TRACKS)
        Screens.settle(800)
        val list = a.supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(MainTab.TRACKS))!!.requireView().findViewById<RecyclerView>(R.id.library_list)
        (0 until list.childCount).map(list::getChildAt).first { it.findViewById<View>(R.id.row_more)?.isShown == true }.performLongClick()
        Screens.settle(600)
        assertTrue(a.selectionBar.active)
        assertTrue(actions.isShown)
    }

    @Test
    fun thePlayersSheetClosesBeforeThePageAndFoldsForOne() = onMain { a ->
        a.open(artist)
        a.panel.expand()
        Screens.settle(500)
        a.back()
        assertFalse(a.panel.isOpen)
        assertEquals(artist, a.opened<DetailFragment>().address)
        a.panel.expand()
        Screens.settle(500)
        a.open(album)
        assertFalse("its album from the player's menu", a.panel.isOpen)
    }

    // The search it was found with.

    @Test
    fun aPageFoundWithTheSearchLiesOverIt() = onMain { a ->
        a.startSearch()
        a.showQuery("harbour")
        Screens.settle(600)
        a.open(album)
        assertFalse("the field is not the page's", a.searching)
        a.back()
        assertTrue("the search is there as it was", a.searching)
        assertTrue(a.findViewById<View>(R.id.search_host).isVisible)
        a.back()
        assertFalse(a.searching)
        assertNull(a.pages.top)
        assertTrue(a.tabs.isVisible)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w802dp-h890dp-port-450dpi")
    fun theSideMenuStaysAndATabPickedThereClosesThePages() = onMain { a ->
        val menu = a.findViewById<SideMenu>(R.id.side_menu)
        val at = menu.at()
        val open = a.currentTab!!
        a.open(artist)
        a.open(album)
        assertEquals(at, menu.at())
        assertTrue(menu.isShown)
        menu.rowOf(open)!!.performClick()
        Screens.settle(900)
        assertNull("the open tab: back to it", a.pages.top)
        assertEquals(open, a.currentTab)
        a.open(album)
        menu.rowOf(MainTab.ALBUMS)!!.performClick()
        Screens.settle(900)
        assertNull(a.pages.top)
        assertEquals(MainTab.ALBUMS, a.currentTab)
    }
}
