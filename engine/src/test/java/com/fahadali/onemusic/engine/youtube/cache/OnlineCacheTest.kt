package com.fahadali.onemusic.engine.youtube.cache

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.AccountSummary
import com.fahadali.onemusic.engine.account.YouTubeProfile
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.explore.ChartsPage
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.DetailPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Settled values only: the writes run on a test dispatcher and every check comes after the virtual clock has run them. */
class OnlineCacheTest {

    @get:Rule val folder = TemporaryFolder()

    /** Work the test runs to the end: backgroundScope's is left out of advanceUntilIdle. Cancelled after each test. */
    private val scopes = mutableListOf<CoroutineScope>()

    @After
    fun stopWork() = scopes.forEach { it.cancel() }

    private fun TestScope.work() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }


    private val art = "https://lh3.googleusercontent.com/synthetic-cover=w120-h120-l90-rj"
    private val still = "https://i.ytimg.com/vi/syn00000001/hqdefault.jpg"

    private fun TestScope.cache() = OnlineCache(
        folder.root,
        work(),
        io = StandardTestDispatcher(testScheduler),
        artPx = 432,
        rowArtPx = 144,
        clock = { testScheduler.currentTime },
    )

    private fun card(id: String, video: Boolean = false) =
        ShelfItem("Card $id", "Album • 2024", if (video) still else art, if (video) id else null, if (video) null else id, isVideo = video)

    private fun song(id: String) = Song(
        videoId = id, title = "Song $id", artist = "Synthetic Artist", thumbnailUrl = art, durationText = "3:30",
        artistId = "UC0000000000000000000001", albumId = "MPREb_1", albumName = "First", setVideoId = "set-$id",
    )

    private val shelves = listOf(
        HomeShelf("Albums", listOf(card("MPREb_1"), card("MPREb_2")), subtitle = "For you", moreBrowseId = "more", layout = ShelfLayout.CARDS),
        HomeShelf("Videos", listOf(card("syn00000001", video = true)), layout = ShelfLayout.VIDEO),
    )

    @Test
    fun everyFeedRoundTripsThroughItsFile() = runTest {
        val first = cache()
        first.putHome("a1", shelves)
        val page = DetailPage("MPREb_1", "First", "Synthetic Artist • Album • 2024", art, UiState.Success(listOf(song("syn00000002"))), BrowseType.ALBUM, description = "About")
        first.putPage(page, "a1")
        first.putLibrary("a1", listOf(song("syn00000003")), true, emptyList(), listOf(UserPlaylist("PL1", "Mine", "12 songs", art)), shelves.take(1))
        first.putExplore(listOf(MoodGenreSection("Moods", listOf(MoodGenre("Chill", "FEmusic_moods_and_genres_category", "p1", art, 42L)))), shelves.take(1))
        first.putCharts(ChartsPage(shelves, emptyList(), "US"))
        advanceUntilIdle()

        val second = cache()
        val home = second.home("a1")!!
        assertEquals(listOf("Albums", "Videos"), home.shelves.map { it.title })
        val read = home.shelves.map { it.toModel() }
        assertEquals(shelves[0].copy(items = shelves[0].items.map { it.copy(thumbnailUrl = art.replace("w120-h120", "w432-h432")) }), read[0])
        // A video still is kept as YouTube gave it.
        assertEquals(still, read[1].items[0].thumbnailUrl)
        assertTrue(read[1].items[0].isVideo)

        val kept = second.page("MPREb_1", "a1")!!.toModel()
        assertEquals("First", kept.title)
        assertEquals(BrowseType.ALBUM, kept.type)
        assertEquals("About", kept.description)
        val keptSong = (kept.songs as UiState.Success).data.single()
        assertEquals(song("syn00000002").copy(thumbnailUrl = art.replace("w120-h120", "w144-h144")), keptSong)

        val library = second.library("a1")!!
        assertEquals(listOf("syn00000003"), library.liked.map { it.videoId })
        assertTrue(library.likedComplete)
        assertEquals("PL1", library.playlists.single().toModel().playlistId)

        val explore = second.explore()!!
        assertEquals(42L, explore.sections.single().moods.single().toModel().stripeColor)
        assertEquals(listOf("Albums", "Videos"), second.charts("US")!!.shelves.map { it.title })
    }

    @Test
    fun accountsAreKeptApart() = runTest {
        val cache = cache()
        cache.putHome("a1", shelves)
        cache.putLibrary("a1", listOf(song("syn00000003")), false, emptyList(), emptyList(), emptyList())
        cache.putPage(DetailPage("VLPL1", "Mine", "", null, UiState.Success(emptyList())), "a1")
        advanceUntilIdle()
        assertNull(cache.home("a2"))
        assertNull(cache.library("a2"))
        assertNull(cache.page("VLPL1", "a2"))
        assertTrue(File(folder.root, "online-library-a1.json").exists())
        assertFalse(File(folder.root, "online-library-a2.json").exists())
    }

    @Test
    fun forgettingAnAccountLeavesNothingOfIt() = runTest {
        val cache = cache()
        cache.putHome("a1", shelves)
        cache.putLibrary("a1", listOf(song("syn00000003")), false, emptyList(), emptyList(), emptyList())
        cache.putPage(DetailPage("VLPL1", "Mine", "", null, UiState.Success(emptyList())), "a1")
        cache.putPage(DetailPage("VLPL2", "Theirs", "", null, UiState.Success(emptyList())), "a2")
        advanceUntilIdle()
        cache.forget("a1")
        advanceUntilIdle()
        assertFalse(File(folder.root, "online-library-a1.json").exists())
        val fresh = cache()
        assertNull(fresh.home("a1"))
        assertNull(fresh.library("a1"))
        assertNull(fresh.page("VLPL1", "a1"))
        assertNotNull(fresh.page("VLPL2", "a2"))
    }

    @Test
    fun aPutStillInItsWriteWindowCannotBringAForgottenAccountBack() = runTest {
        val cache = cache()
        cache.putHome("a1", shelves)
        cache.forget("a1")
        advanceUntilIdle()
        assertNull(cache().home("a1"))
    }

    @Test
    fun aFileThatDoesNotParseIsMovedAsideAndReadsAsNothing() = runTest {
        File(folder.root, OnlineCache.HOME_FILE).writeText("{ not json")
        val cache = cache()
        assertNull(cache.home("a1"))
        assertTrue(folder.root.listFiles()!!.any { it.name.startsWith(OnlineCache.HOME_FILE + ".bad-") })
        assertNull(cache.explore())
        assertNull(cache.page("x", "a1"))
    }

    @Test
    fun writesComeAtMostOncePerWindow() = runTest {
        val cache = cache()
        repeat(5) { cache.putHome("a1", listOf(HomeShelf("Shelf $it", listOf(card("MPREb_$it"))))) }
        advanceTimeBy(OnlineCache.WRITE_WINDOW_MS - 1)
        assertFalse(File(folder.root, OnlineCache.HOME_FILE).exists())
        assertEquals("Shelf 4", cache.home("a1")!!.shelves.single().title)
        advanceUntilIdle()
        assertEquals(1, cache.writes)
        assertEquals("Shelf 4", cache().home("a1")!!.shelves.single().title)
    }

    @Test
    fun onlyTheFirstPageAndTheNewestPagesAreKept() = runTest {
        val cache = cache()
        cache.putHome("a1", List(20) { i -> HomeShelf("S$i", List(30) { card("MPREb_${i}_$it") }) })
        repeat(OnlineCache.PAGES + 2) { cache.putPage(DetailPage("VLPL$it", "P$it", "", null, UiState.Success(List(60) { n -> song("s$it-$n") })), "a1") }
        advanceUntilIdle()
        val home = cache.home("a1")!!
        assertEquals(OnlineCache.HOME_SHELVES, home.shelves.size)
        assertEquals(OnlineCache.SHELF_CARDS, home.shelves[0].cards.size)
        assertNull(cache.page("VLPL0", "a1"))
        assertEquals(OnlineCache.PAGE_SONGS, cache.page("VLPL25", "a1")!!.songs.size)
    }

    @Test
    fun noSecretOrPersonalDetailIsWritten() = runTest {
        val cache = cache()
        val signedIn = AccountState.SignedIn(
            account = AccountSummary("login-1", "Some Person", "someone@example.com", null),
            profile = YouTubeProfile("profile-1", "Some Person", dataSyncId = "sync-1"),
            profiles = emptyList(),
            accounts = emptyList(),
        )
        val key = AccountKeys.of(signedIn)
        assertTrue(key.matches(Regex("[0-9a-f]{16}")))
        assertEquals(AccountKeys.ANON, AccountKeys.of(AccountState.SignedOut))
        cache.putHome(key, shelves)
        cache.putLibrary(key, listOf(song("syn00000003")), false, listOf(song("syn00000004")), emptyList(), shelves)
        cache.putPage(DetailPage("VLPL1", "Mine", "", art, UiState.Success(listOf(song("syn00000005")))), key)
        advanceUntilIdle()
        val forbidden = listOf(
            Regex("""(?i)"(visitorData|poToken|datasyncId|delegatedSessionId|cookie|email)"\s*:\s*"[^"]+""""),
            Regex("""(?i)\b(SAPISID|__Secure-[0-9A-Z]+PSID|SID|HSID|SSID|APISID|LOGIN_INFO)="""),
            Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""),
            Regex("""(?i)SAPISIDHASH"""),
            Regex("""Some Person|sync-1|login-1|profile-1"""),
        )
        val files = folder.root.listFiles()!!.filter { it.isFile }
        assertEquals(3, files.size)
        for (file in files) {
            assertFalse(file.name, forbidden.last().containsMatchIn(file.name))
            val text = file.readText()
            for (pattern in forbidden) assertEquals("${file.name}: ${pattern.pattern}", emptyList<String>(), pattern.findAll(text).map { it.value }.toList())
        }
    }
}
