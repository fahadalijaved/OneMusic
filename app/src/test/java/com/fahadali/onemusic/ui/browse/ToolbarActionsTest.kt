package com.fahadali.onemusic.ui.browse

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.explore.ChartsPage
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageFetchers
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Pages
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.opened
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * The bar's own actions are there once the page is up, and do what they say: Charts' Country (named after the chart's country) opens
 * the countries, an online playlist's search filters its rows. Added before the frame had set its bar up, they never showed.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ToolbarActionsTest {

    @Test
    fun chartsHasItsCountryInTheBar() {
        Screens.prepare()
        OnlineFakes.install()
        val graph = Screens.app().graph
        graph.onlineCharts = {
            Result.success(ChartsPage(listOf(HomeShelf("Top songs", listOf(ShelfItem("Low Tide", "Marlow Fen", null, "vchart00001", null)))), emptyList(), "ZZ"))
        }
        Pages.launch(BrowsePageFragment.page(BrowseKind.CHARTS, "Charts")).use { scenario ->
            var title: CharSequence? = null
            var said: CharSequence? = null
            val app = Screens.app()
            val global = app.getString(R.string.charts_global)
            Screens.settleUntil(10_000) {
                scenario.onActivity {
                    val item = it.opened<BrowsePageFragment>().frame.toolbar.menu.findItem(R.id.menu_filter)
                    title = item?.title
                    said = item?.contentDescription
                }
                title?.startsWith(global) == true
            }
            // The arrow after it is a picture.
            assertEquals(global, title.toString().filter { it.isLetter() })
            assertEquals("read out with what it is", app.getString(R.string.charts_country_current, global), said.toString())
            scenario.onActivity {
                assertTrue(it.opened<BrowsePageFragment>().frame.toolbar.menu.performIdentifierAction(R.id.menu_filter, 0))
            }
        }
    }

    @Test
    fun anOnlinePlaylistHasItsFilterInTheBar() {
        Screens.prepare()
        OnlineFakes.install()
        val graph = Screens.app().graph
        val header = InnertubeParser.BrowseHeader("Road trip", "Playlist • OneMusic • 2 songs", null)
        val songs = listOf(Song("vtoolbar001", "Low Tide", "Marlow Fen", null), Song("vtoolbar002", "Glasshouse", "Ada Mire", null))
        graph.onlinePages = OnlinePages(
            PageFetchers(
                songs = { Result.success(OnlineMusic.SongPage(songs, null, header = header)) },
                artist = { Result.failure(IOException("no artist in this test")) },
                more = { Result.failure(IOException("no more in this test")) },
                all = { Result.failure(IOException("no all in this test")) },
            ),
            OnlineCache(File(Screens.app().cacheDir, "toolbar-actions").apply { deleteRecursively() }, CoroutineScope(SupervisorJob() + Dispatchers.IO)),
            accountKey = { "test" },
            online = { true },
        )
        val page = OnlineDetailFragment.page(OnlineTarget(BrowseType.PLAYLIST, "VLPLtoolbar0001", title = "Road trip"))
        Pages.launch(page).use { scenario ->
            var found = false
            Screens.settleUntil(10_000) {
                scenario.onActivity { found = it.opened<OnlineDetailFragment>().frame.toolbar.menu.findItem(R.id.menu_filter)?.isVisible == true }
                found
            }
            scenario.onActivity {
                val frame = it.opened<OnlineDetailFragment>().frame
                assertTrue(frame.toolbar.menu.performIdentifierAction(R.id.menu_filter, 0))
            }
            Screens.settle(300)
            scenario.onActivity { assertTrue(it.opened<OnlineDetailFragment>().frame.isSearchMode) }
        }
    }
}
