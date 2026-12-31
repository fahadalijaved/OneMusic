package com.fahadali.onemusic.engine.search

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.browseTypeOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale

/** What a recent search names. */
@Serializable
enum class SearchKind {
    /** Words typed and searched for. */
    QUERY,
    TRACK,
    ALBUM,
    ARTIST,
    FOLDER,
    PLAYLIST,

    /** A YouTube Music album, artist or playlist page; [SearchEntry.key] is its browse id (its kind: [browseTypeOf]). */
    BROWSE,
}

/**
 * One recent search: words typed ([SearchKind.QUERY], [key] the words), or a result tapped ([key] the song's URI, the group's key
 * or the playlist's id).
 */
@Serializable
data class SearchEntry(
    val kind: SearchKind,
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val art: String? = null,
    val at: Long = 0L,
)

/** What tapping a recent search does. */
sealed interface SearchTarget {
    /** Search for these words again. */
    data class Query(val text: String) : SearchTarget

    /** Play this song (by its URI). */
    data class Song(val uri: String) : SearchTarget

    /** Open this album, artist or folder page (by its library key). */
    data class Page(val key: String) : SearchTarget

    /** Open this playlist (by its id). */
    data class Playlist(val id: String) : SearchTarget

    /** Open this YouTube Music page (by its browse id). */
    data class Online(val browseId: String) : SearchTarget
}

/**
 * The kind [this] is shown as: a YouTube Music page as the album, artist or playlist it is ([browseTypeOf] its key); a page of
 * another kind (a podcast show) stays [SearchKind.BROWSE].
 */
fun SearchEntry.shownKind(): SearchKind = if (kind != SearchKind.BROWSE) kind else when (browseTypeOf(key)) {
    BrowseType.ALBUM -> SearchKind.ALBUM
    BrowseType.ARTIST -> SearchKind.ARTIST
    BrowseType.PLAYLIST -> SearchKind.PLAYLIST
    BrowseType.OTHER -> SearchKind.BROWSE
}

/** What tapping [this] does: only a song plays; words search again; everything else opens its page. */
fun SearchEntry.target(): SearchTarget = when (kind) {
    SearchKind.QUERY -> SearchTarget.Query(key)
    SearchKind.TRACK -> SearchTarget.Song(key)
    SearchKind.ALBUM, SearchKind.ARTIST, SearchKind.FOLDER -> SearchTarget.Page(key)
    SearchKind.PLAYLIST -> SearchTarget.Playlist(key)
    SearchKind.BROWSE -> SearchTarget.Online(key)
}

/**
 * The YouTube Music song a [SearchKind.TRACK] entry names (its key the song's `onemusic-src` address, or its bare video id), rebuilt
 * from what the entry kept: title, the subtitle as the artist, the art. Null for anything else, a song on the phone included (the
 * library finds that one by its URI).
 */
fun SearchEntry.toSong(): Song? {
    if (kind != SearchKind.TRACK) return null
    val videoId = YouTubeUris.videoIdOf(key) ?: key.takeIf(YouTubeUris::isVideoId) ?: return null
    return Song(videoId = videoId, title = title, artist = subtitle.orEmpty(), thumbnailUrl = art)
}

/**
 * [this] with a kind that matches its key: a page's browse id kept as a [SearchKind.TRACK] (a podcast show, say) is a
 * [SearchKind.BROWSE] page, and opens rather than plays. Anything else is returned as it is.
 */
fun SearchEntry.withCorrectedType(): SearchEntry {
    if (kind != SearchKind.TRACK) return this
    if (YouTubeUris.videoIdOf(key) != null || YouTubeUris.isVideoId(key) || key.contains("://")) return this
    return if (BROWSE_PREFIXES.any(key::startsWith)) copy(kind = SearchKind.BROWSE) else this
}

/** How YouTube Music's browse ids begin: channels, releases, podcast shows, playlists. */
private val BROWSE_PREFIXES = listOf("UC", "MPRE", "MPSP", "VL", "PL", "OLAK")

/** The search history file, newest first. */
@Serializable
data class SearchHistoryFile(val entries: List<SearchEntry> = emptyList())

/**
 * Recent searches, newest first, at most [MAX_ENTRIES], in `search-history.json` ([FILE_NAME]) under the app's files folder: a file
 * of its own, so the settings file keeps a single writer. Kept on this phone only. Recording one again moves it to the top (the same
 * kind and key, case set aside, is one entry). [enabled] off (Settings), nothing new is recorded; what is there stays until cleared.
 */
class SearchHistoryStore(
    file: File,
    scope: CoroutineScope,
    private val enabled: () -> Boolean = { true },
    io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // Version 2 added SearchKind.BROWSE: a version-1 file reads as it is. An older build finds version 2 and never writes it, so an
    // entry it has no kind for never makes it throw the file away.
    private val store = JsonFileStore(file, SearchHistoryFile.serializer(), SCHEMA_VERSION, ::SearchHistoryFile, scope, io, migrate = { _, body -> body })

    /** Newest first; empty until the file has been read. */
    val entries: StateFlow<List<SearchEntry>> =
        store.value.map { file -> file?.entries.orEmpty().map { it.withCorrectedType() } }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun load(): List<SearchEntry> = store.load().entries.map { it.withCorrectedType() }

    /** Records [entry] at the top (with the time now). Blank words are not recorded. False when nothing was recorded. */
    suspend fun record(entry: SearchEntry): Boolean {
        if (!enabled()) return false
        val cleaned = if (entry.kind == SearchKind.QUERY) entry.copy(key = entry.key.trim(), title = entry.title.trim()) else entry
        if (cleaned.key.isBlank()) return false
        val stamped = cleaned.copy(at = clock())
        return store.update { file ->
            val rest = file.entries.filterNot { it.sameAs(stamped) }
            file.copy(entries = (listOf(stamped) + rest).take(MAX_ENTRIES))
        } != null
    }

    /** Words typed and searched for. */
    suspend fun recordQuery(text: String) = record(SearchEntry(SearchKind.QUERY, text, text))

    suspend fun remove(kind: SearchKind, key: String) {
        store.update { file ->
            val left = file.entries.filterNot { it.kind == kind && it.key.lowercase(Locale.ROOT) == key.lowercase(Locale.ROOT) }
            if (left.size == file.entries.size) file else file.copy(entries = left)
        }
    }

    suspend fun clear() {
        store.update { file -> if (file.entries.isEmpty()) file else SearchHistoryFile() }
    }

    suspend fun export(): SearchHistoryFile = store.load()

    suspend fun import(file: SearchHistoryFile): Boolean = store.replace(file.copy(entries = file.entries.take(MAX_ENTRIES)))

    suspend fun flush(): Boolean = store.flush()

    private fun SearchEntry.sameAs(other: SearchEntry) =
        kind == other.kind && key.lowercase(Locale.ROOT) == other.key.lowercase(Locale.ROOT)

    companion object {
        const val FILE_NAME = "search-history.json"
        const val SCHEMA_VERSION = 2

        /** Deep enough to be useful, short enough to take in at a glance. */
        const val MAX_ENTRIES = 20
    }
}
