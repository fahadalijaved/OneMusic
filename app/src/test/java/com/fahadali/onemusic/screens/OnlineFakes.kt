package com.fahadali.onemusic.screens

import android.graphics.Bitmap
import android.graphics.Canvas

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.fahadali.onemusic.engine.account.ACCOUNT_STATE
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.youtube.explore.ExploreFetchers
import com.fahadali.onemusic.engine.youtube.explore.OnlineExplore
import com.fahadali.onemusic.engine.youtube.home.HomeFetchers
import com.fahadali.onemusic.engine.youtube.home.HomeSnapshot
import com.fahadali.onemusic.engine.youtube.home.HomeSnapshots
import com.fahadali.onemusic.engine.youtube.home.OnlineHome
import com.fahadali.onemusic.engine.youtube.model.HomeFeed
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.account.FakeAccounts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import java.io.IOException

/**
 * YouTube Music for screen tests, with no network: a home feed of made-up shelves (no real ids, titles or people), the account and
 * the network as a test sets them, and pictures as solid colours (a fake image loader answers every web address; nothing is
 * fetched). [install] puts them in the app's graph before a screen starts.
 */
object OnlineFakes {

    /** How the home feed answers. */
    enum class Feed {
        /** The made-up shelves. */
        SHELVES,

        /** Never answers (still loading). */
        HANGS,

        /** Fails (as with no network). */
        FAILS,

        /** Answers with nothing. */
        EMPTY,
    }

    private fun song(n: Int, title: String, artist: String) =
        ShelfItem(title, "$artist • Album $n", "https://lh3.googleusercontent.com/fake-song-$n=w120-h120", "vid%08d".format(n), null)

    private fun album(n: Int, title: String, artist: String) =
        ShelfItem(title, "Album • $artist", "https://lh3.googleusercontent.com/fake-album-$n=w226-h226", null, "MPREb_fake%05d".format(n))

    private fun playlist(n: Int, title: String) =
        ShelfItem(title, "Playlist • OneMusic", "https://lh3.googleusercontent.com/fake-list-$n=w226-h226", null, "VLPLfake%06d".format(n))

    private fun artist(n: Int, name: String) =
        ShelfItem(name, "Artist", "https://lh3.googleusercontent.com/fake-artist-$n=w226-h226", null, "UC000000000000000000%04d".format(n))

    private fun video(n: Int, title: String, artist: String) =
        ShelfItem(title, "$artist • 1.2M views", "https://i.ytimg.com/vi/vfake$n/hqdefault.jpg", "vfk%08d".format(n), null, isVideo = true)

    private val SONGS = listOf(
        "Paper Lanterns" to "The Quiet Hours", "Low Tide" to "Marlow Fen", "Glasshouse" to "Ada Mire", "Northbound" to "Kestrel Lane",
        "Slow Bloom" to "Juniper Vale", "Static Hearts" to "The Pale Coast", "After Rain" to "Ada Mire", "Ember" to "Ottoline",
        "Satellite Sky" to "Marlow Fen", "Halflight" to "The Quiet Hours", "Copper Moon" to "Rowan Field", "Drift" to "Kestrel Lane",
    )

    /** What YouTube Music lists under Related, made up: songs like it, playlists, artists. */
    fun related(): List<HomeShelf> = listOf(
        HomeShelf("You might also like", SONGS.drop(1).mapIndexed { i, (t, a) -> song(i + 40, t, a) }, layout = ShelfLayout.LIST),
        HomeShelf("Recommended playlists", listOf("Harbour evenings", "Slow drives", "Rain on glass", "Quiet mornings").mapIndexed { i, t -> playlist(i + 40, t) }),
        HomeShelf("Similar artists", listOf("Marlow Fen", "Ada Mire", "Kestrel Lane", "Ottoline").mapIndexed { i, n -> artist(i + 40, n) }),
    )

    /** The made-up feed: quick picks, mixes, albums, artists, music videos. */
    fun shelves(): List<HomeShelf> = listOf(
        HomeShelf("Quick picks", SONGS.mapIndexed { i, (t, a) -> song(i + 1, t, a) }, layout = ShelfLayout.LIST),
        HomeShelf(
            "Mixed for you",
            listOf("My Mix 1", "My Mix 2", "Discover Mix", "New Release Mix", "Chill Mix", "Focus Mix", "Workout Mix", "Replay Mix")
                .mapIndexed { i, t -> playlist(i + 1, t) },
        ),
        HomeShelf(
            "Albums for you",
            listOf("Harbour Lights" to "Marlow Fen", "Field Notes" to "Ada Mire", "Long Way Round" to "Kestrel Lane",
                "Small Hours" to "The Quiet Hours", "Bright Water" to "Juniper Vale", "Northern Line" to "Rowan Field",
                "Velvet Static" to "The Pale Coast", "Afterglow" to "Ottoline")
                .mapIndexed { i, (t, a) -> album(i + 1, t, a) },
            moreBrowseId = "FEmusic_fake_more",
        ),
        HomeShelf(
            "Artists you might like",
            listOf("Ada Mire", "Marlow Fen", "Kestrel Lane", "Juniper Vale", "Ottoline", "Rowan Field").mapIndexed { i, n -> artist(i + 1, n) },
        ),
        HomeShelf(
            "Music videos for you",
            listOf("Low Tide" to "Marlow Fen", "Glasshouse" to "Ada Mire", "Ember" to "Ottoline", "Drift" to "Kestrel Lane")
                .mapIndexed { i, (t, a) -> video(i + 1, t, a) },
            layout = ShelfLayout.VIDEO,
        ),
    )

    /** The made-up feed with two short song shelves first (one song, two songs), as YouTube sometimes sends them. */
    fun shortShelves(): List<HomeShelf> = listOf(
        HomeShelf("Trending", listOf(song(21, "Northern Lights", "Ada Mire")), layout = ShelfLayout.LIST),
        HomeShelf("New from artists you follow", listOf(song(22, "Tidewater", "Marlow Fen"), song(23, "Low Sun", "Ottoline")), layout = ShelfLayout.LIST),
    ) + shelves()

    /** The feed's own moods, as YouTube sends them. */
    private val MOODS = listOf("Relax", "Energise", "Workout", "Focus", "Commute", "Sleep").map { MoodGenre(it, "FEmusic_home", "mood-$it") }

    /** A home feed on fakes: [feed] answers with [feedShelves]; [kept] is the copy kept from before (shown first). */
    fun home(feed: Feed, kept: List<HomeShelf>? = null, feedShelves: List<HomeShelf> = shelves(), moods: List<MoodGenre> = emptyList()): OnlineHome {
        val shelves = feedShelves
        val fetchers = HomeFetchers(
            home = {
                when (feed) {
                    Feed.SHELVES -> Result.success(HomeFeed(shelves, continuation = null, moods = moods))
                    Feed.HANGS -> awaitCancellation()
                    Feed.FAILS -> Result.failure(IOException("no network in tests"))
                    Feed.EMPTY -> Result.success(HomeFeed(emptyList(), continuation = null))
                }
            },
            recents = { Result.success(null) },
            supplement = { Result.success(emptyList()) },
            more = { Result.failure(IOException("no more in tests")) },
            mood = { Result.success(shelves().drop(1)) },
            supplementIds = emptyList(),
        )
        val snapshots = kept?.let { list ->
            object : HomeSnapshots {
                override suspend fun read(account: String) = HomeSnapshot(list, savedAt = 1_700_000_000_000L)
                override fun write(account: String, shelves: List<HomeShelf>, moods: List<MoodGenre>) = Unit
            }
        }
        return OnlineHome(fetchers, snapshots, CoroutineScope(SupervisorJob() + Dispatchers.Default), accountKey = { "test" })
    }

    /** Explore on fakes: the made-up shelves as its feed, no moods. */
    fun explore(feed: Feed = Feed.SHELVES): OnlineExplore {
        val fetchers = ExploreFetchers(
            moods = { if (feed == Feed.FAILS) Result.failure(IOException("no network in tests")) else Result.success(emptyList()) },
            supplement = {
                when (feed) {
                    Feed.SHELVES -> Result.success(shelves().drop(1))
                    Feed.HANGS -> awaitCancellation()
                    else -> Result.success(emptyList())
                }
            },
            artwork = { _, _ -> Result.success(null) },
            moodShelves = { _, _ -> Result.success(emptyList()) },
            mixes = { Result.success(emptyList()) },
            supplementIds = listOf("FEmusic_fake_explore"),
        )
        return OnlineExplore(fetchers, null, CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    /**
     * Puts the fakes in the app's graph: the home feed and Explore, the account ([account], also as the app's running state, once
     * the stored accounts have been read), the network ([offline]), and the picture loader.
     */
    fun install(
        feed: Feed = Feed.SHELVES,
        kept: List<HomeShelf>? = null,
        account: AccountState = AccountState.SignedOut,
        offline: Boolean = false,
        feedShelves: List<HomeShelf> = shelves(),
        moods: List<MoodGenre> = MOODS,
    ) {
        val graph = Screens.app().graph
        graph.onlineHome = home(feed, kept, feedShelves, moods)
        graph.onlineExplore = explore()
        graph.onlineCharts = { Result.failure(IOException("no network in tests")) }
        graph.onlineShelfMore = { _, _ -> Result.failure(IOException("no network in tests")) }
        graph.accounts = FakeAccounts(account)
        // The app reads its stored accounts as it starts: the state set here must come after that, or it would be replaced.
        Screens.settleUntil(5_000) { graph.accountManager.state.value !is AccountState.Restoring }
        graph.runtime[ACCOUNT_STATE] = account
        graph.runtime[NETWORK_STATE] = if (offline) NetworkState.OFFLINE else NetworkState.UNMETERED
        images()
        // Nothing plays offline unless a test says so (OfflineFakes again after it sets the downloads).
        OfflineFakes.install()
    }

    /** Made-up liked songs of the account (Liked Music's first page). */
    fun likedSongs(): List<com.fahadali.onemusic.engine.model.Song> = SONGS.take(6).mapIndexed { i, (t, a) ->
        com.fahadali.onemusic.engine.model.Song(
            "vlk%08d".format(i + 1), t, a, "https://lh3.googleusercontent.com/fake-like-${i + 1}=w120-h120", durationText = "3:${10 + i * 7}",
        )
    }

    /** Made-up playlists of the account's library. */
    fun libraryPlaylists(): List<ShelfItem> = listOf(
        "Bedroom pop" to "Playlist • Alex • 34 songs", "Sunday morning" to "Playlist • Alex • 12 songs", "Gym" to "Playlist • Alex • 58 songs",
    ).mapIndexed { i, (t, sub) -> ShelfItem(t, sub, "https://lh3.googleusercontent.com/fake-mine-${i + 1}=w226-h226", null, "VLPLmine%06d".format(i + 1)) }

    /**
     * The account's library on fakes (its likes and playlists), pulled at once for the signed-in account in the graph. Call after
     * [install] with an account.
     */
    fun library(offline: Boolean = false) {
        val graph = Screens.app().graph
        val fetchers = com.fahadali.onemusic.engine.youtube.library.LibraryFetchers(
            library = {
                Result.success(
                    com.fahadali.onemusic.engine.youtube.model.LibraryPage(
                        likedSongs(), emptyList(), listOf(HomeShelf(com.fahadali.onemusic.engine.youtube.OnlineMusic.PLAYLISTS_SHELF, libraryPlaylists())),
                    ),
                )
            },
            more = { null },
        )
        val dir = java.io.File(Screens.app().cacheDir, "fake-library").apply { deleteRecursively() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        graph.onlineLibrary = com.fahadali.onemusic.engine.youtube.library.OnlineLibrary(
            fetchers, com.fahadali.onemusic.engine.youtube.cache.OnlineCache(dir, scope),
            // The account the fakes set (the real account manager stays signed out in tests).
            graph.runtime.account, scope, online = { !offline },
        )
        graph.onlineLibrary.refresh()
        Screens.settleUntil(5_000) { graph.onlineLibrary.state.value.playlists.isNotEmpty() || offline }
    }

    /** Every web picture is a solid colour (one per address), decoded at once: nothing goes to the network. */
    @OptIn(DelicateCoilApi::class)
    fun images() {
        val app = Screens.app()
        val loader = ImageLoader.Builder(app)
            .components { add(SolidColours) }
            .build()
        SingletonImageLoader.setUnsafe(loader)
    }

    private object SolidColours : Interceptor {
        private val palette = intArrayOf(
            0xFF5B7DB1.toInt(), 0xFFB1745B.toInt(), 0xFF6A9F72.toInt(), 0xFF9A6AB0.toInt(), 0xFFC2A24E.toInt(), 0xFF4E9DA6.toInt(),
            0xFFB05B7D.toInt(), 0xFF7F8C8D.toInt(),
        )

        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val data = chain.request.data.toString()
            if (!data.startsWith("http")) return chain.proceed()
            val bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(palette[Math.floorMod(data.hashCode(), palette.size)])
            return SuccessResult(image = bitmap.asImage(), request = chain.request, dataSource = DataSource.MEMORY)
        }

        private const val SIDE = 64
    }

}
