package com.fahadali.onemusic.ui.shell

import android.content.Intent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import androidx.recyclerview.widget.LinearLayoutManager
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Folding and unfolding a foldable: the main screen is recreated with the other root (PageFrameLayout on the cover screen, the
 * side menu's pane unfolded), with the same ids on other views. Restoring the other form's view state could crash ("Wrong state
 * class"). Cover -> unfolded -> cover must not crash, must switch sub-tabs <-> side menu, must keep the open tab, and must not leave the
 * other layout's pages behind.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class FoldUnfoldTest {

    private fun MainActivity.pages() = supportFragmentManager.fragments.filterIsInstance<TabPageFragment>()

    private fun MainActivity.assertOnePagePerTab() {
        val pages = pages()
        assertEquals("one page per tab: ${pages.map { it.tag }}", pages.size, pages.map { it.tag }.toSet().size)
        assertTrue("only pages of shown tabs", pages.all { it.tab in shownTabs })
        pages.forEach { assertEquals(TabPagerAdapter.fragmentTag(it.tab), it.tag) }
    }

    @Test
    fun unfoldAndFoldKeepTheOpenTab() {
        Screens.watchdog("fold-unfold")
        Screens.prepare()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(800)
                assertNull("no side menu on the cover screen", a.findViewById<View>(R.id.side_menu))
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.tab_strip).visibility)
                a.selectTab(MainTab.ALBUMS)
                Screens.settle(500)
                assertEquals(MainTab.ALBUMS, a.currentTab)
            }

            RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
            scenario.recreate()
            scenario.onActivity { a ->
                Screens.settle(800)
                assertNotNull("the side menu on the unfolded screen", a.findViewById<View>(R.id.side_menu))
                assertEquals(View.GONE, a.findViewById<View>(R.id.tab_strip).visibility)
                assertEquals(MainTab.ALBUMS, a.currentTab)
                a.assertOnePagePerTab()
            }

            RuntimeEnvironment.setQualifiers(Screens.FOLD_COVER)
            scenario.recreate()
            scenario.onActivity { a ->
                Screens.settle(800)
                assertNull("the sub-tabs again when folded", a.findViewById<View>(R.id.side_menu))
                assertEquals(MainTab.ALBUMS, a.currentTab)
                a.assertOnePagePerTab()
            }
        }
    }

    /**
     * Searching, unfolded and folded again: search mode, the search page and the words typed come back. Back closes
     * search.
     */
    @Test
    fun unfoldAndFoldKeepTheSearch() {
        Screens.watchdog("fold-search")
        Screens.prepare()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(800)
                a.startSearch()
                Screens.settle(400)
                a.showQuery("blue")
                Screens.settle(600)
                assertTrue(a.searching)
            }
            for (qualifiers in listOf(Screens.UNFOLDED, Screens.FOLD_COVER)) {
                RuntimeEnvironment.setQualifiers(qualifiers)
                scenario.recreate()
                scenario.onActivity { a ->
                    Screens.settle(800)
                    assertTrue("still searching ($qualifiers)", a.searching)
                    val page = a.supportFragmentManager.findFragmentByTag(com.fahadali.onemusic.ui.search.SearchFragment.TAG)
                        as com.fahadali.onemusic.ui.search.SearchFragment
                    assertEquals("blue", page.query)
                    assertEquals(View.VISIBLE, a.findViewById<View>(R.id.search_host).visibility)
                    a.assertOnePagePerTab()
                }
            }
            scenario.onActivity { a ->
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(600)
                assertTrue("Back closes search, words and all", !a.searching)
                assertNull(a.supportFragmentManager.findFragmentByTag(com.fahadali.onemusic.ui.search.SearchFragment.TAG))
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.main_column).visibility)
            }
        }
    }

    /** Settings > Manage playlists: the main screen on the Playlists tab, selecting; Back ends the selection, not the screen. */
    @Test
    fun managePlaylistsOpensThePlaylistsTabSelecting() {
        Screens.watchdog("manage-playlists")
        Screens.prepare()
        ActivityScenario.launch<MainActivity>(MainActivity.managePlaylists(Screens.app())).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(1000)
                assertEquals(MainTab.PLAYLISTS, a.currentTab)
                assertTrue("selecting", a.selectionBar.active)
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(500)
                assertTrue("Back ends the selection", !a.selectionBar.active)
                assertTrue(!a.isFinishing)
            }
        }
    }

    @Test
    fun unfoldAndFoldKeepTheListWhereItWas() {
        Screens.watchdog("fold-unfold-scroll")
        Screens.prepare()
        LibraryScreens.seedSongs(many = true)
        fun MainActivity.firstRow(): Int {
            val list = with(LibraryScreens) { pageList(MainTab.TRACKS) } ?: return -1
            // The first row under the header: on a phone the rows before it run on behind it.
            return (0 until list.childCount).map(list::getChildAt).firstOrNull { it.top >= list.paddingTop - 1 }?.let(list::getChildAdapterPosition) ?: -1
        }
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(800)
                a.selectTab(MainTab.TRACKS)
                Screens.settle(800)
                val list = with(LibraryScreens) { a.pageList(MainTab.TRACKS) }!!
                (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(20, 0)
                Screens.settle(500)
                assertEquals(20, a.firstRow())
            }

            RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
            scenario.recreate()
            scenario.onActivity { a ->
                assertTrue("the list comes back where it was", Screens.settleUntil { a.firstRow() == 20 })
            }

            RuntimeEnvironment.setQualifiers(Screens.FOLD_COVER)
            scenario.recreate()
            scenario.onActivity { a ->
                assertTrue("and again when folded", Screens.settleUntil { a.firstRow() == 20 })
            }
        }
    }

    @Test
    fun rotationKeepsTheOpenTab() {
        Screens.prepare()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(500)
                a.selectTab(MainTab.ARTISTS)
                Screens.settle(300)
            }
            RuntimeEnvironment.setQualifiers("w960dp-h411dp-land-420dpi")
            scenario.recreate()
            scenario.onActivity { a ->
                Screens.settle(500)
                assertEquals(MainTab.ARTISTS, a.currentTab)
                a.assertOnePagePerTab()
            }
        }
    }

    @Test
    fun manageTabsChangesAreAppliedOnReturn() {
        Screens.prepare()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                Screens.settle(500)
                a.selectTab(MainTab.FOLDERS)
                Screens.settle(300)
            }
            // As Manage tabs stores them, while the main screen is in the background.
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
            val settings = Screens.app().graph.settings
            settings[Keys.TAB_ORDER] = listOf("tracks", "albums", "artists", "favorites", "playlists", "folders", "youtube_music")
            settings[Keys.HIDDEN_TABS] = listOf("folders")
            scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
            scenario.onActivity { a ->
                Screens.settle(500)
                assertEquals(
                    listOf(MainTab.TRACKS, MainTab.ALBUMS, MainTab.ARTISTS, MainTab.FAVORITES, MainTab.PLAYLISTS, MainTab.YOUTUBE_MUSIC, MainTab.SPOTIFY),
                    a.shownTabs,
                )
                // The open tab was turned off: the first tab opens.
                assertEquals(MainTab.TRACKS, a.currentTab)
                a.assertOnePagePerTab()
            }
        }
    }

    /**
     * The tabs change while the main screen is in the background (Manage tabs), then the screen is recreated from the state saved
     * before the change (process death, or a theme change while it is stopped): the tab that was open stays open, though its page
     * index is another one now.
     */
    @Test
    fun recreatedAfterATabChangeKeepsTheOpenTab() {
        Screens.prepare()
        val saved = android.os.Bundle()
        val first = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        Screens.settle(500)
        first.get().selectTab(MainTab.PLAYLISTS)
        Screens.settle(300)
        assertEquals(3, first.get().shownTabs.indexOf(MainTab.PLAYLISTS))
        first.pause().stop().saveInstanceState(saved)
        first.destroy()

        Screens.app().graph.settings[Keys.HIDDEN_TABS] = listOf("favorites")
        val second = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup(saved)
        Screens.settle(800)
        val a = second.get()
        val pager = a.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.tab_pager)
        assertEquals(MainTab.PLAYLISTS, a.currentTab)
        assertEquals(a.shownTabs.indexOf(MainTab.PLAYLISTS), pager.currentItem)
        a.assertOnePagePerTab()
        second.pause().stop().destroy()
    }
}
