package com.fahadali.onemusic.ui.library

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.library.AddResult
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.PlaylistPrivacy
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.onFlatPage
import com.fahadali.onemusic.ui.detail.FloatingPageBar
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListAdapter
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.ListModel
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.widget.AdaptiveCoordinatorLayout
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Add to playlist, a page of its own as One UI 9.5's music has it: New playlist first (named, then made with the songs in it), the queue
 * (after the songs already added to it by hand) and the favourites (not for songs picked among them), then the user's playlists, the one
 * changed last on top; signed in, then a "YouTube Music" group: New YouTube Music playlist (named, then who can
 * see it) and the account's playlists, which take only YouTube Music songs ([AddToPlaylistRows]: with none picked the group is dimmed and
 * says so). A tap adds the songs and closes the page; a toast then says what happened ("Added to Road trip", "… 2 were already there",
 * "Couldn't add to Evening"), over whatever page is there by then.
 *
 * The songs come as they were picked and in that order ([Handed]), and the phone's are looked up in the library, which knows them best. The
 * page is made again with them when the phone is turned or folded. The rows and the songs are worked out off the main thread.
 */
class AddToPlaylistActivity : AppCompatActivity(), LibraryListAdapter.Listener {

    private val picked: Handed.Picked by lazy { Handed.take(intent) }
    private val onlineSongs: List<Song> by lazy { picked.songs.filter { it.isOnline() } }
    private var songs: List<Song> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        val count = picked.songs.size + picked.ids.size
        // Android made the app anew for this page and the songs handed to it are gone: there is nothing to add.
        if (count == 0) return finish()
        setContentView(R.layout.activity_add_to_playlist)
        val frame = findViewById<ToolbarLayout>(R.id.add_frame).apply {
            // The library's own floating toolbar scrolls out of sight with the page; this one stays (FloatingPageBar).
            appBarLayout.setUseFloatingToolbar(false)
            onFlatPage()
            // A music list keeps no more room at its sides on a wide screen than on a phone.
            setAdaptiveMarginProvider(AdaptiveCoordinatorLayout.MARGIN_PROVIDER_ZERO)
            setSubtitle(resources.getQuantityString(R.plurals.add_to_playlist_subtitle, count, count))
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        val list = findViewById<RecyclerView>(R.id.add_list)
        val listView = LibraryListView(list, index = null, listener = this, picker = true)
        FloatingPageBar(frame, list, setTopRoom = listView::setTopRoom)
        val end = resources.getDimensionPixelSize(R.dimen.space_xl)
        ViewCompat.setOnApplyWindowInsetsListener(list) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom + end)
            insets
        }
        PlaylistNameDialog.listen(supportFragmentManager, NAMES, this, ::onNamed)
        follow(listView)
    }

    private fun follow(listView: LibraryListView) {
        val graph = graph
        val picked = picked
        val onlineCount = onlineSongs.size
        val favourites = intent.getBooleanExtra(EXTRA_FAVOURITES, true)
        val text = RowWords(this)
        // Signed in: the account's playlists (its library, as last pulled) and whether they can be asked now.
        // Only the account's own playlists take songs: saved ones of others would refuse.
        val account = combine(
            graph.runtime.account,
            graph.onlineLibrary.state.map { it.playlists },
            graph.runtime.network.map { it != NetworkState.OFFLINE },
        ) { state, playlists, connected ->
            if (state !is AccountState.SignedIn) return@combine null
            val names = setOf(state.profile.name, state.account.name)
            AddToPlaylistRows.Online(AddToPlaylistRows.owned(playlists, names), onlineCount, connected)
        }
        lifecycleScope.launch {
            graph.userLists.load()
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(graph.userLists.playlists.filterNotNull(), graph.librarySource.state, account) { playlists, library, onlineSide ->
                    val ready = library as? LibraryState.Ready
                    // Not into one that fills itself: its rules would take them out again.
                    Built(model(text, playlists.filter { it.rules == null }, ready, onlineSide, favourites), picked.songsIn(ready))
                }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { built ->
                    songs = built.songs
                    listView.submit(built.model)
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) Handed.done(intent)
        super.onDestroy()
    }

    /** The page's rows, and the picked songs as the library knows them. */
    private class Built(val model: ListModel, val songs: List<Song>)

    /** The texts the rows need, read on the main thread so the rows can be built off it. */
    private class RowWords(context: Context) : AddToPlaylistRows.Words {
        private val res = context.applicationContext.resources
        private val source = res.getString(R.string.youtube_music_source)
        override fun count(size: Int): String = res.getQuantityString(R.plurals.tracks_count, size, size)
        override fun youTubePlaylist(count: Int?): String =
            if (count == null) source else res.getString(R.string.track_row_subtitle, source, count(count))
        override val heading: String = res.getString(R.string.add_online_heading)
        override val onlyOnline: String = res.getString(R.string.add_online_only)
    }

    /** What is said of songs sent to YouTube Music playlists. */
    private class AddWords(context: Context) : OnlinePlaylistAdds.Words {
        private val res = context.applicationContext.resources
        override fun addedTo(names: String): String = res.getString(R.string.playlist_added_to, names)
        override fun failed(names: String): String = res.getString(R.string.add_online_failed, names)
        override fun partly(added: String, failed: String): String = res.getString(R.string.add_online_partly, added, failed)
        override fun join(first: String, second: String): String = res.getString(R.string.add_online_names, first, second)
    }

    private fun model(text: RowWords, playlists: List<Playlist>, library: LibraryState.Ready?, online: AddToPlaylistRows.Online?, favourites: Boolean): ListModel =
        AddToPlaylistRows.model(playlists, { playlist ->
            listOfNotNull(playlist.cover ?: library?.let { here -> playlist.entries.firstNotNullOfOrNull { here.resolve(it.song)?.thumbnailUrl } })
        }, online, text, favourites)

    /** Does [add] and says what it answers, if anything, whether or not the page is still there: YouTube Music may take a moment. */
    private fun close(add: suspend () -> String?) {
        val app = applicationContext
        app.graph.appScope.launch {
            val said = add() ?: return@launch
            withContext(Dispatchers.Main) { Toast.makeText(app, said, Toast.LENGTH_SHORT).show() }
        }
        finish()
    }

    override fun onNewPlaylist() {
        val titles = graph.userLists.playlists.value.orEmpty().map { it.title }
        PlaylistNameDialog.create(supportFragmentManager, NAMES, titles, getString(R.string.playlist_default_name))
    }

    /** A new playlist has its name (and, in the account, who can see it: [PlaylistNameDialog.Answer.privacy]). */
    private fun onNamed(said: PlaylistNameDialog.Answer) {
        if (said.privacy != null) return createOnline(said.name, said.privacy)
        val app = applicationContext
        val picked = songs
        close {
            val id = app.graph.userLists.createPlaylist(said.name, picked)
            if (id == null) app.getString(R.string.not_saved) else resultText(app, said.name, picked.size, AddResult(picked.size, 0))
        }
    }

    override fun onPlace(place: LibraryItem.PlaceRow.Place) {
        val app = applicationContext
        val picked = songs
        close {
            val event = when (place) {
                LibraryItem.PlaceRow.Place.QUEUE ->
                    PlaceAdds.queue(picked, app.graph.listPlayback, QueueSource(app.getString(R.string.queue_title), PlaybackSourceType.QUEUE))
                LibraryItem.PlaceRow.Place.FAVOURITES -> PlaceAdds.favourites(picked, app.graph.userLists::addFavourites)
            }
            LibrarySnackbars.text(app, event)
        }
    }

    override fun onPlaylist(row: LibraryItem.PlaylistRow) {
        val browseId = row.online
        if (browseId != null) return addOnline(row, browseId)
        val id = row.playlistId ?: return
        val app = applicationContext
        val picked = songs
        close { resultText(app, row.title, picked.size, app.graph.userLists.addToPlaylist(id, picked)) }
    }

    /** The YouTube Music songs picked, into the account's playlist of [row]. */
    private fun addOnline(row: LibraryItem.PlaylistRow, browseId: String) {
        if (row.unavailable) return explainUnusable()
        val app = applicationContext
        val videoIds = onlineSongs.map { it.videoId }
        val words = AddWords(app)
        close {
            val outcome = withContext(Dispatchers.IO) {
                OnlinePlaylistAdds.add(listOf(browseId.removePrefix("VL") to row.title), videoIds) { id, ids -> OnlineMusic.addToPlaylist(id, ids) }
            }
            // The playlist's song count on the Playlists tab follows.
            if (outcome.added.isNotEmpty()) app.graph.syncOnlineLibrary()
            OnlinePlaylistAdds.text(outcome, words)
        }
    }

    override fun onNewOnlinePlaylist(row: LibraryItem.NewOnlinePlaylistRow) {
        if (!row.enabled) return explainUnusable()
        val titles = graph.onlineLibrary.state.value.playlists.map { it.title }
        PlaylistNameDialog.createOnline(supportFragmentManager, NAMES, titles, getString(R.string.playlist_default_name))
    }

    private fun createOnline(title: String, privacy: PlaylistPrivacy) {
        val app = applicationContext
        val videoIds = onlineSongs.map { it.videoId }
        close {
            val made = withContext(Dispatchers.IO) { OnlineMusic.createPlaylist(title, privacy, videoIds) }
            // The new playlist shows on the Playlists tab with the account's others.
            if (made.isSuccess) app.graph.syncOnlineLibrary()
            if (made.isSuccess) resultText(app, title, videoIds.size, AddResult(videoIds.size, 0)) else app.getString(R.string.add_online_create_failed)
        }
    }

    /** Why the YouTube Music group cannot be used now: no YouTube Music song picked, or offline. */
    private fun explainUnusable() {
        val text = if (onlineSongs.isEmpty()) R.string.add_online_only else R.string.ytm_not_available_offline
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun onSong(item: LibraryItem.SongRow) = Unit
    override fun onGroup(group: LibraryGroup, view: View) = Unit
    override fun onMore(item: LibraryItem, anchor: View) = Unit
    override fun onSort(anchor: View) = Unit
    override fun onPlayAll(shuffle: Boolean) = Unit

    /**
     * The picked songs on their way to the page. They are kept here, in the order they were picked, until the page has done with them: more
     * of them than an Intent holds may be picked. For when Android ends the app behind the page, the Intent has what makes them again: the
     * phone's songs' MediaStore row ids (8 bytes each), and YouTube Music's songs when they are few enough.
     */
    private object Handed {

        /** [songs] as they were picked; made again from the Intent, the phone's songs are [ids] to look up. */
        class Picked(val songs: List<Song>, val ids: List<Long> = emptyList()) {
            fun songsIn(library: LibraryState.Ready?): List<Song> {
                val known = library?.byId.orEmpty()
                return ids.mapNotNull { known[uriOf(it)] } + songs.map { song -> rowOf(song)?.let { known[uriOf(it)] } ?: song }
            }
        }

        private val kept = HashMap<String, List<Song>>()

        /** Puts those of [songs] that can go into a playlist on their way in [to]; false when there are none. */
        fun give(songs: List<Song>, to: Intent): Boolean {
            val online = songs.filter { it.isOnline() }.distinctBy { it.videoId }
            val here = songs.filter { rowOf(it) != null }
            if (online.isEmpty() && here.isEmpty()) return false
            val key = UUID.randomUUID().toString()
            val once = HashSet<String>()
            kept[key] = songs.filter { if (it.isOnline()) once.add(it.videoId) else rowOf(it) != null }
            to.putExtra(EXTRA_HANDED, key).putExtra(EXTRA_SONGS, here.mapNotNull(::rowOf).toLongArray())
            if (online.size > MOST_IN_INTENT) return true
            to.putExtra(EXTRA_ONLINE_IDS, online.map { it.videoId }.toTypedArray())
                .putExtra(EXTRA_ONLINE_TITLES, online.map { it.title }.toTypedArray())
                .putExtra(EXTRA_ONLINE_ARTISTS, online.map { it.artist }.toTypedArray())
                .putExtra(EXTRA_ONLINE_ART, online.map { it.thumbnailUrl.orEmpty() }.toTypedArray())
                .putExtra(EXTRA_ONLINE_LENGTHS, online.map { it.durationText.orEmpty() }.toTypedArray())
            return true
        }

        fun take(intent: Intent): Picked {
            intent.getStringExtra(EXTRA_HANDED)?.let(kept::get)?.let { return Picked(it) }
            val here = intent.getLongArrayExtra(EXTRA_SONGS)?.toList().orEmpty()
            val ids = intent.getStringArrayExtra(EXTRA_ONLINE_IDS).orEmpty()
            val titles = intent.getStringArrayExtra(EXTRA_ONLINE_TITLES).orEmpty()
            val artists = intent.getStringArrayExtra(EXTRA_ONLINE_ARTISTS).orEmpty()
            val art = intent.getStringArrayExtra(EXTRA_ONLINE_ART).orEmpty()
            val lengths = intent.getStringArrayExtra(EXTRA_ONLINE_LENGTHS).orEmpty()
            val online = ids.mapIndexed { i, id ->
                Song(
                    videoId = id,
                    title = titles.getOrElse(i) { "" },
                    artist = artists.getOrElse(i) { "" },
                    thumbnailUrl = art.getOrNull(i)?.takeIf { it.isNotEmpty() },
                    durationText = lengths.getOrNull(i)?.takeIf { it.isNotEmpty() },
                )
            }
            return Picked(online, here)
        }

        fun done(intent: Intent) {
            intent.getStringExtra(EXTRA_HANDED)?.let(kept::remove)
        }

        /** A phone's song's MediaStore row. One from the player has its content address but not the number itself. */
        private fun rowOf(song: Song): Long? = if (song.isOnline()) null else song.localId ?: song.localUri?.substringAfterLast('/')?.toLongOrNull()

        private fun uriOf(row: Long): String = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, row).toString()
    }

    companion object {
        /** What this page is called where its name dialogs answer. */
        private const val NAMES = "names"
        private const val EXTRA_SONGS = "songs"
        private const val EXTRA_HANDED = "handed"
        private const val EXTRA_FAVOURITES = "favourites"
        private const val EXTRA_ONLINE_IDS = "online_ids"
        private const val EXTRA_ONLINE_TITLES = "online_titles"
        private const val EXTRA_ONLINE_ARTISTS = "online_artists"
        private const val EXTRA_ONLINE_ART = "online_art"
        private const val EXTRA_ONLINE_LENGTHS = "online_lengths"

        /** About 150 KB of titles, artists and addresses; an Intent holds a megabyte with everything else that is under way. */
        private const val MOST_IN_INTENT = 300

        /** Opens the page for [songs]; with none that can go into a playlist, it does not open. [favourites]: they may go there as well. */
        fun open(activity: Activity, songs: List<Song>, favourites: Boolean = true) {
            intent(activity, songs, favourites)?.let(activity::startActivity)
        }

        /** The way to the page for [songs]; null when none of them can go into a playlist. */
        fun intent(context: Context, songs: List<Song>, favourites: Boolean = true): Intent? =
            Intent(context, AddToPlaylistActivity::class.java).putExtra(EXTRA_FAVOURITES, favourites).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .takeIf { Handed.give(songs, it) }

        /** What is said after [asked] songs went to the playlist [title]. */
        fun resultText(context: Context, title: String, asked: Int, result: AddResult): String {
            val res = context.resources
            return when {
                result.added == 0 -> context.getString(R.string.playlist_all_there, title)
                result.alreadyThere > 0 -> res.getQuantityString(R.plurals.playlist_added_some, result.alreadyThere, title, result.alreadyThere)
                asked == 1 -> context.getString(R.string.playlist_added_to, title)
                else -> res.getQuantityString(R.plurals.playlist_added_count, result.added, result.added, title)
            }
        }
    }
}
