package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import kotlinx.coroutines.delay

/**
 * Keeps the playlists downloaded whole in step with their online copies (Smart downloads' "Followed playlists and albums"): songs
 * added to a downloaded playlist are downloaded too.
 *
 * What is new is worked out afresh on every run, and nothing about it is stored until it has been dealt with: a run lost at any point
 * (Android stopping the job, the process dying, a page failing) leaves the remaining songs new, and the next run finds them again.
 *
 * Only ever adds. A song the listener removed is still named by its collection's record, so it does not come back; a song removed
 * online keeps its file. Over [ASK_ABOVE] new songs at once, the listener is asked first (a notification) instead.
 */
object CollectionFollow {

    /** The most new songs of one collection a run downloads without asking. */
    const val ASK_ABOVE = 50

    /** Between requests for pages and for playlists: none of this is in a hurry. */
    const val PAUSE_MS = 400L

    /**
     * A playlist read: [songs] in its order, and whether the read reached its end ([complete]; false when a page failed, and [songs]
     * are then what came before it, which is still worth acting on since following only ever adds).
     */
    class Listing(val songs: List<Song>, val complete: Boolean, val cover: String? = null)

    /** How a downloaded collection is followed. */
    sealed interface Source {
        /** A YouTube Music playlist, read under the id YouTube answers to. */
        data class Online(val browseId: String) : Source

        /** The Favourites tab's YouTube Music songs (no request: the favourites are on the phone). */
        data object Favourites : Source

        /** One of the listener's own playlists (no request either). */
        data class Local(val playlistId: String) : Source
    }

    /**
     * Every song of a playlist, however many pages it runs to. Every page is read every time: a new song can be anywhere in a
     * playlist, and one added with one removed leaves its count unchanged. Only the rows a page lists as its own count, so the
     * suggestions offered to round a playlist out never join it. A page that adds nothing new is a feed that looped back on itself
     * with a token still attached: the read ends there.
     */
    suspend fun readWholePlaylist(
        first: suspend () -> Result<OnlineMusic.SongPage>,
        more: suspend (String) -> Result<OnlineMusic.SongPage>,
        pauseMs: Long = PAUSE_MS,
    ): Listing {
        val opening = first().getOrNull() ?: return Listing(emptyList(), complete = false)
        val cover = opening.header?.thumbnailUrl
        val songs = LinkedHashMap<String, Song>()
        opening.songs.forEach { songs.putIfAbsent(it.videoId, it) }
        var next = opening.continuation
        while (next != null) {
            if (pauseMs > 0) delay(pauseMs)
            val page = more(next).getOrNull() ?: return Listing(songs.values.toList(), complete = false, cover)
            val before = songs.size
            page.songs.forEach { songs.putIfAbsent(it.videoId, it) }
            if (songs.size == before) break
            next = page.continuation
        }
        return Listing(songs.values.toList(), complete = true, cover)
    }

    /**
     * How [collection] is followed, or null when it is not: an album (it does not change), and anything with no copy to compare
     * against. A YouTube playlist is filed under whichever id it was downloaded from, with or without its `VL`.
     */
    fun sourceOf(collection: DownloadCollection): Source? {
        val id = collection.id
        return when (collection.kind) {
            DownloadCollection.KIND_FAVORITES -> Source.Favourites
            DownloadCollection.KIND_LOCAL_PLAYLIST ->
                id.removePrefix(DownloadCollection.LOCAL_PLAYLIST_PREFIX).takeIf { it.isNotEmpty() && it != id }?.let(Source::Local)
            DownloadCollection.KIND_PLAYLIST -> when {
                ':' in id || id.startsWith("MP") || id.startsWith("OLAK") -> null
                id.startsWith("VL") -> Source.Online(id)
                else -> Source.Online("VL$id")
            }
            else -> null
        }
    }

    /** The songs of [listing] that [collection] has never named. */
    fun newTracks(listing: List<Song>, collection: DownloadCollection): List<Song> {
        val known = collection.songIds.toHashSet()
        return listing.filter { it.videoId !in known }.distinctBy { it.videoId }
    }

    /**
     * [listing] without what is still to be dealt with, in the playlist's own order: what the collection names after a run. A song
     * left out ([handled] did not take it) stays new, so the next run tries it again. Songs the record named that the listing no
     * longer has (removed online) stay at the end: their files are kept.
     */
    fun listingToRecord(listing: List<Song>, collection: DownloadCollection, handled: Set<String>): List<String> {
        val known = collection.songIds.toHashSet()
        val listed = listing.map { it.videoId }.filter { it in known || it in handled }
        return (listed + collection.songIds).distinct()
    }
}
