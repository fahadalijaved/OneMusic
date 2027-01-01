package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic.SongPage
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser.BrowseHeader
import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.UiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** Each case collects a page's whole flow over fakes that complete, and checks the states it went through. */
class OnlinePagesTest {

    @get:Rule val folder = TemporaryFolder()

    /** Work the test runs to the end: backgroundScope's is left out of advanceUntilIdle. Cancelled after each test. */
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stopWork() = scopes.forEach { it.cancel() }

    private fun TestScope.work() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }


    private fun song(id: String, art: String? = null) = Song(videoId = id, title = id, artist = "A", thumbnailUrl = art)

    private class Calls {
        var songs = 0
        var artist = 0
    }

    private fun fetchers(
        calls: Calls = Calls(),
        songs: suspend (String) -> Result<SongPage> = {
            Result.success(SongPage(listOf(song("s1"), song("s2", "own")), null, header = BrowseHeader("Header title", "Artist • Album • 2024", "header-art")))
        },
        more: suspend (String) -> Result<SongPage> = { Result.failure(IOException("none")) },
    ) = PageFetchers(
        songs = { calls.songs++; songs(it) },
        artist = {
            calls.artist++
            Result.success(ArtistPage(listOf(song("t1")), null, listOf(HomeShelf("Albums", listOf(ShelfItem("A", "", null, null, "MPREb_1")))), thumbnailUrl = "photo", name = "The Artist"))
        },
        more = more,
        all = { Result.success(listOf(song("x1"), song("x2", "own"))) },
    )

    private fun TestScope.cache() = OnlineCache(folder.root, work(), io = StandardTestDispatcher(testScheduler))

    private val List<PageState>.readyPages get() = filterIsInstance<PageState.Ready>()

    @Test
    fun `the whole of a playlist is every page of it, or nothing`() = runTest {
        // Twelve pages of songs, the seventh lost once on the way; one song is in it twice, as two entries.
        var lost = false
        fun page(n: Int) = SongPage(listOf(song("p$n"), song("same").copy(setVideoId = "entry$n")), if (n < 12) "${n + 1}" else null)
        val fetch = fetchers(songs = { Result.success(page(1)) }, more = { if (it == "7" && !lost) { lost = true; Result.failure(IOException()) } else Result.success(page(it.toInt())) })
        val all = OnlinePages(fetch, cache(), accountKey = { "a" }).whole("VLPL1", "cover").getOrThrow()
        assertEquals(24, all.size)
        assertEquals("cover", all.last().thumbnailUrl)
        val broken = fetchers(songs = { Result.success(page(1)) }, more = { if (it == "7") Result.failure(IOException()) else Result.success(page(it.toInt())) })
        assertTrue(OnlinePages(broken, cache(), accountKey = { "a" }).whole("VLPL1").isFailure)
        assertTrue(OnlinePages(fetch, cache(), accountKey = { "a" }, online = { false }).whole("VLPL1").isFailure)
        val gone = fetchers(songs = { Result.success(page(1)) }, more = { Result.success(if (it == "7") SongPage(emptyList(), "8") else page(it.toInt())) })
        assertEquals("a page whose songs are all gone is not the end", 22, OnlinePages(gone, cache(), accountKey = { "a" }).whole("VLPL1").getOrThrow().size)
    }

    @Test
    fun `an album shared as its playlist opens as the album`() = runTest {
        val asked = ArrayList<String>()
        val fetch = fetchers(songs = { asked += it; Result.success(SongPage(listOf(song("s1")), null, header = BrowseHeader("Views", "Album", null))) })
        fun pages(album: Result<String?>) = OnlinePages(fetch.copy(pageAt = { assertEquals("playlist?list=OLAK5uy_mm", it); album }), null, accountKey = { "a" })
        val page = pages(Result.success("MPREb_views")).open(OnlineTarget.of("VLOLAK5uy_mm")).toList().readyPages.last().page
        assertEquals(listOf("MPREb_views", BrowseType.ALBUM, "Views"), listOf(page.browseId, page.type, page.title))
        pages(Result.failure(IOException())).open(OnlineTarget.of("VLOLAK5uy_mm")).toList()
        assertEquals("else the playlist itself", listOf("MPREb_views", "VLOLAK5uy_mm"), asked)
    }

    @Test
    fun `a podcast shared as its playlist opens as the podcast`() = runTest {
        val asked = ArrayList<String>()
        val show = SongPage(listOf(song("e1")), null, header = BrowseHeader("The Archive", "Podcast", "cover"))
        fun pages(leads: String?, own: Result<SongPage> = Result.success(show), list: SongPage = SongPage(listOf(song("e1"), song("e2")), null)): OnlinePages {
            asked.clear()
            val fetch = fetchers(songs = { asked += it; if (it.startsWith("MPSP")) own else Result.success(list) })
            return OnlinePages(fetch.copy(pageAt = { asked += it; Result.success(leads) }), null, accountKey = { "a" })
        }
        suspend fun OnlinePages.shared() = open(OnlineTarget.of("VLPLx")).toList().readyPages.last().page
        val page = pages("MPSPPLx").shared()
        assertEquals(listOf("MPSPPLx", BrowseType.OTHER, "The Archive", "cover"), listOf(page.browseId, page.type, page.title, page.thumbnailUrl))
        assertEquals(listOf("VLPLx", "playlist?list=PLx", "MPSPPLx"), asked)
        // The podcast's page doesn't come, or it is none: the list as it is.
        assertEquals("VLPLx" to BrowseType.PLAYLIST, pages("MPSPPLx", own = Result.failure(IOException())).shared().let { it.browseId to it.type })
        assertEquals("VLPLx", pages("VLPLx").shared().browseId)
        // A playlist with a name asks nothing more.
        assertEquals("Mine", pages("MPSPPLx", list = SongPage(listOf(song("s")), null, header = BrowseHeader("Mine", "", null))).shared().title)
        assertEquals(listOf("VLPLx"), asked)
    }

    @Test
    fun `a channel's name leads to its page`() = runTest {
        val asked = ArrayList<String>()
        fun pages(leads: Result<String?>, online: Boolean = true) =
            OnlinePages(fetchers().copy(pageAt = { asked += it; leads }), null, accountKey = { "a" }, online = { online })
        assertEquals(OnlineTarget(BrowseType.ARTIST, "UCabc"), pages(Result.success("UCabc")).channel("@some.one"))
        pages(Result.success(null)).channel("@\u0641")
        assertEquals(listOf("@some.one", "@%D9%81"), asked)
        assertEquals(null, pages(Result.success(null)).channel("@nobody"))
        assertEquals(null, pages(Result.success("MPREb_1")).channel("@album"))
        assertEquals(null, pages(Result.failure(IOException())).channel("@lost"))
        val before = asked.size
        assertEquals(null, pages(Result.success("UCabc"), online = false).channel("@some.one"))
        assertEquals("nothing asked offline", before, asked.size)
    }

    @Test
    fun loadingCarriesTheTappedCardThenThePageFollows() = runTest {
        val pages = OnlinePages(fetchers(), null, { "a1" })
        val target = OnlineTarget.of("MPREb_1", title = "Card title", art = "card-art")
        val states = pages.open(target).toList()
        assertEquals(PageState.Loading(target), states.first())
        val ready = states.last() as PageState.Ready
        assertFalse(ready.filling)
        assertEquals("Card title", ready.page.title)
        assertEquals("card-art", ready.page.thumbnailUrl)
        assertEquals("Artist • Album • 2024", ready.page.subtitle)
        assertEquals(BrowseType.ALBUM, ready.page.type)
        // Rows without art take the page's cover; a row with its own keeps it.
        assertEquals(listOf("card-art", "own"), (ready.page.songs as UiState.Success).data.map { it.thumbnailUrl })
    }

    @Test
    fun anOpenByIdAloneTakesTheHeadersTitleAndCover() = runTest {
        val ready = OnlinePages(fetchers(), null, { "a1" }).open(OnlineTarget.of("VLPL1")).toList().last() as PageState.Ready
        assertEquals("Header title", ready.page.title)
        assertEquals("header-art", ready.page.thumbnailUrl)
        assertEquals(BrowseType.PLAYLIST, ready.page.type)
    }

    @Test
    fun anArtistIdOpensTheArtistPage() = runTest {
        val calls = Calls()
        val ready = OnlinePages(fetchers(calls), null, { "a1" })
            .open(OnlineTarget.of("UC0000000000000000000001", title = "Credit, Other", art = "track-art")).toList().last() as PageState.Ready
        assertEquals(1, calls.artist)
        assertEquals(0, calls.songs)
        assertEquals("The Artist", ready.page.title)
        assertEquals("photo", ready.page.thumbnailUrl)
        assertEquals(listOf("Albums"), ready.page.sections.map { it.title })
        assertEquals(BrowseType.ARTIST, ready.page.type)
    }

    @Test
    fun theFillInGrowsThePageThenSaysItIsDone() = runTest {
        val first = SongPage(listOf(song("s1"), song("s2")), "t1")
        val more = mapOf("t1" to SongPage(listOf(song("s2"), song("s3")), "t2"), "t2" to SongPage(listOf(song("s4")), null))
        val states = OnlinePages(fetchers(songs = { Result.success(first) }, more = { Result.success(more.getValue(it)) }), null, { "a1" })
            .open(OnlineTarget.of("VLPL1", title = "List", art = "cover")).toList()
        val ready = states.readyPages
        assertTrue(ready.first().filling)
        val last = ready.last()
        assertFalse(last.filling)
        assertEquals(listOf("s1", "s2", "s3", "s4"), (last.page.songs as UiState.Success).data.map { it.videoId })
        assertEquals("cover", (last.page.songs as UiState.Success).data.last().thumbnailUrl)
    }

    @Test
    fun twoOpensAtOnceShareOneRequest() = runTest {
        val calls = Calls()
        val gate = CompletableDeferred<Unit>()
        val pages = OnlinePages(fetchers(calls, songs = { gate.await(); Result.success(SongPage(listOf(song("s1")), null)) }), null, { "a1" })
        val target = OnlineTarget.of("MPREb_1", title = "T")
        val one = async { pages.open(target).toList() }
        val two = async { pages.open(target).toList() }
        advanceUntilIdle()
        gate.complete(Unit)
        assertTrue(one.await().last() is PageState.Ready)
        assertTrue(two.await().last() is PageState.Ready)
        assertEquals(1, calls.songs)
        // Once it has loaded, opening it again asks again.
        pages.open(target).toList()
        assertEquals(2, calls.songs)
    }

    @Test
    fun offlineAKeptPageIsShownAndWithoutOneItSaysOffline() = runTest {
        val cache = cache()
        cache.putPage(DetailPage("MPREb_1", "Kept", "", "kept-art", UiState.Success(listOf(song("k1"))), BrowseType.ALBUM), "a1")
        advanceUntilIdle()
        val pages = OnlinePages(fetchers(), cache, { "a1" }, online = { false })
        val kept = pages.open(OnlineTarget.of("MPREb_1", title = "Kept")).toList().last() as PageState.Ready
        assertTrue(kept.fromCache)
        assertEquals(listOf("k1"), (kept.page.songs as UiState.Success).data.map { it.videoId })
        assertEquals(PageState.Offline(OnlineTarget.of("MPREb_2")), pages.open(OnlineTarget.of("MPREb_2")).toList().last())
    }

    @Test
    fun aFailureWithAKeptPageKeepsItAndWithoutOneFails() = runTest {
        val cache = cache()
        cache.putPage(DetailPage("MPREb_1", "Kept", "", null, UiState.Success(listOf(song("k1"))), BrowseType.ALBUM), "a1")
        advanceUntilIdle()
        val pages = OnlinePages(fetchers(songs = { Result.failure(IOException("down")) }), cache, { "a1" })
        val states = pages.open(OnlineTarget.of("MPREb_1")).toList()
        val last = states.last() as PageState.Ready
        assertTrue(last.fromCache)
        assertFalse(last.filling)
        assertTrue(pages.open(OnlineTarget.of("MPREb_2")).toList().last() is PageState.Failed)
    }

    @Test
    fun anOpenedPageIsKeptForTheNextTime() = runTest {
        val cache = cache()
        OnlinePages(fetchers(), cache, { "a1" }).open(OnlineTarget.of("MPREb_1", title = "T", art = "a")).toList()
        advanceUntilIdle()
        assertEquals(listOf("s1", "s2"), cache.page("MPREb_1", "a1")!!.songs.map { it.videoId })
    }

    @Test
    fun allSongsBehindACardTakeItsArt() = runTest {
        val all = OnlinePages(fetchers(), null, { "a1" }).allSongs("VLPL1", "card-art").getOrThrow()
        assertEquals(listOf("card-art", "own"), all.map { it.thumbnailUrl })
    }
}
