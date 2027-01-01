package com.fahadali.onemusic.screens

import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.OfflineReady
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.cache.OnlineCache
import com.fahadali.onemusic.engine.youtube.explore.ChartsPage
import com.fahadali.onemusic.engine.youtube.explore.ExploreFetchers
import com.fahadali.onemusic.engine.youtube.explore.OnlineExplore
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.KeyedMix
import com.fahadali.onemusic.engine.youtube.model.LibraryState
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.ShelfLayout
import com.fahadali.onemusic.engine.youtube.model.SubscriptionState
import com.fahadali.onemusic.engine.youtube.pages.OnlinePages
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageFetchers
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.account.FakeAccounts
import com.fahadali.onemusic.ui.browse.BrowseKind
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * The online album, artist and playlist pages, and the pages of cards (Explore, Charts, Moods & genres, a mood, New releases, Mixes),
 * on made-up pages; shared by the picture classes. Nothing goes to the network.
 */
object OnlinePageScreens {

    private const val ALBUM_ID = "MPREb_screens0001"
    private const val ARTIST_ID = "UC0000000000000000screens"
    private const val PLAYLIST_ID = "VLPLscreens000001"

    private fun art(name: String) = "https://lh3.googleusercontent.com/fake-$name=w544-h544"

    private val TRACKS = listOf(
        "Low Tide" to "3:40", "Glasshouse" to "4:02", "Northbound" to "2:58", "Paper Lanterns" to "3:31", "Slow Bloom" to "4:15",
        "Copper Moon" to "3:07", "Halflight" to "5:12", "After Rain" to "3:44", "Drift" to "2:49", "Satellite Sky" to "4:20",
        "Static Hearts" to "3:18", "Ember" to "3:55",
    )

    private fun songs(prefix: String, artist: String = "Marlow Fen", album: String? = "Harbour Lights") =
        TRACKS.mapIndexed { i, (title, length) ->
            Song(
                "%s%07d".format(prefix.take(4).padEnd(4, 'x'), i), title, artist, art("$prefix-$i"), durationText = length,
                albumId = ALBUM_ID.takeIf { album != null }, albumName = album,
            )
        }

    private fun item(n: Int, title: String, subtitle: String, browseId: String? = null, videoId: String? = null, video: Boolean = false) =
        ShelfItem(title, subtitle, if (video) "https://i.ytimg.com/vi/vscreen$n/hqdefault.jpg" else art("card-$n"), videoId, browseId, isVideo = video)

    private fun albums(by: String) = listOf("Field Notes", "Long Way Round", "Small Hours", "Bright Water", "Northern Line", "Afterglow")
        .mapIndexed { i, t -> item(i, t, "Album • 202${i % 5}", browseId = "MPREb_more%05d".format(i)) }

    private val albumHeader = InnertubeParser.BrowseHeader("Harbour Lights", "Album • Marlow Fen • 2024", art("album"))

    private fun albumPage(owned: Boolean = false) = OnlineMusic.SongPage(
        songs("alb"), null,
        header = albumHeader,
        sections = listOf(HomeShelf("More by Marlow Fen", albums("Marlow Fen"))),
        artistId = ARTIST_ID,
        footer = "April 12, 2024\n12 songs, 46 minutes\n© 2024 Lantern Records",
        owned = owned.takeIf { it },
    )

    private fun playlistPage(owned: Boolean) = OnlineMusic.SongPage(
        songs("pls", album = null).mapIndexed { i, s -> s.copy(artist = listOf("Marlow Fen", "Ada Mire", "Kestrel Lane")[i % 3]) },
        null,
        header = InnertubeParser.BrowseHeader("Evening Drive", "Playlist • Alex • 2024", art("playlist")),
        library = if (owned) null else LibraryState(PLAYLIST_ID.removePrefix("VL"), saved = false),
        owned = owned,
    )

    private val artistPage = ArtistPage(
        songs = songs("art"),
        moreSongsBrowseId = "VLOLAKscreens",
        sections = listOf(
            HomeShelf("Albums", albums("Marlow Fen")),
            HomeShelf("Singles", listOf("Ember", "Drift", "Static Hearts", "Copper Moon").mapIndexed { i, t -> item(10 + i, t, "Single • 2023", browseId = "MPREb_single%04d".format(i)) }),
            HomeShelf(
                "Videos",
                listOf("Low Tide", "Glasshouse", "Northbound").mapIndexed { i, t -> item(20 + i, t, "Marlow Fen • 2.1M views", videoId = "vscr%07d".format(i), video = true) },
                layout = ShelfLayout.VIDEO,
            ),
            HomeShelf("Fans might also like", listOf("Ada Mire", "Kestrel Lane", "Juniper Vale", "Ottoline").mapIndexed { i, n -> item(30 + i, n, "Artist", browseId = "UC00000000000000000fans%02d".format(i)) }),
        ),
        thumbnailUrl = art("artist"),
        name = "Marlow Fen",
        monthlyListenerCount = "1.2M monthly listeners",
        subscription = SubscriptionState(ARTIST_ID, subscribed = false),
    )

    /** The pages on fakes: [hang] never answers; [fails] fails every fetch. */
    private fun pages(cache: OnlineCache? = null, hang: Boolean = false, fails: Boolean = false, ownedPlaylist: Boolean = false, online: Boolean = true, restHangs: Boolean = false) =
        OnlinePages(
            PageFetchers(
                songs = { id ->
                    if (hang) awaitCancellation()
                    when {
                        fails -> Result.failure(IOException("no network in screens"))
                        id.startsWith("VL") -> Result.success(playlistPage(ownedPlaylist).let { if (restHangs) it.copy(continuation = "rest") else it })
                        else -> Result.success(albumPage())
                    }
                },
                artist = { if (hang) awaitCancellation(); if (fails) Result.failure(IOException("no network")) else Result.success(artistPage) },
                more = { if (restHangs) awaitCancellation(); Result.failure(IOException("no more")) },
                all = { Result.failure(IOException("no all")) },
            ),
            cache,
            accountKey = { "screens" },
            online = { online },
        )

    private fun detail(name: String, target: OnlineTarget, seed: () -> Unit, signedIn: Boolean = true, then: (OnlineDetailFragment) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        if (signedIn) OnlineFakes.install(account = FakeAccounts.signedIn()) else OnlineFakes.install()
        seed()
        Pages.on<OnlineDetailFragment>(OnlineDetailFragment.page(target)) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1500)
            then(page)
            println("SCREENS $name: ${Screens.texts(page.requireView())}")
            Screens.shot(a, name)
        }
    }

    private val album = OnlineTarget(BrowseType.ALBUM, ALBUM_ID, title = "Harbour Lights", art = art("album"))
    private val artist = OnlineTarget(BrowseType.ARTIST, ARTIST_ID, title = "Marlow Fen", art = art("artist"))
    private val playlist = OnlineTarget(BrowseType.PLAYLIST, PLAYLIST_ID, title = "Evening Drive", art = art("playlist"))

    fun albumOnline() = detail("album-online", album, { Screens.app().graph.onlinePages = pages() })

    fun albumCollapsed() = detail("album-online-collapsed", album, { Screens.app().graph.onlinePages = pages() }) { page ->
        page.frame.setExpanded(false, false)
        val list = page.find<RecyclerView>(R.id.library_list)
        (list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(6, 0)
        Screens.settle(800)
    }

    /** Songs of a YouTube Music album selected: the count, the check boxes and the actions; Back ends it. */
    fun albumSelecting() = detail("album-online-selecting", album, { Screens.app().graph.onlinePages = pages() }) { page ->
        val list = page.find<RecyclerView>(R.id.library_list)
        val bar = page.requireActivity().findViewById<android.view.View>(R.id.edit_bar)
        fun rows() = (0 until list.childCount).map(list::getChildAt).filter { it.findViewById<android.view.View>(R.id.row_more)?.isShown == true || bar.isShown && it.isLongClickable }
        rows().first().performLongClick()
        Screens.settle(800)
        assertTrue("the actions show", bar.isShown)
        page.requireActivity().onBackPressedDispatcher.onBackPressed()
        Screens.settle(800)
        assertTrue("Back ends it", !bar.isShown)
        rows().first().performLongClick()
        Screens.settle(800)
        rows().drop(1).take(2).forEach { it.performClick() }
        Screens.settle(800)
        assertEquals(3, androidx.lifecycle.ViewModelProvider(page)[com.fahadali.onemusic.ui.youtube.OnlineDetailViewModel::class.java].selectedSongs().size)
    }

    /** The album page's Download action: [state] "off", "running" (3 of 12 here, the 4th coming in) or "done". */
    fun albumDownload(state: String) = detail("album_page_download_$state", album, {
        Screens.app().graph.onlinePages = pages()
        DownloadsScreens.install(DownloadsScreens.albumPort(songs("alb").map { it.videoId }, state))
    })

    fun artistOnline() = detail("artist-online", artist, { Screens.app().graph.onlinePages = pages() })

    fun playlistOnline() = detail("playlist-online", playlist, { Screens.app().graph.onlinePages = pages() })

    /** Without an account: Save, tapped, keeps the playlist on the phone. */
    fun playlistSavedHere() = detail("playlist-online-saved-here", playlist, { Screens.app().graph.onlinePages = pages() }, signedIn = false) { page ->
        val model = androidx.lifecycle.ViewModelProvider(page)[com.fahadali.onemusic.ui.youtube.OnlineDetailViewModel::class.java]
        model.toggleSaved()
        Screens.settleUntil(5_000) { model.savedHereAs != null }
        Screens.settle(600)
    }

    /** The same while its songs are still being fetched. */
    fun playlistSavingHere() = detail("playlist-online-saving-here", playlist, { Screens.app().graph.onlinePages = pages(restHangs = true) }, signedIn = false) { page ->
        androidx.lifecycle.ViewModelProvider(page)[com.fahadali.onemusic.ui.youtube.OnlineDetailViewModel::class.java].toggleSaved()
        Screens.settle(600)
    }

    /** A playlist that is private or was deleted. */
    fun playlistGone() = detail("playlist-online-gone", playlist.copy(title = null, art = null), {
        Screens.app().graph.onlinePages = OnlinePages(
            PageFetchers({ Result.success(OnlineMusic.SongPage(emptyList(), null)) }, { Result.failure(IOException()) }, { Result.failure(IOException()) }, { Result.failure(IOException()) }),
            null, accountKey = { "screens" },
        )
    }, signedIn = false)

    fun playlistOwned() = detail("playlist-online-owned", playlist, { Screens.app().graph.onlinePages = pages(ownedPlaylist = true) })

    fun loading() = detail("detail-online-loading", album, { Screens.app().graph.onlinePages = pages(hang = true) })

    fun error() = detail("detail-online-error", album, { Screens.app().graph.onlinePages = pages(fails = true) })

    /** Offline with the page kept from an earlier visit: the kept songs play, the others say so. */
    fun offline() = detail("detail-online-offline", album, {
        val graph = Screens.app().graph
        val cache = OnlineCache(File(Screens.app().cacheDir, "screens-pages").apply { deleteRecursively() }, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        runBlocking {
            pages(cache).open(album).collect { }
            var tries = 0
            while (cache.page(ALBUM_ID, "screens") == null && tries++ < 100) kotlinx.coroutines.delay(20)
        }
        graph.onlinePages = pages(cache, online = false)
        graph.offlineReady = object : OfflineReady(
            MutableStateFlow(DownloadSnapshot.EMPTY), MutableStateFlow(emptySet()), CoroutineScope(SupervisorJob() + Dispatchers.Default),
        ) {
            override fun isReady(videoId: String) = videoId.endsWith("1") || videoId.endsWith("4")
        }
        graph.runtime[NETWORK_STATE] = NetworkState.OFFLINE
    })

    // The pages of cards.

    private val moods = listOf(
        MoodGenreSection(
            "Moods & moments",
            listOf("Chill", "Commute", "Energy boosters", "Feel good", "Focus", "Party", "Romance", "Sleep", "Workout")
                .mapIndexed { i, t -> MoodGenre(t, "FEmusic_moods_and_genres_category", "mood$i", thumbnailUrl = if (i % 3 == 2) null else art("mood-$i"), stripeColor = 0xFF000000L or (0x3A5F8AL + i * 0x151007L)) },
        ),
        MoodGenreSection(
            "Genres",
            listOf("Blues", "Classical", "Country", "Dance & electronic", "Folk & acoustic", "Hip-hop", "Indie & alternative", "Jazz")
                .mapIndexed { i, t -> MoodGenre(t, "FEmusic_moods_and_genres_category", "genre$i", stripeColor = 0xFF000000L or (0x8A3F5AL + i * 0x0B1527L)) },
        ),
    )

    private val exploreShelves = listOf(
        HomeShelf("New albums & singles", albums("Various").map { it.copy(subtitle = "Album • Marlow Fen") }),
        HomeShelf(
            "Trending videos",
            listOf("Low Tide", "Glasshouse", "Ember", "Drift").mapIndexed { i, t -> item(40 + i, t, "Ada Mire • 4.8M views", videoId = "vtrd%07d".format(i), video = true) },
            layout = ShelfLayout.VIDEO,
        ),
    )

    private val chart = ChartsPage(
        shelves = listOf(
            HomeShelf("Top songs", TRACKS.mapIndexed { i, (t, _) -> item(50 + i, t, listOf("Marlow Fen", "Ada Mire", "Kestrel Lane", "Ottoline")[i % 4], videoId = "vchr%07d".format(i)) }),
            HomeShelf("Top music videos", TRACKS.take(8).mapIndexed { i, (t, _) -> item(70 + i, t, "Juniper Vale • 3.3M views", videoId = "vchv%07d".format(i), video = true) }),
            HomeShelf("Top artists", listOf("Ada Mire", "Marlow Fen", "Kestrel Lane", "Juniper Vale", "Ottoline", "Rowan Field").mapIndexed { i, n -> item(80 + i, n, "4.1M subscribers", browseId = "UC000000000000000000chart%01d".format(i)) }),
        ),
        countries = emptyList(),
        country = "ZZ",
    )

    private val mixes = listOf(
        "Discover Mix", "New Release Mix", "Replay Mix", "My Mix 1", "My Mix 2", "My Mix 3", "My Mix 4",
        "Chill Supermix", "Chill Mix 1", "Chill Mix 2", "Feel Good Mix 1", "Feel Good Mix 2",
    ).mapIndexed { i, t -> KeyedMix(item(90 + i, t, "Marlow Fen, Ada Mire and more", browseId = "VLRDmix%06d".format(i)), t) }

    /** Explore, Charts, the moods and the mixes on fakes (also the Explore tab's pictures). */
    fun installExplore() {
        val graph = Screens.app().graph
        graph.onlineExplore = OnlineExplore(
            ExploreFetchers(
                moods = { Result.success(moods) },
                supplement = { Result.success(exploreShelves) },
                artwork = { _, _ -> Result.success(null) },
                moodShelves = { _, params ->
                    Result.success(
                        if (params == "mood0") {
                            listOf(HomeShelf("Chill playlists", albums("x").mapIndexed { i, a -> a.copy(title = "Chill ${i + 1}", subtitle = "Playlist • YouTube Music", browseId = "VLPLchill%04d".format(i)) }))
                        } else {
                            listOf(
                                HomeShelf("Featured", albums("x").map { it.copy(subtitle = "Playlist • YouTube Music") }),
                                HomeShelf("Community playlists", albums("y").map { it.copy(subtitle = "Playlist • Alex") }),
                            )
                        },
                    )
                },
                mixes = { Result.success(mixes) },
                supplementIds = listOf("FEmusic_fake_explore"),
            ),
            null,
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
        graph.onlineCharts = { Result.success(chart) }
    }

    private fun browse(name: String, kind: BrowseKind, title: String, browseId: String? = null, params: String? = null, then: (BrowsePageFragment) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        OnlineFakes.install(account = FakeAccounts.signedIn())
        installExplore()
        Pages.on<BrowsePageFragment>(BrowsePageFragment.page(kind, title, browseId, params)) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1500)
            then(page)
            println("SCREENS $name: ${Screens.texts(page.requireView())}")
            Screens.shot(a, name)
        }
    }

    fun explore() = browse("explore", BrowseKind.EXPLORE, "Explore")

    fun charts() = browse("charts", BrowseKind.CHARTS, "Charts")

    /** The country menu open from the bar's own menu item (Country: the chart's country), the current one checked. */
    fun chartsCountry() = browse("charts-country", BrowseKind.CHARTS, "Charts") { page ->
        check(page.frame.toolbar.menu.performIdentifierAction(R.id.menu_filter, 0)) { "the bar has no Country item" }
        Screens.settle(600)
    }

    fun moodsGrid() = browse("moods", BrowseKind.MOODS, "Moods & genres")

    /** What goes with the song playing (the player's menu > Related). */
    fun relatedPage() {
        Screens.app().graph.onlineRelated = { Result.success(OnlineFakes.related()) }
        browse("related", BrowseKind.RELATED, "Related", "vid00000001")
    }

    fun moodPage() = browse("mood-page", BrowseKind.MOOD, "Feel good", "FEmusic_moods_and_genres_category", "mood3")

    fun newReleases() = browse("new-releases", BrowseKind.NEW_RELEASES, "New releases")

    fun mixesPage() = browse("mixes", BrowseKind.MIXES, "Mixes")

    /** Settings > Playback, with Play songs instead of music videos (signed out: its line says it needs an account). */
    fun settingsVersions() = SettingsScreens.page("settings-playback-versions", com.fahadali.onemusic.ui.settings.SettingsActivity.Page.PLAYBACK)
}
