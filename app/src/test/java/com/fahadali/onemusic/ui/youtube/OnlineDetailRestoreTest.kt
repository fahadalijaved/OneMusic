package com.fahadali.onemusic.ui.youtube

import android.view.View
import androidx.lifecycle.SavedStateHandle
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageFetchers
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.OnlineFakes
import com.fahadali.onemusic.screens.Pages
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.screens.find
import com.fahadali.onemusic.screens.opened
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.shell.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * An online page made again (exit check 3: "Don't keep activities", or the process gone): the page is opened from its extras alone,
 * and with the network gone it comes back from the kept copy ([OnlineCache]) rather than an error. Both the screen recreated and a
 * fresh view model built from the extras (as after the process was gone) are checked.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class OnlineDetailRestoreTest {

    private val albumId = "MPREb_restore0001"
    private val target = OnlineTarget(BrowseType.ALBUM, albumId, title = "Harbour Lights", art = "https://lh3.googleusercontent.com/fake-album-1=w544-h544")
    private val songs = listOf("Low Tide" to "3:40", "Glasshouse" to "4:02", "Northbound" to "2:58").mapIndexed { i, (title, length) ->
        Song("vrestore%04d".format(i), title, "Marlow Fen", null, durationText = length, albumId = albumId, albumName = "Harbour Lights")
    }

    private fun pages(cache: OnlineCache, online: Boolean): OnlinePages {
        val header = InnertubeParser.BrowseHeader("Harbour Lights", "Album • Marlow Fen • 2024", target.art)
        val fetchers = PageFetchers(
            songs = { if (online) Result.success(OnlineMusic.SongPage(songs, null, header = header)) else Result.failure(IOException("offline")) },
            artist = { Result.failure(IOException("no artist in this test")) },
            more = { Result.failure(IOException("no more in this test")) },
            all = { Result.failure(IOException("no all in this test")) },
        )
        return OnlinePages(fetchers, cache, accountKey = { "test" }, online = { online })
    }

    private fun cache(name: String) = OnlineCache(
        File(Screens.app().cacheDir, name).apply { deleteRecursively() },
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private fun rowTitles(activity: MainActivity): List<String> {
        val list = activity.opened<OnlineDetailFragment>().find<RecyclerView>(R.id.library_list)
        if (list.visibility != View.VISIBLE) return emptyList()
        val adapter = list.adapter as LibraryListAdapter
        return adapter.items.filterIsInstance<LibraryItem.SongRow>().map { it.song.title }
    }

    @Test
    fun aRecreatedPageComesBackFromTheKeptCopyWithoutTheNetwork() {
        Screens.prepare()
        OnlineFakes.install()
        val graph = Screens.app().graph
        val cache = cache("restore-recreate")
        graph.onlinePages = pages(cache, online = true)
        val page = OnlineDetailFragment.page(target)
        Pages.launch(page).use { scenario ->
            var shown = emptyList<String>()
            Screens.settleUntil(10_000) {
                scenario.onActivity { shown = rowTitles(it) }
                shown.isNotEmpty()
            }
            assertEquals(listOf("Low Tide", "Glasshouse", "Northbound"), shown)
            // The page is kept as it is shown; then the network goes and the page is made again.
            Screens.settleUntil(5_000) { runBlocking { cache.page(albumId, "test") } != null }
            graph.onlinePages = pages(cache, online = false)
            graph.runtime[NETWORK_STATE] = NetworkState.OFFLINE
            scenario.recreate()
            Screens.settleUntil(10_000) {
                scenario.onActivity { shown = rowTitles(it) }
                shown.isNotEmpty()
            }
            assertEquals(listOf("Low Tide", "Glasshouse", "Northbound"), shown)
        }
        // A new page from the same extras (its view model made again, as after the process was gone) shows the kept copy too.
        Pages.launch(page).use { scenario ->
            var shown = emptyList<String>()
            Screens.settleUntil(10_000) {
                scenario.onActivity { shown = rowTitles(it) }
                shown.isNotEmpty()
            }
            assertEquals(listOf("Low Tide", "Glasshouse", "Northbound"), shown)
            scenario.onActivity { assertEquals("Harbour Lights", it.opened<OnlineDetailFragment>().find<android.widget.TextView>(R.id.page_title).text.toString()) }
        }
    }

    @Test
    fun aFreshViewModelFromTheExtrasLoadsTheKeptCopy() = runBlocking {
        Screens.prepare()
        val cache = cache("restore-model")
        // An earlier visit kept the page.
        // Collected to its end: the page is kept once it has been shown.
        val first = pages(cache, online = true).open(target).toList().last { it is com.fahadali.onemusic.engine.youtube.pages.PageState.Ready }
        assertTrue(first is com.fahadali.onemusic.engine.youtube.pages.PageState.Ready)
        withTimeout(5_000) { while (cache.page(albumId, "test") == null) kotlinx.coroutines.delay(20) }
        val extras = OnlineDetailFragment.page(target).args
        val handle = SavedStateHandle(extras.keySet().associateWith { extras.get(it) })
        val res = Screens.app().resources
        val model = OnlineDetailViewModel(
            handle = handle,
            pages = pages(cache, online = false),
            playback = NoPlayback,
            text = ResourcePageText(res),
            shelfText = ResourceShelfText(res),
            art = YouTubeMusicViewModel.artSizes(res),
            network = MutableStateFlow(NetworkState.OFFLINE),
            signedIn = flowOf(false),
            cached = { false },
            localSongs = { flowOf(emptyList()) },
            mapping = Dispatchers.Unconfined,
        )
        assertEquals(target, model.target)
        val ready = withTimeout(5_000) { model.ui.first { it is OnlineDetailUi.Ready } } as OnlineDetailUi.Ready
        assertTrue(ready.fromCache)
        assertEquals("Harbour Lights", ready.info.title)
        assertEquals(listOf("Low Tide", "Glasshouse", "Northbound"), ready.model.items.filterIsInstance<LibraryItem.SongRow>().map { it.song.title })
        // Offline, nothing of it is kept on the phone: the rows say so and Play has nothing to take.
        assertTrue(ready.model.items.filterIsInstance<LibraryItem.SongRow>().all { it.missing })
        assertTrue(ready.model.songs.isEmpty())
    }

    private object NoPlayback : ListPlayback {
        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource) = QueueAddResult.FAILED
        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource) = false
        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource) = QueueAddResult.FAILED
        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource) = BulkQueueResult(0, 0, failed = true)
    }
}
