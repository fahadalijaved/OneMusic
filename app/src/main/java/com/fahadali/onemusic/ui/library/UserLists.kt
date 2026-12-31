package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.AddResult
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistEntry
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.ListeningStore
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.youtube.LikeSync
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * What the library pages keep of their own: the favourites, the playlists and the listening history the smart playlists come from.
 * The app's stores ([of]); tests make theirs on files of their own.
 */
interface UserLists {
    /** The favourites, newest first; null until their file has been read. */
    val favourites: StateFlow<List<Favourite>?>

    /** The keys of the favourite songs ([com.fahadali.onemusic.engine.library.storeKey]). */
    val favouriteKeys: StateFlow<Set<String>>

    /** The playlists in custom order; null until their file has been read. */
    val playlists: StateFlow<List<Playlist>?>

    /** Reads the favourites and playlists files if they have not been read (the flows then have them). */
    suspend fun load()

    /** The listening history, newest month first (read on the IO threads). */
    suspend fun listening(): List<StoredBucket>

    /** All of it, however long ago: whether a song was ever played. */
    suspend fun allListening(): List<StoredBucket> = listening()

    /** [song] in or out of the favourites: true if it is one now; null if the file cannot be written. */
    suspend fun toggleFavourite(song: Song): Boolean?

    /** [songs] into the favourites; how many were not there already. */
    suspend fun addFavourites(songs: List<Song>): Int

    suspend fun removeFavourites(keys: Collection<String>): List<IndexedValue<Favourite>>

    suspend fun restoreFavourites(removed: List<IndexedValue<Favourite>>)

    /** A new playlist named [title] holding [songs]; its id, or null when refused. */
    suspend fun createPlaylist(title: String, songs: List<Song> = emptyList()): String?

    suspend fun renamePlaylist(id: String, title: String): Boolean

    suspend fun deletePlaylists(ids: Collection<String>): List<IndexedValue<Playlist>>

    suspend fun restorePlaylists(removed: List<IndexedValue<Playlist>>)

    /** [songs] at the end of the playlist [id] ("No duplicates in playlists" decides about songs already in it). */
    suspend fun addToPlaylist(id: String, songs: List<Song>): AddResult

    suspend fun removeEntries(id: String, entryIds: Collection<String>): List<IndexedValue<PlaylistEntry>>

    suspend fun restoreEntries(id: String, removed: List<IndexedValue<PlaylistEntry>>)

    /** The playlist [id]'s entries in the order [entryIds] gives. */
    suspend fun reorderEntries(id: String, entryIds: List<String>): Boolean

    /** The playlists in the custom order [ids] gives. */
    suspend fun reorderPlaylists(ids: List<String>)

    companion object {
        fun of(
            favourites: FavouritesStore,
            playlists: PlaylistStore,
            listening: ListeningStore?,
            settings: SettingsStore,
            io: CoroutineDispatcher = Dispatchers.IO,
        ): UserLists = object : UserLists {
            override val favourites: StateFlow<List<Favourite>?> = favourites.items
            override val favouriteKeys: StateFlow<Set<String>> = favourites.ids
            override val playlists: StateFlow<List<Playlist>?> = playlists.playlists

            override suspend fun load() {
                favourites.load()
                playlists.load()
            }

            override suspend fun listening(): List<StoredBucket> = months(LISTENING_MONTHS)

            override suspend fun allListening(): List<StoredBucket> = months(Int.MAX_VALUE)

            private suspend fun months(most: Int): List<StoredBucket> {
                val store = listening ?: return emptyList()
                return withContext(io) {
                    store.flushAndAwait()
                    store.months().asReversed().take(most).mapNotNull(store::read)
                }
            }

            override suspend fun toggleFavourite(song: Song) = favourites.toggle(song)
            override suspend fun addFavourites(songs: List<Song>) = favourites.add(songs)
            override suspend fun removeFavourites(keys: Collection<String>) = favourites.remove(keys)
            override suspend fun restoreFavourites(removed: List<IndexedValue<Favourite>>) = favourites.restore(removed)
            override suspend fun createPlaylist(title: String, songs: List<Song>) = playlists.create(title, songs)
            override suspend fun renamePlaylist(id: String, title: String) = playlists.rename(id, title)
            override suspend fun deletePlaylists(ids: Collection<String>) = playlists.delete(ids)
            override suspend fun restorePlaylists(removed: List<IndexedValue<Playlist>>) = playlists.restore(removed)
            override suspend fun addToPlaylist(id: String, songs: List<Song>) =
                playlists.add(id, songs, allowDuplicates = !settings[Keys.NO_DUPLICATES_IN_PLAYLIST])
            override suspend fun removeEntries(id: String, entryIds: Collection<String>) = playlists.removeEntries(id, entryIds)
            override suspend fun restoreEntries(id: String, removed: List<IndexedValue<PlaylistEntry>>) = playlists.restoreEntries(id, removed)
            override suspend fun reorderEntries(id: String, entryIds: List<String>) = playlists.replaceOrder(id, entryIds)
            override suspend fun reorderPlaylists(ids: List<String>) = playlists.reorder(ids)
        }

        /**
         * [lists], with every heart on a YouTube Music track sent to the account too ([LikeSync]): into the favourites is a like, out
         * of them is no rating. What the stores say decides; the account follows.
         */
        fun withLikes(lists: UserLists, likes: LikeSync): UserLists = object : UserLists by lists {
            override suspend fun toggleFavourite(song: Song): Boolean? =
                lists.toggleFavourite(song)?.also { favourite -> likes.changed(song, favourite) }

            override suspend fun addFavourites(songs: List<Song>): Int {
                val before = lists.favouriteKeys.value
                return lists.addFavourites(songs).also {
                    likes.changed(songs.filter { it.storeKey !in before }, favourite = true)
                }
            }

            override suspend fun removeFavourites(keys: Collection<String>): List<IndexedValue<Favourite>> =
                lists.removeFavourites(keys).also { removed -> likes.changed(removed.map { it.value.song.toSong("") }, favourite = false) }

            override suspend fun restoreFavourites(removed: List<IndexedValue<Favourite>>) {
                lists.restoreFavourites(removed)
                likes.changed(removed.map { it.value.song.toSong("") }, favourite = true)
            }
        }

        /** Months of listening that Recently played and Most played look at. */
        const val LISTENING_MONTHS = 6
    }
}
