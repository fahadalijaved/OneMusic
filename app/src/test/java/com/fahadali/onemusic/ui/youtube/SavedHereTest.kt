package com.fahadali.onemusic.ui.youtube

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.BulkQueueResult
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageFetchers
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.ListPlayback
import com.fahadali.onemusic.ui.library.list.PageAction
import com.fahadali.onemusic.widget.PlaylistTile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue

/** Save without an account: the playlist, all of it, is one of the playlists on this phone; Save again takes it out, Undo brings it back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SavedHereTest {

    private val target = OnlineTarget(BrowseType.PLAYLIST, "VLPLabc", title = "Road trip")
    private fun song(i: Int) = Song("vsaved%05d".format(i), "Song $i", "Someone", null)
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Two songs on its first page and a third behind them, which comes when [rest] lets it. */
    private fun pages(rest: suspend () -> Result<OnlineMusic.SongPage>) = OnlinePages(
        PageFetchers(
            songs = { Result.success(OnlineMusic.SongPage(listOf(song(1), song(2)), "more", header = InnertubeParser.BrowseHeader("Road trip", "Playlist", COVER))) },
            artist = { Result.failure(IOException()) }, more = { rest() }, all = { Result.failure(IOException()) },
        ),
        OnlineCache(File(Screens.app().cacheDir, "saved-here").apply { deleteRecursively() }, work), accountKey = { "test" }, online = { true },
    )
    private val file = File(Screens.app().cacheDir, "saved-here.json").apply { delete() }
    private val playlists = PlaylistStore(file, work)
    private val said = CopyOnWriteArrayList<Pair<String, Boolean>>()

    private fun model(rest: suspend () -> Result<OnlineMusic.SongPage>): OnlineDetailViewModel {
        val res = Screens.app().resources
        val extras = OnlineDetailFragment.page(target).args
        val pages = pages(rest)
        return OnlineDetailViewModel(
            handle = SavedStateHandle(extras.keySet().associateWith { extras.get(it) }),
            pages = pages, playback = NoPlayback, text = ResourcePageText(res), shelfText = ResourceShelfText(res), art = YouTubeMusicViewModel.artSizes(res),
            network = MutableStateFlow(NetworkState.UNMETERED), signedIn = flowOf(false), cached = { false }, localSongs = { flowOf(emptyList()) },
            here = SavedHere(playlists, work, whole = { id, art -> pages.whole(id, art, retries = longArrayOf(1)) }) { title, saved -> said += title to saved },
            mapping = Dispatchers.Unconfined,
        ).also { model -> work.launch { model.eventFlow.collect(told::put) } }
    }

    private val third: suspend () -> Result<OnlineMusic.SongPage> = { Result.success(OnlineMusic.SongPage(listOf(song(3)), null)) }

    /** What [take] gives, once it gives something; the main thread's work goes on meanwhile. */
    private fun <T : Any> soon(take: () -> T?): T {
        var got: T? = null
        Screens.settleUntil(5_000) { got = take(); got != null }
        return checkNotNull(got) { "it never came" }
    }

    private fun OnlineDetailViewModel.shows(state: SavedHere.State) = soon {
        val save = PageAction(PageAction.Kind.SAVE, on = state == SavedHere.State.SAVED, busy = state == SavedHere.State.SAVING)
        (ui.value as? OnlineDetailUi.Ready)?.takeIf { ready -> ready.model.items.firstNotNullOfOrNull { it as? LibraryItem.PageActions }?.actions?.first() == save }
    }

    private val told = LinkedBlockingQueue<OnlineDetailEvent>()
    private fun says() = soon(told::poll)
    private fun kept() = runBlocking { playlists.load() }

    /** As when its page is closed. */
    private fun close(model: OnlineDetailViewModel) = ViewModelStore().run { put("page", model); clear() }

    @Test
    fun allOfItIsKeptAndCanGoAndComeBack() {
        Screens.prepare()
        val model = model(third)
        model.shows(SavedHere.State.NOT)
        model.toggleSaved()
        assertEquals(OnlineDetailEvent.SAVED_HERE, says())
        model.shows(SavedHere.State.SAVED)
        val kept = kept().single()
        assertEquals(listOf("Road trip", "VLPLabc", kept.id), listOf(kept.title, kept.source, model.savedHereAs))
        assertEquals(listOf("Song 1", "Song 2", "Song 3"), kept.entries.map { it.song.title })
        assertEquals("the page's own picture, in a widget too", listOf(COVER, COVER), listOf(kept.cover, PlaylistTile.of(kept).art))

        model.toggleSaved()
        assertEquals(OnlineDetailEvent.UNSAVED_HERE, says())
        model.shows(SavedHere.State.NOT)
        assertTrue(kept().isEmpty())
        model.undoRemoveHere()
        model.shows(SavedHere.State.SAVED)
        assertEquals(kept, kept().single())
        assertTrue("the page said it itself", said.isEmpty())
    }

    @Test
    fun aPlaylistWithAPartMissingIsNotKept() {
        Screens.prepare()
        val model = model { Result.failure(IOException("offline")) }
        model.shows(SavedHere.State.NOT)
        model.toggleSaved()
        assertEquals(OnlineDetailEvent.SAVE_FAILED, says())
        assertTrue(kept().isEmpty())
    }

    @Test
    fun leavingThePageDoesNotEndIt() {
        Screens.prepare()
        val open = CompletableDeferred<Unit>()
        val model = model { open.await(); third() }
        model.shows(SavedHere.State.NOT)
        model.toggleSaved()
        model.shows(SavedHere.State.SAVING)
        model.toggleSaved()
        close(model)
        open.complete(Unit)
        soon { said.firstOrNull() }
        assertEquals(listOf("Road trip" to true), said)
        assertEquals("once, though tapped twice", 3, kept().single().entries.size)
    }

    @Test
    fun whatTheListenerChangedIsNotTakenOutWithoutAQuestion() {
        Screens.prepare()
        val model = model(third)
        model.shows(SavedHere.State.NOT)
        model.toggleSaved()
        assertEquals(OnlineDetailEvent.SAVED_HERE, says())
        model.shows(SavedHere.State.SAVED)
        Thread.sleep(5)
        runBlocking { playlists.rename(kept().single().id, "My road") }
        model.toggleSaved()
        assertEquals(OnlineDetailEvent.CHANGED_HERE, says())
        assertEquals("My road", model.changedHere)
        assertEquals(1, kept().size)
        model.removeHere()
        assertEquals(OnlineDetailEvent.UNSAVED_HERE, says())
        assertTrue(kept().isEmpty())
    }

    private object NoPlayback : ListPlayback {
        override suspend fun play(songs: List<Song>, index: Int, source: QueueSource) = QueueAddResult.FAILED
        override suspend fun playAll(songs: List<Song>, start: Int, shuffle: Boolean, source: QueueSource) = false
        override suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource) = QueueAddResult.FAILED
        override suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource) = BulkQueueResult(0, 0, failed = true)
    }

    private companion object {
        const val COVER = "https://yt3.googleusercontent.com/road=w544-h544"
    }
}
