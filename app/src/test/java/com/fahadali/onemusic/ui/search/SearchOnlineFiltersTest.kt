package com.fahadali.onemusic.ui.search

import com.fahadali.onemusic.engine.library.LibrarySort
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlainLetters
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.BrowseItem
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import com.fahadali.onemusic.engine.youtube.model.SearchResult
import com.fahadali.onemusic.ui.library.LibraryListsTest
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryLists
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The search page's YouTube Music tabs: which tabs there are (Your library only signed in, the online ones gone offline), All's
 * top result and kinds (videos after the rest, never twice), a tab's pages as its end comes into view with a spinner and Try again,
 * a tab already answered shown again without asking, and the kind first on a page's line.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchOnlineFiltersTest {

    private val lists = SearchLists(LibraryLists(LibraryListsTest.Words, PlainLetters, LibrarySort(Locale.ENGLISH)), SearchViewModelTest.Words)
    private val empty = LibraryState.Ready(emptyList(), emptyList(), emptyList(), emptyList(), 1, fromCache = false)

    private fun song(n: Int, title: String, video: Boolean = false) =
        Song(videoId = "vid${n.toString().padStart(8, '0')}", title = title, artist = "Band", thumbnailUrl = null, isVideo = video)

    private fun album(n: Int) = BrowseItem("MPREb_$n", "Album $n", "Album • Band • 2024", null, BrowseType.ALBUM)
    private fun artist(n: Int) = BrowseItem("UC$n", "Artist $n", "Artist • 1M monthly audience", null, BrowseType.ARTIST)

    private fun titles(items: List<LibraryItem>): List<String> = items.mapNotNull {
        when (it) {
            is LibraryItem.SongRow -> it.song.title
            is LibraryItem.OnlineRow -> it.page.title
            is LibraryItem.TopResult -> "*${it.title}"
            is LibraryItem.Section -> "[${it.label}]"
            is LibraryItem.SectionAction -> "[${it.label}]"
            is LibraryItem.Shelf -> "shelf:" + it.cards.joinToString(",") { c -> c.title }
            is LibraryItem.Spinner -> "~"
            is LibraryItem.Status -> "!${it.text}"
            is LibraryItem.Caption -> "{${it.text}}"
            else -> null
        }
    }

    private fun shown(input: SearchInput, online: OnlineResults, side: OnlineSide) = lists.results(input, empty, emptyList(), 1, online, Suggested.Hidden, side)

    @Test
    fun theTabsFollowTheConnectionAndTheAccount() {
        val input = SearchInput("blue", SearchFilter.LIBRARY, submitted = true)
        val out = shown(input, OnlineResults.Hidden, OnlineSide(available = true, connected = true, signedIn = false)).second
        assertEquals(
            listOf(SearchFilter.ALL, SearchFilter.PHONE, SearchFilter.SONGS, SearchFilter.VIDEOS, SearchFilter.ALBUMS, SearchFilter.ARTISTS, SearchFilter.PLAYLISTS),
            out.filters,
        )
        assertEquals("Your library is not there signed out: All", SearchFilter.ALL, out.shown)
        val signedIn = shown(input, OnlineResults.Hidden, OnlineSide(available = true, connected = true, signedIn = true)).second
        assertEquals(SearchFilter.LIBRARY, signedIn.filters.last())
        assertEquals(SearchFilter.LIBRARY, signedIn.shown)
        val offline = shown(input, OnlineResults.Offline, OnlineSide(available = true, connected = false, signedIn = true))
        assertEquals("offline the YouTube Music tabs are not there", listOf(SearchFilter.ALL, SearchFilter.PHONE), offline.second.filters)
        assertTrue(offline.second.disabled.isEmpty())
        assertEquals(SearchFilter.ALL, offline.second.shown)
        assertTrue("the caption alone is not a result", offline.first.items.isEmpty())
        val asking = shown(SearchInput("blue", SearchFilter.ALL, true), OnlineResults.Loading, OnlineSide(available = true)).first
        assertTrue("a spinner row while it is asked", asking.items.first() is LibraryItem.Spinner)
    }

    @Test
    fun allShowsTheTopResultThenEachKindAndNoSongTwice() {
        val answer = OnlineAnswer.ofAll(
            OnlineMusic.SearchPage(
                listOf(
                    SearchResult.TopTrack(song(1, "Top")),
                    SearchResult.Track(song(2, "Two")),
                    SearchResult.Browse(album(1)),
                    SearchResult.Browse(artist(1)),
                    SearchResult.Track(song(3, "Three")),
                ),
                null,
            ),
            videos = null,
        )
        val input = SearchInput("blue", SearchFilter.ALL, submitted = true)
        val side = OnlineSide(available = true)
        val pending = titles(shown(input, OnlineResults.Found("blue", SearchFilter.ALL, answer), side).first.items)
        assertEquals(listOf("*Top", "[SONGS]", "Two", "Three", "[VIDEOS]", "~", "[ARTISTS]", "shelf:Artist 1", "[ALBUMS]", "shelf:Album 1"), pending.drop(1))
        val videos = answer.copy(videos = listOf(song(3, "Three"), song(4, "Clip", video = true)), videosPending = false)
        val (model, summary) = shown(input, OnlineResults.Found("blue", SearchFilter.ALL, videos), side)
        val done = titles(model.items)
        assertEquals(listOf("[VIDEOS]", "Clip", "[ARTISTS]"), done.subList(done.indexOf("[VIDEOS]"), done.indexOf("[ARTISTS]") + 1))
        assertEquals("a video's line names it", "Video · Band", model.items.filterIsInstance<LibraryItem.SongRow>().last().subtitle)
        assertEquals(listOf("Two", "Three", "Clip"), model.onlineSongs.map { it.title })
        assertTrue(summary.online)
        val shows = model.items.filterIsInstance<LibraryItem.SectionAction>().associate { it.label to it.filter }
        assertEquals(SearchFilter.ALBUMS, shows["ALBUMS"])
        assertEquals("ids are unique", model.items.size, model.items.map { it.id }.toSet().size)
    }

    @Test
    fun aPageLineStartsWithItsKindOnce() {
        val answer = OnlineAnswer.ofRows(OnlineMusic.SearchPage(listOf(SearchResult.Browse(album(1)), SearchResult.Browse(artist(2))), null))
        val model = shown(SearchInput("blue", SearchFilter.ALBUMS, true), OnlineResults.Found("blue", SearchFilter.ALBUMS, answer), OnlineSide(true)).first
        assertEquals(
            listOf("ALBUM · Band · 2024", "ARTIST · 1M monthly audience"),
            model.items.filterIsInstance<LibraryItem.OnlineRow>().map { it.subtitle },
        )
    }

    /** A search whose tabs answer page by page, counting what is asked. */
    private class Paged : OnlineSongSearch {
        val pages = ArrayList<String>()
        val mores = ArrayList<String>()
        var failMore = false
        var hold: CompletableDeferred<Unit>? = null

        override suspend fun songs(query: String): Result<List<Song>> = Result.success(emptyList())

        override suspend fun page(query: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> {
            pages += "$query:${filter.name}"
            val rows = List(3) { SearchResult.Track(Song("p${filter.ordinal}r$it".padEnd(11, 'x'), "${filter.name} $it", "Band", null)) }
            return Result.success(OnlineMusic.SearchPage(rows, "token1"))
        }

        override suspend fun more(token: String, filter: OnlineSearchFilter): Result<OnlineMusic.SearchPage> {
            mores += token
            hold?.await()
            if (failMore) return Result.failure(java.io.IOException("refused"))
            val n = mores.size
            val rows = List(2) { SearchResult.Track(Song("m${n}r$it".padEnd(11, 'x'), "more $n.$it", "Band", null)) }
            return Result.success(OnlineMusic.SearchPage(rows, if (n < 2) "token${n + 1}" else null))
        }
    }

    @Test
    fun aTabPagesOnAsItsEndComesIntoViewWithASpinnerAndTryAgain() = runTest(StandardTestDispatcher()) {
        val search = Paged()
        val input = MutableStateFlow(SearchInput("blue", SearchFilter.SONGS, submitted = true))
        val more = MutableStateFlow(0)
        val retries = MutableStateFlow(0)
        var last: OnlineResults = OnlineResults.Hidden
        val job = launch {
            OnlineSearch.results(input, MutableStateFlow(true), MutableStateFlow(false), retries, more, search).collect { last = it }
        }
        advanceUntilIdle()
        val first = last as OnlineResults.Found
        assertEquals(3, first.answer.rows.size)
        val side = OnlineSide(available = true)
        val shownFirst = shown(input.value, first, side).first
        assertEquals("a spinner row at the end while there is more", SearchLists.MORE_SPINNER_ID, shownFirst.items.dropLast(1).last().id)

        search.hold = CompletableDeferred()
        more.value++
        runCurrent()
        assertTrue((last as OnlineResults.Found).answer.loadingMore)
        more.value++
        runCurrent()
        assertEquals("one next page at a time", 1, search.mores.size)
        search.hold!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(5, (last as OnlineResults.Found).answer.rows.size)

        search.hold = null
        search.failMore = true
        more.value++
        advanceUntilIdle()
        val failed = last as OnlineResults.Found
        assertTrue(failed.answer.moreFailed)
        val status = shown(input.value, failed, side).first.items.filterIsInstance<LibraryItem.Status>().single()
        assertEquals(SearchLists.MORE_STATUS_ID, status.id)
        assertEquals("More failed", status.text)

        search.failMore = false
        more.value++
        advanceUntilIdle()
        val done = last as OnlineResults.Found
        assertEquals(7, done.answer.rows.size)
        assertEquals(null, done.answer.continuation)
        assertFalse("no spinner once there is no more", shown(input.value, done, side).first.items.any { it is LibraryItem.Spinner })
        assertEquals(listOf("blue:SONGS"), search.pages)
        job.cancel()
    }

    @Test
    fun aTabAlreadyAnsweredShowsAgainWithoutAsking() = runTest(StandardTestDispatcher()) {
        val search = Paged()
        val input = MutableStateFlow(SearchInput("blue", SearchFilter.ALBUMS, submitted = true))
        val retries = MutableStateFlow(0)
        var last: OnlineResults = OnlineResults.Hidden
        val job = launch {
            OnlineSearch.results(input, MutableStateFlow(true), MutableStateFlow(true), retries, MutableStateFlow(0), search).collect { last = it }
        }
        advanceUntilIdle()
        input.value = input.value.copy(filter = SearchFilter.ARTISTS)
        advanceUntilIdle()
        input.value = input.value.copy(filter = SearchFilter.ALBUMS)
        advanceUntilIdle()
        assertEquals(SearchFilter.ALBUMS, (last as OnlineResults.Found).filter)
        assertEquals(listOf("blue:ALBUMS", "blue:ARTISTS"), search.pages)
        input.value = input.value.copy(filter = SearchFilter.PHONE)
        advanceUntilIdle()
        assertEquals("the phone's tab asks nothing", OnlineResults.Hidden, last)
        input.value = SearchInput("blues", SearchFilter.ALBUMS, submitted = true)
        advanceUntilIdle()
        assertEquals("new words ask again", "blues:ALBUMS", search.pages.last())
        retries.value++
        advanceUntilIdle()
        assertEquals("Try again asks again", 4, search.pages.size)
        job.cancel()
    }

    @Test
    fun yourLibraryAsksNothingSignedOut() = runTest(StandardTestDispatcher()) {
        val search = Paged()
        var last: OnlineResults = OnlineResults.Loading
        val job = launch {
            OnlineSearch.results(
                MutableStateFlow(SearchInput("blue", SearchFilter.LIBRARY, submitted = true)), MutableStateFlow(true), MutableStateFlow(false),
                MutableStateFlow(0), MutableStateFlow(0), search,
            ).collect { last = it }
        }
        advanceUntilIdle()
        assertEquals(OnlineResults.Hidden, last)
        assertTrue(search.pages.isEmpty())
        job.cancel()
    }

    @Test
    fun nothingFoundAnywhereIsNoResult() {
        val input = SearchInput("zebra", SearchFilter.ALL, submitted = true)
        val (model, summary) = shown(input, OnlineResults.Found("zebra", SearchFilter.ALL, OnlineAnswer()), OnlineSide(available = true))
        assertTrue(model.items.isEmpty())
        assertFalse("the page shows its empty state", summary.hasResults)
        val asking = shown(input, OnlineResults.Loading, OnlineSide(available = true)).second
        assertTrue("still asking is not nothing", asking.hasResults)
    }
}
