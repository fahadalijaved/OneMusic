package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The finished downloads and the collections downloaded whole: `filesDir/downloads/downloads.json` (schema 1), one [JsonFileStore]
 * with its rules: read lazily off the main thread, written aside and renamed, a file that does not parse kept aside and started
 * empty, a burst of edits written once.
 *
 * Excluded from backups (res/xml): the files it names are not in one, and after a reinstall the downloads in Music are found again
 * from their tags (D1d).
 */
class DownloadIndex(
    file: File,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
) {

    private val store = JsonFileStore(file, DownloadIndexFile.serializer(), SCHEMA_VERSION, ::DownloadIndexFile, scope, io, clock = clock)

    /** The index; null until read. */
    val value: StateFlow<DownloadIndexFile?> get() = store.value

    suspend fun load(): DownloadIndexFile = store.load()

    /** Records [song] as downloaded, and as one of [collectionId]'s songs when it came with one. */
    suspend fun put(song: DownloadedSong, collectionId: String? = null) {
        store.update { index ->
            val collections = if (collectionId == null) index.collections else index.collections[collectionId]?.let { c ->
                if (song.videoId in c.songIds) index.collections else index.collections + (collectionId to c.copy(songIds = c.songIds + song.videoId))
            } ?: index.collections
            val kept = index.songs[song.videoId]?.let { old -> song.copy(single = song.single || old.single) } ?: song
            index.copy(songs = index.songs + (song.videoId to kept), collections = collections)
        }
    }

    /**
     * Marks [ids] as downloaded on their own too, by the listener (asked for again by themselves): removing their album then keeps
     * them, and Smart downloads never removes them.
     */
    suspend fun markSingle(ids: Collection<String>) {
        store.update { index ->
            val changed = ids.mapNotNull { id ->
                index.songs[id]?.takeIf { !it.single || it.origin != DownloadOrigin.USER }
                    ?.let { id to it.copy(single = true, origin = DownloadOrigin.USER) }
            }
            if (changed.isEmpty()) index else index.copy(songs = index.songs + changed)
        }
    }

    /** Adds [songs] the index does not hold yet (found again after a reinstall); returns how many were added. */
    suspend fun putAll(songs: Collection<DownloadedSong>): Int = store.edit { index ->
        val fresh = songs.filter { it.videoId !in index.songs }
        if (fresh.isEmpty()) index to 0 else index.copy(songs = index.songs + fresh.associateBy { it.videoId }) to fresh.size
    } ?: 0

    /** Replaces [videoId]'s record with [transform]'s (a file moved to the other location). */
    suspend fun updateSong(videoId: String, transform: (DownloadedSong) -> DownloadedSong) {
        store.update { index ->
            val song = index.songs[videoId] ?: return@update index
            val next = transform(song)
            if (next == song) index else index.copy(songs = index.songs + (videoId to next))
        }
    }

    /**
     * Records [collection] (its card on the Downloads page). Downloading a collection again merges into the entry already there: its
     * songs in the new order, any song the old one listed kept, and a kept cover never replaced by none.
     */
    suspend fun putCollection(collection: DownloadCollection) {
        store.update { index ->
            val old = index.collections[collection.id]
            val merged = if (old == null) collection else collection.copy(
                songIds = (collection.songIds + old.songIds).distinct(),
                thumbnailUrl = collection.thumbnailUrl ?: old.thumbnailUrl,
                subtitle = collection.subtitle ?: old.subtitle,
                addedAt = old.addedAt,
            )
            index.copy(collections = index.collections + (collection.id to merged))
        }
    }

    /** Forgets [ids] (their files are the caller's to delete); returns the records that were there. */
    suspend fun remove(ids: Set<String>): List<DownloadedSong> = store.edit { index ->
        val gone = ids.mapNotNull { index.songs[it] }
        if (gone.isEmpty()) return@edit index to emptyList()
        val collections = index.collections.mapValues { (_, c) -> c.copy(songIds = c.songIds - ids) }
        index.copy(songs = index.songs - ids, collections = collections) to gone
    } ?: emptyList()

    /**
     * Forgets the collection [id] and returns the ids of its songs to delete: those in no other collection and not downloaded on
     * their own (a song downloaded by itself, or with another album, stays).
     */
    suspend fun removeCollection(id: String): Set<String> = store.edit { index ->
        val collection = index.collections[id] ?: return@edit index to emptySet()
        val rest = index.collections - id
        val only = tracksOnlyIn(collection, rest.values, index.songs)
        index.copy(collections = rest) to only
    } ?: emptySet()

    /** Marks [videoId]'s file as gone (playback found it missing); the screens offer to download it again. */
    suspend fun markMissing(videoId: String) {
        store.update { index ->
            val song = index.songs[videoId] ?: return@update index
            if (song.missing) index else index.copy(songs = index.songs + (videoId to song.copy(missing = true)))
        }
    }

    /** Waits until every edit is on disk. */
    suspend fun flush(): Boolean = store.flush()

    companion object {
        const val SCHEMA_VERSION = 1

        /** The songs of [collection] that belong to it alone: in none of [others], and not downloaded on their own. */
        fun tracksOnlyIn(
            collection: DownloadCollection,
            others: Collection<DownloadCollection>,
            songs: Map<String, DownloadedSong>,
        ): Set<String> {
            val elsewhere = others.flatMapTo(HashSet()) { it.songIds }
            return collection.songIds.filterTo(LinkedHashSet()) { id ->
                id !in elsewhere && songs[id]?.single != true
            }
        }
    }
}
