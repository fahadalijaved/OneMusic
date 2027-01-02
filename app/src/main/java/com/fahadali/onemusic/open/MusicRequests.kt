package com.fahadali.onemusic.open

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.format.formatDuration
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.SpokenRequest
import com.fahadali.onemusic.engine.playback.SpokenSongs
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.ui.library.list.SmartList
import com.fahadali.onemusic.widget.PlaylistTile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What other apps ask OneMusic to play: an audio file opened from a file manager or a message, and an assistant's "play …".
 *
 * A file that is in the library plays as its song there (its cover, favourite and lyrics with it). Any other plays from the address
 * it came with, named by its tags or its file name.
 */
class MusicRequests(
    private val app: Context,
    private val library: suspend () -> LibraryState,
    private val playlists: suspend () -> List<Playlist>,
    /** YouTube Music's songs for some words; empty when it can't be asked (offline). */
    private val online: suspend (String) -> List<Song>,
    private val play: suspend (List<Song>, QueueSource) -> Boolean,
    private val resume: suspend () -> Unit,
    /** The favourites, newest first. */
    private val favourites: suspend () -> List<Favourite> = { emptyList() },
    /** The songs of a list OneMusic keeps by itself. */
    private val smart: suspend (SmartList) -> List<Song> = { emptyList() },
    /** Plays a page of YouTube Music's (an album, a playlist, an artist), by its browse id, from its first song or shuffled; false when it can't. */
    private val page: suspend (String, QueueSource, shuffle: Boolean) -> Boolean = { _, _, _ -> false },
    /** YouTube Music's song with this id; null when it can't be had. */
    private val song: suspend (String) -> Song? = { null },
    /** Plays the songs in a mixed order, with Shuffle on. */
    private val shuffled: suspend (List<Song>, QueueSource) -> Boolean = play,
) {

    /** The songs [request] means: a playlist by name, else songs on the phone, else YouTube Music's answer. */
    suspend fun songsFor(request: SpokenRequest): List<Song> = withContext(Dispatchers.Default) {
        if (request.anything) return@withContext emptyList()
        val ready = library() as? LibraryState.Ready
        if (request.focus == SpokenRequest.Focus.PLAYLIST) {
            val songs = playlistSongs(request.playlist ?: request.words, ready)
            if (songs.isNotEmpty()) return@withContext songs
        }
        val here = SpokenSongs.find(request, ready?.songs.orEmpty())
        if (here.isNotEmpty()) return@withContext here
        // A playlist named without saying it is one.
        if (request.focus == SpokenRequest.Focus.ANY) {
            val songs = playlistSongs(request.words, ready)
            if (songs.isNotEmpty()) return@withContext songs
        }
        val found = online(request.searchText)
        if (request.wantsOneSong) found.take(1) else found
    }

    private suspend fun playlistSongs(said: String, ready: LibraryState.Ready?): List<Song> {
        val all = playlists()
        val playlist = SpokenSongs.nameFor(said, all.map { it.title })?.let(all::get) ?: return emptyList()
        return playlist.entries.mapNotNull { entry ->
            if (ready != null) ready.resolve(entry.song) else entry.song.takeIf { it.isOnline }?.toSong(unknownArtist = "")
        }
    }

    /** Plays what [request] asks for; false when nothing was found. "Play some music" goes on with the queue. */
    suspend fun play(request: SpokenRequest): Boolean {
        if (request.anything) {
            resume()
            return true
        }
        val songs = songsFor(request)
        if (songs.isEmpty()) return false
        return play(songs, QueueSource(app.getString(R.string.open_source_search), PlaybackSourceType.SEARCH))
    }

    /**
     * Plays the page [key] from its first song, or with [shuffle] in a mixed order (a tile of the playlist widget): one of YouTube Music's ([onlinePage]), the favourites, an
     * album, artist or folder on the phone, or a playlist. False when there is nothing in it to play now.
     */
    suspend fun play(key: String, title: String, onlinePage: Boolean, shuffle: Boolean = false): Boolean {
        if (onlinePage) return page(key, QueueSource(title, PlaybackSourceType.PLAYLIST, key), shuffle)
        val list = SmartList.byKey(key)
        val songs = if (list != null) smart(list) else withContext(Dispatchers.Default) {
            val ready = library() as? LibraryState.Ready
            fun known(song: StoredSong): Song? = if (ready != null) ready.resolve(song) else song.takeIf { it.isOnline }?.toSong(unknownArtist = "")
            when {
                key == PlaylistTile.FAVOURITES -> favourites().mapNotNull { known(it.song) }
                LibraryGroups.kindOf(key) != null -> ready?.group(key)?.let(ready::songsOf).orEmpty()
                else -> playlists().firstOrNull { it.id == key }?.entries.orEmpty().mapNotNull { known(it.song) }
            }
        }
        if (songs.isEmpty()) return false
        val type = when (LibraryGroups.kindOf(key)) {
            GroupKind.ALBUM -> PlaybackSourceType.ALBUM
            GroupKind.ARTIST -> PlaybackSourceType.ARTIST
            GroupKind.FOLDER -> PlaybackSourceType.FOLDER
            else -> PlaybackSourceType.PLAYLIST
        }
        val source = QueueSource(title, type, key.takeIf { it != PlaylistTile.FAVOURITES })
        return if (shuffle) shuffled(songs, source) else play(songs, source)
    }

    /** Plays the song [videoId], shared from YouTube Music; false when it can't be had. */
    suspend fun playShared(videoId: String): Boolean {
        val shared = song(videoId) ?: return false
        return play(listOf(shared), QueueSource(app.getString(R.string.open_source_link), PlaybackSourceType.SEARCH))
    }

    /** Goes on with the queue (or, with none, plays the songs on the phone). */
    suspend fun playOn() = resume()

    /** Plays the audio file at [uri]; false when it can't be read. */
    suspend fun play(uri: Uri): Boolean {
        val song = withContext(Dispatchers.IO) { songAt(uri) } ?: return false
        return play(listOf(song), QueueSource(app.getString(R.string.open_source_file), PlaybackSourceType.LIBRARY))
    }

    /** Plays the audio files at [uris] one after the other; false when none can be read. */
    suspend fun play(uris: List<Uri>): Boolean {
        val songs = withContext(Dispatchers.IO) { uris.mapNotNull { songAt(it) } }
        if (songs.isEmpty()) return false
        return play(songs, QueueSource(app.getString(R.string.open_source_file), PlaybackSourceType.LIBRARY))
    }

    private suspend fun songAt(uri: Uri): Song? {
        if (!isPlayable(uri)) return null
        val (name, size) = nameAndSize(uri)
        (library() as? LibraryState.Ready)?.let { ready -> inLibrary(uri.toString(), uri.path, name, size, ready)?.let { return it } }
        val tags = tagsOf(uri) ?: return null
        val title = tags.title ?: name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: return null
        return Song(
            videoId = uri.toString(),
            title = title,
            artist = tags.artist ?: app.getString(R.string.unknown_artist),
            thumbnailUrl = null,
            durationText = tags.durationMs?.takeIf { it > 0 }?.let(::formatDuration),
            albumName = tags.album,
        )
    }

    /** Only audio another app can hand over: never an address inside OneMusic's own storage. */
    private fun isPlayable(uri: Uri): Boolean = when (uri.scheme) {
        ContentResolver.SCHEME_CONTENT -> uri.authority?.startsWith(app.packageName) != true
        ContentResolver.SCHEME_FILE -> uri.path?.let { path -> !path.contains("/../") && !path.contains(app.packageName) } == true
        else -> false
    }

    /**
     * The permission to read [uri] was given to the screen that was opened, and ends with it; playback goes on after that. Given on to
     * OneMusic itself it lasts until the phone restarts. Called while that screen is still there; a provider that doesn't allow it
     * leaves the song playable for now only.
     */
    fun keepAccess(uri: Uri) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || !isPlayable(uri)) return
        runCatching { app.grantUriPermission(app.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun nameAndSize(uri: Uri): Pair<String?, Long?> {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri.lastPathSegment to null
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (!it.moveToFirst()) return@use null
                val name = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val size = it.getColumnIndex(OpenableColumns.SIZE)
                (if (name >= 0 && !it.isNull(name)) it.getString(name) else null) to (if (size >= 0 && !it.isNull(size)) it.getLong(size) else null)
            }
        }.getOrNull() ?: (null to null)
    }

    private class Tags(val title: String?, val artist: String?, val album: String?, val durationMs: Long?)

    /** The file's tags; null when it can't be opened as audio at all. */
    private fun tagsOf(uri: Uri): Tags? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(app, uri)
            fun text(key: Int) = retriever.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
            Tags(
                title = text(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = text(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = text(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = text(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {

        /**
         * The library's song a file opened from outside is: by its MediaStore address, or by the end of its path (a file manager's own
         * address ends in the file's real one, "/device_storage/Music/a.mp3"). [path], [name] and [size] as the address and its provider
         * give them. A file name counts only with the very same size: every phone has an "audio.mp3".
         */
        internal fun inLibrary(address: String, path: String?, name: String?, size: Long?, library: LibraryState.Ready): Song? {
            library.byId[address]?.let { return it }
            MEDIA_ID.find(address)?.groupValues?.get(1)?.toLongOrNull()?.let { id ->
                library.songs.firstOrNull { it.localId == id }?.let { return it }
            }
            path?.let { full ->
                library.byPath[full]?.let { return it }
                val parts = full.trim('/').split('/')
                // From the longest end down to "folder/file": what comes before is the provider's own.
                for (from in 0..parts.size - 2) {
                    val tail = "/" + parts.subList(from, parts.size).joinToString("/")
                    library.songs.filter { it.localPath?.endsWith(tail) == true }.singleOrNull()?.let { return it }
                }
            }
            if (name == null || size == null || size <= 0) return null
            return library.songs.filter { it.sizeBytes == size && it.localPath?.substringAfterLast('/') == name }.singleOrNull()
        }

        private val MEDIA_ID = Regex("^content://media/(?!internal/)[^/]+/(?:audio/media|file)/(\\d+)")
    }
}
