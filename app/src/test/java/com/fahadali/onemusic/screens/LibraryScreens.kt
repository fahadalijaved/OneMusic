package com.fahadali.onemusic.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.SessionResult
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.library.DetailFragment
import com.fahadali.onemusic.ui.library.LibrarySource
import com.fahadali.onemusic.ui.player.MiniPlayerView
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabPagerAdapter
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.util.Locale
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals

/**
 * The Tracks tab and the mini player with songs: a fixed list instead of the phone's MediaStore, some with covers (pictures made
 * here, on disk), and a still player standing in for the playback service, so the mini player and the now-playing row show a song.
 */
object LibraryScreens {

    private val names = listOf(
        "A Quiet Harbour" to "Lena Marsh",
        "Blue Hour" to "The Northern Lines",
        "Carousel" to "Ada Ferreira",
        "Driftwood" to "Lena Marsh",
        "Echoes in Glass" to "Paper Kites Club",
        "Field of Lanterns" to "Ada Ferreira",
        "Golden Static" to "The Northern Lines",
        "Harbour Lights (Live)" to "Lena Marsh",
        "In the Long Grass" to "Milo Reyes",
        "Juniper" to "Paper Kites Club",
        "Kites over the Bay" to "Milo Reyes",
        "Late Train Home" to "The Northern Lines",
        "Marigold" to "Ada Ferreira",
        "Night Swim" to "Milo Reyes",
    )

    /** Cover colours of the made-up songs (pictures only: the app itself never names a colour). */
    private val covers = listOf(
        0xFF3B6FD8.toInt() to 0xFF8EC5FF.toInt(),
        0xFFD8573B.toInt() to 0xFFFFC08E.toInt(),
        0xFF2E9E6B.toInt() to 0xFFB5F0C9.toInt(),
        0xFF7A3BD8.toInt() to 0xFFE0C2FF.toInt(),
    )

    /** Each artist's album (the made-up songs are filed under it, in folders by artist and album). */
    private val albums = mapOf(
        "Lena Marsh" to "Harbour Songs",
        "The Northern Lines" to "Static Hours",
        "Ada Ferreira" to "Lanterns",
        "Paper Kites Club" to "Glass Kites",
        "Milo Reyes" to "Long Grass",
    )

    /** Each artist's genre, as their files' tags have it (one names two). */
    private val genres = mapOf(
        "Lena Marsh" to "Folk",
        "The Northern Lines" to "Electronic",
        "Ada Ferreira" to "Dream Pop",
        "Paper Kites Club" to "Folk; Indie Rock",
        "Milo Reyes" to "Indie Rock",
    )

    private const val LOOSE_SONG = 1013

    /** When the made-up songs were added: three months, newest first (seconds). */
    private val added = longArrayOf(1_765_800_000L, 1_763_100_000L, 1_757_000_000L)

    /** The songs; every third has no cover (the music glyph shows). */
    fun songs(): List<Song> {
        val dir = File(Screens.app().cacheDir, "test-covers").apply { mkdirs() }
        return names.mapIndexed { i, (title, artist) ->
            val cover = if (i % 3 == 2) null else coverFile(dir, i)
            song(1000 + i, title, artist, cover?.let { "file://${it.absolutePath}" }, i)
        }
    }

    /** [songs] and many more, from A to Z: a list long enough for the A-Z index. */
    fun manySongs(): List<Song> {
        val words = listOf(
            "Amber", "Breaker", "Cinder", "Daybreak", "Ember", "Fable", "Glimmer", "Hollow", "Ivory", "Jasper", "Kestrel", "Lumen",
            "Meadow", "Nimbus", "Orchard", "Prism", "Quarry", "Riverbed", "Saffron", "Tidal", "Umber", "Velvet", "Willow", "Xenon",
            "Yonder", "Zephyr",
        )
        val artists = albums.keys.toList()
        val extra = words.flatMapIndexed { w, word ->
            listOf("$word Lane", "$word Song").mapIndexed { k, title ->
                val n = w * 2 + k
                song(2000 + n, title, artists[n % artists.size], null, n)
            }
        }
        return songs() + extra
    }

    private fun song(id: Int, title: String, artist: String, art: String?, i: Int): Song {
        val album = albums.getValue(artist)
        return Song(
            videoId = "content://media/external/audio/media/$id",
            title = title,
            artist = artist,
            thumbnailUrl = art,
            durationText = "${2 + i % 4}:${(17 * i % 60).toString().padStart(2, '0')}",
            albumName = album,
            localUri = "content://media/external/audio/media/$id",
            // One song lies in the Music folder itself: its page lists the album folders, then that song.
            localPath = if (id == LOOSE_SONG) "/storage/emulated/0/Music/$title.mp3" else "/storage/emulated/0/Music/$artist/$album/$title.mp3",
            localDateAddedSeconds = added[i % added.size] - i * 3_600L,
            trackNumber = i % 12 + 1,
            localId = id.toLong(),
            year = 2019 + i % 7,
            genre = genres.getValue(artist),
            composer = if (i % 3 == 0) "Ines Duarte, Tom Vale" else "Ines Duarte",
            sizeBytes = 4_000_000L + i * 120_000L,
        )
    }

    private fun coverFile(dir: File, i: Int): File {
        val file = File(dir, "cover-$i.png")
        if (file.exists()) return file
        val (a, b) = covers[i % covers.size]
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply { shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), a, b, Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        paint.color = Color.argb(70, 255, 255, 255)
        canvas.drawCircle(size * 0.7f, size * 0.35f, size * (0.18f + 0.04f * (i % 3)), paint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return file
    }

    /** A library that never changes: [state] from the start. */
    class FixedLibrary(state: LibraryState) : LibrarySource {
        private val flow = MutableStateFlow(state)
        override val state: Flow<LibraryState> = flow
        override suspend fun current(): LibraryState = flow.first { it !is LibraryState.Loading }
        override fun refresh() = Unit
    }

    /** The library of [songs], grouped as the phone's would be. */
    fun library(songs: List<Song>): LibraryState.Ready {
        val sorted = songs.sortedBy { it.title.lowercase() }
        val albums = LibraryGroups.albumsOf(sorted, Locale.ENGLISH)
        return LibraryState.Ready(
            songs = sorted,
            albums = albums,
            artists = LibraryGroups.artistsOf(sorted, albums, Locale.ENGLISH),
            folders = LibraryGroups.foldersOf(sorted, Locale.ENGLISH),
            revision = 1,
            fromCache = false,
            genres = LibraryGroups.genresOf(sorted, Locale.ENGLISH),
            composers = LibraryGroups.composersOf(sorted, Locale.ENGLISH),
        )
    }

    /** A player that only reports: [items] with [index] current, playing or paused, at [positionMs] of [durationMs]. */
    class StillPlayer(
        private val items: List<MediaItem>,
        private val index: Int,
        private val playing: Boolean,
        private val buffering: Boolean,
        private val positionMs: Long,
        private val durationMs: Long,
        private val shuffle: Boolean = false,
        private val repeatMode: Int = Player.REPEAT_MODE_OFF,
    ) : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(items.map { MediaItemData.Builder(it.mediaId).setMediaItem(it).setDurationUs(durationMs * 1000).build() })
            .setCurrentMediaItemIndex(index)
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (buffering) Player.STATE_BUFFERING else Player.STATE_READY)
            .setContentPositionMs(positionMs)
            .setShuffleModeEnabled(shuffle)
            .setRepeatMode(repeatMode)
            .build()

        // Now Playing hands a music video's picture its surface; nothing is drawn here.
        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = Futures.immediateVoidFuture()
        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = Futures.immediateVoidFuture()
    }

    /** The app's playback connection, on [player]. */
    fun usePlayer(player: Player) {
        Screens.app().graph.playbackClient = PlaybackClient(SessionConnector { Futures.immediateFuture(StillLink(player)) }, MainScope())
    }

    private class StillLink(override val player: Player) : SessionLink {
        override val sessionExtras: Bundle = Bundle()
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> =
            Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        override fun release() = Unit
    }

    /** Songs on the phone; with [nowPlaying] (a row of the list) the player is on that song, [playing] or paused. */
    fun seedSongs(nowPlaying: Int? = null, playing: Boolean = true, buffering: Boolean = false, many: Boolean = false) {
        val app = Screens.app()
        val songs = if (many) manySongs() else songs()
        app.graph.librarySource = FixedLibrary(library(songs))
        if (nowPlaying != null) {
            usePlayer(StillPlayer(songs.map { it.toMediaItem() }, nowPlaying, playing, buffering, 74_000, 212_000))
        }
    }

    /** The phone's songs are still being read. */
    fun seedReading() {
        Screens.app().graph.librarySource = FixedLibrary(LibraryState.Loading)
    }

    /** The Tracks tab after [seed]; [scrollTo] scrolls the list to that row first. */
    fun tracks(name: String, seed: () -> Unit, scrollTo: Int = 0) = tab(name, MainTab.TRACKS, seed, scrollTo)

    /** [tab] after [seed]; [scrollTo] scrolls its list to that row first, then [before] runs on the screen. */
    fun tab(name: String, tab: MainTab, seed: () -> Unit, scrollTo: Int = 0, before: (MainActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(500)
                a.selectTab(tab)
                Screens.settle(1500)
                assertEquals(tab, a.currentTab)
                if (scrollTo > 0) {
                    a.pageList(tab)?.scrollToPosition(scrollTo)
                    Screens.settle(500)
                }
                before(a)
                val mini = a.findViewById<MiniPlayerView>(R.id.mini_player)
                println("SCREENS $name: mini=${mini.state} ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    /** The list of [tab]'s page. */
    fun MainActivity.pageList(tab: MainTab): RecyclerView? =
        supportFragmentManager.findFragmentByTag(TabPagerAdapter.fragmentTag(tab))?.view?.findViewById(R.id.library_list)

    /** The page of the album, artist, folder or playlist [key] (or [key2]'s, known only after [seed]), after [seed]; [before] runs on it first. */
    fun detail(name: String, key: String, seed: () -> Unit, key2: (() -> String)? = null, before: (DetailFragment) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        Pages.on<DetailFragment>(DetailFragment.page(key2?.invoke() ?: key)) { a, page ->
            Screens.systemBars(a)
            Screens.settle(1500)
            before(page)
            println("SCREENS $name: ${Screens.texts(page.requireView())}")
            Screens.shot(a, name)
        }
    }

    // The library tabs and pages (B2). Names are the pictures' file names.

    private fun settings() = Screens.app().graph.settings

    /** Taps the view [id] in [tab]'s page (the sort button, the first row's More options). */
    private fun MainActivity.tap(tab: MainTab, id: Int) {
        val list = pageList(tab) ?: return
        list.findViewById<android.view.View>(id)?.performClick()
        Screens.settle(600)
    }

    fun tracksByName() = tab("tracks-name", MainTab.TRACKS, { seedSongs(nowPlaying = 1, many = true) }, scrollTo = 24) { a ->
        // The index shows while the list moves and the title is collapsed: both are set for the picture.
        appBarOf(a.window.decorView)?.setExpanded(false, false)
        indexOf(a).setAutoHide(false)
        Screens.settle(600)
    }

    /** The Tracks page's own index (every tab's page has one): beside the list, round the pull-to-refresh that holds it. */
    private fun indexOf(a: MainActivity): dev.oneuiproject.oneui.widget.AutoHideIndexScrollView {
        var group = a.pageList(MainTab.TRACKS)!!.parent as android.view.ViewGroup
        while (true) {
            group.findViewById<dev.oneuiproject.oneui.widget.AutoHideIndexScrollView>(R.id.library_index)?.let { return it }
            group = group.parent as android.view.ViewGroup
        }
    }

    /** A finger on the index: the letter it is at stands large beside it. */
    fun tracksIndexHeld() = tab("tracks-index-held", MainTab.TRACKS, { seedSongs(nowPlaying = 1, many = true) }, scrollTo = 24) { a ->
        appBarOf(a.window.decorView)?.setExpanded(false, false)
        val index = indexOf(a)
        index.setAutoHide(false)
        Screens.settle(600)
        val down = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = android.view.MotionEvent
            .obtain(down, android.os.SystemClock.uptimeMillis(), action, index.width - a.resources.getDimension(R.dimen.index_width) / 2, y, 0)
            .let { index.dispatchTouchEvent(it); it.recycle() }
        val before = (a.pageList(MainTab.TRACKS)!!.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).findFirstVisibleItemPosition()
        // It knows its place once drawn; it opens once held for a moment, and follows from there.
        index.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(index.width, index.height, android.graphics.Bitmap.Config.ARGB_8888)))
        send(android.view.MotionEvent.ACTION_DOWN, index.height * 0.6f)
        Screens.settle(500)
        for (part in listOf(0.62f, 0.64f, 0.66f)) {
            send(android.view.MotionEvent.ACTION_MOVE, index.height * part)
            Screens.settle(100)
        }
        Screens.settle(300)
        val after = (a.pageList(MainTab.TRACKS)!!.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).findFirstVisibleItemPosition()
        org.junit.Assert.assertTrue("the list goes to the letter ($before, $after)", after > before)
    }

    private fun appBarOf(view: android.view.View): com.google.android.material.appbar.AppBarLayout? = when (view) {
        is com.google.android.material.appbar.AppBarLayout -> view
        is android.view.ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { appBarOf(view.getChildAt(it)) }
        else -> null
    }

    fun tracksByDate() = tab("tracks-date", MainTab.TRACKS, {
        seedSongs()
        settings()[Keys.TRACKS_SORT] = TrackSort.DATE_ADDED.word
    })

    fun tracksSortMenu() = tab("tracks-sort-menu", MainTab.TRACKS, { seedSongs() }) { it.tap(MainTab.TRACKS, R.id.header_sort) }

    fun tracksMore() = tab("tracks-more", MainTab.TRACKS, { seedSongs() }) { it.tap(MainTab.TRACKS, R.id.row_more) }

    fun albumsGrid() = tab("albums-grid", MainTab.ALBUMS, { seedSongs() })

    fun albumsList() = tab("albums-list", MainTab.ALBUMS, {
        seedSongs()
        settings()[Keys.ALBUMS_AS_GRID] = false
    })

    fun artists() = tab("artists", MainTab.ARTISTS, { seedSongs() })

    fun artistsGrid() = tab("artists-grid", MainTab.ARTISTS, {
        seedSongs()
        settings()[Keys.ARTISTS_AS_GRID] = true
    })

    fun folders() = tab("folders", MainTab.FOLDERS, { seedSongs() })

    /** The Genres tab, turned on in Manage tabs. */
    fun genres() = tab("genres", MainTab.GENRES, {
        seedSongs()
        Screens.app().graph.settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        Screens.app().graph.settings[Keys.HIDDEN_TABS] = emptyList()
    })

    /** The Composers tab, turned on in Manage tabs. */
    fun composers() = tab("composers", MainTab.COMPOSERS, {
        seedSongs()
        Screens.app().graph.settings[Keys.TAB_ORDER] = MainTab.entries.map { it.id }
        Screens.app().graph.settings[Keys.HIDDEN_TABS] = emptyList()
    })

    /** Folders as a tree, and the page of a folder that only holds others. */
    fun folderTree() = tab("folders-tree", MainTab.FOLDERS, {
        seedSongs()
        Screens.app().graph.settings[Keys.FOLDERS_AS_TREE] = true
    })

    fun genrePage() = detail("genre", LibraryGroups.genreKey("Indie Rock"), { seedSongs(nowPlaying = 0) })

    fun albumPage() = detail("album", LibraryGroups.albumKey("Harbour Songs", "Lena Marsh"), { seedSongs(nowPlaying = 0) })

    fun artistPage() = detail("artist", LibraryGroups.artistKey("Ada Ferreira"), { seedSongs(nowPlaying = 5) })

    /** The artist's page with its list scrolled: the tabs stand in the bar. */
    fun artistScrolled() = detail("artist-scrolled", LibraryGroups.artistKey("Ada Ferreira"), { seedSongs(nowPlaying = 5, many = true) }) { page ->
        page.find<RecyclerView>(R.id.library_list).scrollBy(0, 900)
        Screens.settle(800)
    }

    fun artistAlbums() = detail("artist-albums", LibraryGroups.artistKey("Ada Ferreira"), { seedSongs(nowPlaying = 5) }) { page ->
        page.find<androidx.viewpager2.widget.ViewPager2>(R.id.artist_pager).setCurrentItem(1, true)
        Screens.settle(800)
    }

    /** The app's own playlist of the songs played most: its name in the bar, the two cards, the songs. */
    fun mostPlayed() = detail("most-played", com.fahadali.onemusic.ui.library.list.SmartList.MOST_PLAYED.key, { ListeningScreens.seed() })

    fun folderPage() = detail("folder", LibraryGroups.folderKey("/storage/emulated/0/Music"), { seedSongs() })

    fun gonePage() = detail("detail-gone", LibraryGroups.albumKey("Gone Album", "Nobody"), { seedSongs() })

    // Favourites, playlists and selection mode (B2).

    /** The songs, with [favourites] of them liked and [playlists] made of them (name to song indices; an index past the songs is a song no longer on the phone). */
    private fun seedLists(
        favourites: List<Int> = emptyList(),
        playlists: List<Pair<String, List<Int>>> = emptyList(),
        nowPlaying: Int? = null,
    ): Map<String, String> {
        seedSongs(nowPlaying = nowPlaying)
        val songs = songs()
        val graph = Screens.app().graph
        val ids = HashMap<String, String>()
        kotlinx.coroutines.runBlocking {
            graph.userLists.load()
            graph.userLists.addFavourites(favourites.map { songs[it] })
            for ((title, picks) in playlists) {
                val chosen = picks.map { i -> songs.getOrNull(i) ?: song(9000 + i, "Old Demo $i", "Lena Marsh", null, i) }
                ids[title] = graph.userLists.createPlaylist(title, chosen)!!
            }
        }
        return ids
    }

    private val mixes = listOf(
        "Morning run" to listOf(1, 4, 6, 9, 11),
        "Road trip" to listOf(0, 2, 3, 5, 7, 8, 10, 12, 13),
        "Quiet evenings" to listOf(0, 3, 7, 99),
    )

    fun favourites() = tab("favourites", MainTab.FAVORITES, { seedLists(favourites = listOf(0, 2, 4, 5, 8, 11, 13)) })

    fun favouritesEmpty() = tab("favourites-empty", MainTab.FAVORITES, { seedSongs() })

    fun playlists() = tab("playlists", MainTab.PLAYLISTS, { seedLists(playlists = mixes) })

    fun playlistPage() {
        var id = ""
        detail("playlist", "", { id = seedLists(playlists = mixes, nowPlaying = 3).getValue("Quiet evenings") }, key2 = { id })
    }

    /** Among them one saved from YouTube Music, whose own picture is none of its songs' (the seventh song's here). */
    private fun seedSaved(): String {
        seedLists(playlists = mixes)
        val all = songs()
        return kotlinx.coroutines.runBlocking {
            Screens.app().graph.playlists.create("Saved from YouTube Music", listOf(all[0], all[1], all[3]), source = "VLPLsaved", cover = all[6].thumbnailUrl)!!
        }
    }

    fun playlistsSaved() = tab("playlists-saved", MainTab.PLAYLISTS, { seedSaved() })

    fun playlistPageSaved() {
        var id = ""
        detail("playlist-saved", "", { id = seedSaved() }, key2 = { id })
    }

    /** A playlist of all of [manySongs]; its key. */
    fun longPlaylist(): String = kotlinx.coroutines.runBlocking {
        val lists = Screens.app().graph.userLists
        lists.load()
        lists.createPlaylist("Everything", manySongs())!!
    }

    fun playlistEditing() {
        var id = ""
        detail("playlist-editing", "", { id = seedLists(playlists = mixes).getValue("Road trip") }, key2 = { id }) { page ->
            page.find<dev.oneuiproject.oneui.layout.ToolbarLayout>(R.id.detail_frame).toolbar.menu.performIdentifierAction(R.id.menu_edit, 0)
            Screens.settle(600)
            val list = page.find<RecyclerView>(R.id.library_list)
            list.getChildAt(2)?.performClick()
            list.getChildAt(4)?.performClick()
            Screens.settle(800)
        }
    }

    fun albumCollapsed() = detail("album-collapsed", LibraryGroups.albumKey("Harbour Songs", "Lena Marsh"), { seedSongs(nowPlaying = 0) }) { page ->
        appBarOf(page.requireView())?.setExpanded(false, false)
        Screens.settle(600)
    }

    fun tracksSelecting() = tab("tracks-selecting", MainTab.TRACKS, { seedSongs(nowPlaying = 1) }) { a ->
        val list = a.pageList(MainTab.TRACKS) ?: return@tab
        list.getChildAt(2)?.performLongClick()
        Screens.settle(300)
        list.getChildAt(4)?.performClick()
        list.getChildAt(5)?.performClick()
        Screens.settle(800)
    }

    /** Selecting with the page scrolled: the pill with the number in place of the tabs'. */
    fun tracksSelectingScrolled() = tab("tracks-selecting-scrolled", MainTab.TRACKS, { seedSongs(nowPlaying = 1, many = true) }) { a ->
        val list = a.pageList(MainTab.TRACKS) ?: return@tab
        list.getChildAt(2)?.performLongClick()
        Screens.settle(300)
        list.getChildAt(4)?.performClick()
        list.scrollBy(0, 900)
        Screens.settle(800)
    }

    fun addToPlaylist() = addPage("add-to-playlist", { seedLists(playlists = mixes) }) { listOf(songs()[3]) }

    /** The Add to playlist page for [picked], after [seed]. */
    private fun addPage(name: String, seed: () -> Unit, picked: () -> List<Song>) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        val page = com.fahadali.onemusic.ui.library.AddToPlaylistActivity.intent(Screens.app(), picked())!!
        ActivityScenario.launch<com.fahadali.onemusic.ui.library.AddToPlaylistActivity>(page).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1500)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    // Search (B2 chunk d).

    /**
     * The main screen in search mode, after [seed]; [query] typed (empty: the recent searches) and, with [submit], searched for (the
     * keyboard's search key), then [before] on the screen. YouTube Music answers with [online] (by default it finds nothing).
     */
    private fun search(
        name: String,
        query: String,
        seed: () -> Unit,
        online: com.fahadali.onemusic.ui.search.OnlineSongSearch = com.fahadali.onemusic.ui.search.OnlineSongSearch { Result.success(emptyList()) },
        submit: Boolean = true,
        before: (MainActivity) -> Unit = {},
    ) =
        tab(name, MainTab.TRACKS, { Screens.app().graph.onlineSongSearch = online; seed() }) { a ->
            a.startSearch()
            Screens.settle(600)
            if (query.isNotEmpty()) a.showQuery(query)
            if (query.isNotEmpty() && submit) searchPage(a)?.submitQuery(query)
            Screens.settle(1200)
            before(a)
            Screens.settle(600)
        }

    private fun searchPage(a: MainActivity) =
        a.supportFragmentManager.findFragmentByTag(com.fahadali.onemusic.ui.search.SearchFragment.TAG) as? com.fahadali.onemusic.ui.search.SearchFragment

    /** Chooses the search page's tab [filter]. */
    private fun searchTab(a: MainActivity, filter: com.fahadali.onemusic.ui.search.SearchFilter) {
        val strip = searchPage(a)?.view?.findViewById<com.fahadali.onemusic.ui.shell.TabPillStrip>(R.id.search_filters) ?: return
        val label = a.getString(com.fahadali.onemusic.ui.search.ResourceSearchText.labelRes(filter))
        for (i in 0 until strip.tabCount) (strip.tabAt(i) as android.widget.TextView).let { if (it.text.toString() == label) it.performClick() }
    }

    private fun seedRecents() {
        seedLists(playlists = mixes)
        val history = Screens.app().graph.searchHistory
        val songs = songs()
        kotlinx.coroutines.runBlocking {
            history.load()
            history.recordQuery("harbour")
            history.record(
                com.fahadali.onemusic.engine.search.SearchEntry(
                    com.fahadali.onemusic.engine.search.SearchKind.ALBUM, LibraryGroups.albumKey("Lanterns", "Ada Ferreira"), "Lanterns", "Ada Ferreira",
                ),
            )
            history.record(
                com.fahadali.onemusic.engine.search.SearchEntry(
                    com.fahadali.onemusic.engine.search.SearchKind.TRACK, songs[4].localUri!!, songs[4].title, songs[4].artist,
                ),
            )
            history.recordQuery("night swim")
            history.flush()
        }
    }

    fun searchRecents() = search("search-recents", "", ::seedRecents)

    fun searchResults() = search("search-results", "la", { seedLists(playlists = mixes + ("Late night" to listOf(11, 13))) })

    fun searchFiltered() = search("search-songs", "la", { seedLists(playlists = mixes) }) { a: MainActivity ->
        searchTab(a, com.fahadali.onemusic.ui.search.SearchFilter.PHONE)
    }

    fun searchNothing() = search("search-nothing", "zebra", { seedSongs() })

    // The YouTube Music section of the search page (C1 chunk c).

    /** Made-up YouTube Music songs, with the made-up covers (no network in a test). */
    private fun onlineSongs(): List<Song> {
        val dir = File(Screens.app().cacheDir, "test-covers").apply { mkdirs() }
        val found = listOf(
            "Marigold" to "Ada Ferreira", "Marigold (Acoustic)" to "Ada Ferreira", "Marigold Skies" to "Harbour Lights",
            "Fields of Marigold" to "Lena Marsh", "Marigold Lane" to "The Quiet Hours", "Marigolds" to "Paper Kites Club",
        )
        return found.mapIndexed { i, (title, artist) ->
            Song(
                videoId = "omScreen00$i",
                title = title,
                artist = artist,
                thumbnailUrl = "file://" + coverFile(dir, i + 1).absolutePath,
                durationText = "3:${(10 + i * 7).toString().padStart(2, '0')}",
            )
        }
    }

    fun searchOnline() = search(
        "search-online", "marigold", { seedLists(playlists = mixes) },
        online = com.fahadali.onemusic.ui.search.OnlineSongSearch { Result.success(onlineSongs()) },
    )

    fun searchOnlineLoading() = search(
        "search-online-loading", "marigold", { seedLists(playlists = mixes) },
        online = com.fahadali.onemusic.ui.search.OnlineSongSearch { kotlinx.coroutines.awaitCancellation() },
    )

    fun searchOnlineError() = search(
        "search-online-error", "marigold", { seedLists(playlists = mixes) },
        online = com.fahadali.onemusic.ui.search.OnlineSongSearch { Result.failure(java.io.IOException("refused")) },
    )

    fun searchOnlineOffline() = search(
        "search-online-offline", "marigold",
        { seedLists(playlists = mixes) },
        before = { Screens.app().graph.runtime[com.fahadali.onemusic.engine.runtime.NETWORK_STATE] = com.fahadali.onemusic.engine.runtime.NetworkState.OFFLINE },
    )

    // The full online search, and the account's library in Favourites, Playlists and Add to playlist (C2 chunk d).

    private fun onlineSeed(signedIn: Boolean = false, offline: Boolean = false, seed: () -> Unit = { seedLists(playlists = mixes) }) {
        seed()
        OnlineFakes.install(
            account = if (signedIn) com.fahadali.onemusic.ui.account.FakeAccounts.signedIn() else com.fahadali.onemusic.engine.account.AccountState.SignedOut,
            offline = offline,
        )
    }

    private fun seedOnlineRecents() {
        onlineSeed()
        val history = Screens.app().graph.searchHistory
        val liked = OnlineFakes.likedSongs()
        kotlinx.coroutines.runBlocking {
            history.load()
            history.recordQuery("harbour")
            history.record(
                com.fahadali.onemusic.engine.search.SearchEntry(
                    com.fahadali.onemusic.engine.search.SearchKind.TRACK, com.fahadali.onemusic.engine.playback.stream.YouTubeUris.watchString(liked[1].videoId),
                    liked[1].title, liked[1].artist, liked[1].thumbnailUrl,
                ),
            )
            history.record(
                com.fahadali.onemusic.engine.search.SearchEntry(
                    com.fahadali.onemusic.engine.search.SearchKind.BROWSE, "UCsrch000000000000000001", "Ada Mire", null,
                    "https://lh3.googleusercontent.com/fake-artist-1=w120-h120",
                ),
            )
            history.recordQuery("night swim")
            history.flush()
        }
    }

    fun searchBrowse() = search("search-browse", "", ::seedOnlineRecents, online = FakeSearch)

    fun searchSuggestions() = search("search-suggestions", "mari", { onlineSeed() }, online = FakeSearch, submit = false)

    fun searchAll() = search("search-all", "marigold", { onlineSeed() }, online = FakeSearch)

    fun searchVideos() = search("search-videos", "marigold", { onlineSeed() }, online = FakeSearch) { a ->
        searchTab(a, com.fahadali.onemusic.ui.search.SearchFilter.VIDEOS)
    }

    fun searchArtists() = search("search-artists", "marigold", { onlineSeed() }, online = FakeSearch) { a ->
        searchTab(a, com.fahadali.onemusic.ui.search.SearchFilter.ARTISTS)
    }

    fun searchLibrary() = search("search-library", "marigold", { onlineSeed(signedIn = true) }, online = FakeSearch) { a ->
        searchTab(a, com.fahadali.onemusic.ui.search.SearchFilter.LIBRARY)
    }

    fun searchOfflineFilters() = search("search-offline-filters", "la", { onlineSeed(offline = true) }, online = FakeSearch, submit = false)

    fun favouritesYouTube() = tab("favourites-youtube", MainTab.FAVORITES, {
        onlineSeed(signedIn = true) { seedLists(favourites = listOf(0, 4, 8)) }
        OnlineFakes.library()
    })

    // Downloads (D1 chunk b).

    /** Favourites with the account's likes: downloaded, coming in, waiting and failed badges, and the header's Download ring. */
    fun favouritesBadges() = tab("favorites_badges", MainTab.FAVORITES, {
        onlineSeed(signedIn = true) { seedLists(favourites = listOf(0, 4, 8)) }
        OnlineFakes.library()
        DownloadsScreens.install(DownloadsScreens.favouritesPort(OnlineFakes.likedSongs()))
    })

    /** One of the user's own playlists: its More options with Download. */
    fun playlistMenuDownload() = tab("playlist_menu_download", MainTab.PLAYLISTS, {
        seedLists(playlists = mixes)
        DownloadsScreens.install(DownloadsScreens.FakePort(com.fahadali.onemusic.engine.download.DownloadSnapshot(loaded = true)))
    }) { a ->
        val list = a.pageList(MainTab.PLAYLISTS) ?: return@tab
        val adapter = list.adapter as com.fahadali.onemusic.ui.library.list.LibraryListAdapter
        val at = (0 until adapter.itemCount).firstOrNull {
            (adapter.getItem(it) as? com.fahadali.onemusic.ui.library.list.LibraryItem.PlaylistRow)?.playlistId != null
        } ?: return@tab
        list.scrollToPosition(at)
        Screens.settle(300)
        list.findViewHolderForAdapterPosition(at)?.itemView?.findViewById<android.view.View>(R.id.row_more)?.performClick()
        Screens.settle(600)
    }

    fun playlistsYouTube() = tab("playlists-youtube", MainTab.PLAYLISTS, {
        onlineSeed(signedIn = true)
        OnlineFakes.library()
    })

    fun addToYouTubePlaylist() = addPage("add-to-youtube-playlist", {
        onlineSeed(signedIn = true)
        OnlineFakes.library()
    }) { listOf(OnlineFakes.likedSongs()[2]) }

    // Offline (D1 chunk c).

    private fun goOffline() {
        Screens.app().graph.runtime[com.fahadali.onemusic.engine.runtime.NETWORK_STATE] = com.fahadali.onemusic.engine.runtime.NetworkState.OFFLINE
    }

    /** Favourites offline: the likes not on the phone dimmed, "Not available offline"; the downloaded ones play. */
    fun favouritesOffline() = tab("favorites_offline", MainTab.FAVORITES, {
        onlineSeed(signedIn = true) { seedLists(favourites = listOf(0, 4, 8)) }
        OnlineFakes.library()
        DownloadsScreens.install(DownloadsScreens.favouritesPort(OnlineFakes.likedSongs(), offline = true))
        goOffline()
    })

    /** Search offline: the phone's results and the downloaded songs found, the YouTube Music tabs gone. */
    fun searchOffline() = search("search_offline", "la", {
        onlineSeed(offline = true)
        DownloadsScreens.install(DownloadsScreens.donePort())
    }, online = FakeSearch)

    /** The Downloaded smart list with a few downloads and "Also ready offline" (closed). */
    fun smartDownloaded() = detail("playlists_smart_downloaded", com.fahadali.onemusic.ui.library.list.SmartList.DOWNLOADED.key, {
        seedSongs()
        OnlineFakes.install()
        DownloadsScreens.install(DownloadsScreens.fewPort(2))
        OfflineFakes.install(cached = DownloadsScreens.cachedSongs())
    }) { page ->
        // The group comes after the downloads: the bar collapsed and the list at its end.
        appBarOf(page.requireView())?.setExpanded(false, false)
        val list = page.find<RecyclerView>(R.id.library_list)
        list.scrollToPosition((list.adapter?.itemCount ?: 1) - 1)
        Screens.settle(800)
    }
}
