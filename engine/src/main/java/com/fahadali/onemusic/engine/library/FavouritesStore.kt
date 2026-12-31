package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import java.io.File

/** One favourite song and when it was added. */
@Serializable
data class Favourite(val added: Long, val song: StoredSong) {
    val key: String get() = song.key
}

/** The favourites file, newest first. */
@Serializable
data class FavouritesFile(val items: List<Favourite> = emptyList())

/**
 * The user's favourite songs, newest first, in `favourites.json` ([FILE_NAME]) under the app's files folder ([JsonFileStore]).
 * Their own list and their own tab, not a playlist. A song is known by its [storeKey] (its content URI).
 */
class FavouritesStore(
    file: File,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val store = JsonFileStore(file, FavouritesFile.serializer(), SCHEMA_VERSION, ::FavouritesFile, scope, io)

    /** The favourites, newest first; null until the file has been read. */
    val items: StateFlow<List<Favourite>?> = store.value.map { it?.items }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The favourites' keys ([storeKey]), for hearts on rows and buttons. Empty until the file has been read. */
    val ids: StateFlow<Set<String>> = store.value
        .map { file -> file?.items?.mapTo(HashSet()) { it.key } ?: emptySet() }
        .stateIn(scope, SharingStarted.Eagerly, emptySet())

    val readOnly: StateFlow<Boolean> = store.readOnly

    suspend fun load(): List<Favourite> = store.load().items

    /** Whether [song] is a favourite (once the file has been read). */
    fun isFavourite(song: Song): Boolean = song.storeKey in ids.value

    /** Adds [song] at the top, or takes it out if it is there. Its new state: true when it is now a favourite; null if refused. */
    suspend fun toggle(song: Song): Boolean? = store.edit { file ->
        val key = song.storeKey
        if (file.items.any { it.key == key }) {
            file.copy(items = file.items.filterNot { it.key == key }) to false
        } else {
            file.copy(items = listOf(Favourite(clock(), StoredSong.of(song))) + file.items) to true
        }
    }

    /** Adds [songs] at the top (those not there already), in the order given. How many were added. */
    suspend fun add(songs: List<Song>): Int = store.edit { file ->
        val have = file.items.mapTo(HashSet()) { it.key }
        val now = clock()
        val added = songs.filter { have.add(it.storeKey) }.map { Favourite(now, StoredSong.of(it)) }
        (if (added.isEmpty()) file else file.copy(items = added + file.items)) to added.size
    } ?: 0

    /** Takes [keys] out; returns them with their places, for [restore] (Undo). */
    suspend fun remove(keys: Collection<String>): List<IndexedValue<Favourite>> = store.edit { file ->
        val removed = file.items.withIndex().filter { it.value.key in keys }
        (if (removed.isEmpty()) file else file.copy(items = file.items.filterNot { it.key in keys })) to removed
    } ?: emptyList()

    /** Puts removed favourites back where they were. */
    suspend fun restore(removed: List<IndexedValue<Favourite>>) {
        if (removed.isEmpty()) return
        store.update { file ->
            val list = file.items.filterNot { kept -> removed.any { it.value.key == kept.key } }.toMutableList()
            for ((index, favourite) in removed.sortedBy { it.index }) list.add(index.coerceIn(0, list.size), favourite)
            file.copy(items = list)
        }
    }

    /**
     * Keeps every favourite [library] finds under another URI (MediaStore renumbered it, the file moved, a backup came from another
     * phone) under the URI it has now, so hearts and removing go by the song on the phone. Favourites that now turn out to be one
     * song are kept once (the newest). Favourites not found are left as they are. Whether anything changed.
     */
    suspend fun follow(library: LibraryState.Ready): Boolean = store.edit { file ->
        val seen = HashSet<String>()
        val items = ArrayList<Favourite>(file.items.size)
        var changed = false
        for (favourite in file.items) {
            val found = library.resolve(favourite.song)
            val next = if (found != null && found.storeKey != favourite.key) {
                changed = true
                favourite.copy(song = StoredSong.of(found))
            } else {
                favourite
            }
            if (seen.add(next.key)) items += next else changed = true
        }
        (if (changed) file.copy(items = items) else file) to changed
    } ?: false

    suspend fun export(): FavouritesFile = store.load()

    suspend fun import(file: FavouritesFile): Boolean = store.replace(file)

    suspend fun flush(): Boolean = store.flush()

    companion object {
        const val FILE_NAME = "favourites.json"
        const val SCHEMA_VERSION = 1
    }
}
