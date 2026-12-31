package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.format.formatDuration
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

/**
 * A song as a playlist, the favourites or a backup keep it: enough to find it again after MediaStore has renumbered its files, and
 * to show it while it cannot be found. Nothing queue-only (tier, entry ids, where it was played from) is kept.
 *
 * [id] is MediaStore's row id for a file on the phone, or a YouTube Music track's video id; [uri] a file's content URI, which is
 * also its [key] (a YouTube Music track has none: its id is its key). [artworkUrl]: a YouTube Music track's cover (a file's comes
 * from the phone). Files written before it existed read without it.
 */
@Serializable
data class StoredSong(
    val id: String,
    val uri: String? = null,
    val path: String? = null,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val albumId: String? = null,
    val artistId: String? = null,
    val durationMs: Long? = null,
    val track: Int? = null,
    val year: Int? = null,
    val dateAdded: Long? = null,
    val artworkUrl: String? = null,
) {
    /** What the song is told apart by in the stores: its content URI, or its id when it has none. */
    val key: String get() = uri ?: id

    /** A YouTube Music track (no file, a video id), which is itself wherever it is listed: never "not on this phone". */
    val isOnline: Boolean get() = uri == null && YouTubeUris.isVideoId(id)

    /**
     * The song to show (and play, if its file is still there) when the library cannot find it: what was kept, with
     * [unknownArtist] for a missing credit.
     */
    fun toSong(unknownArtist: String): Song = Song(
        videoId = uri ?: id,
        title = title,
        artist = artist ?: unknownArtist,
        thumbnailUrl = uri?.let { LocalTracks.artworkUri(it) } ?: artworkUrl,
        durationText = durationMs?.takeIf { it > 0 }?.let(::formatDuration),
        artistId = artistId,
        albumId = albumId,
        albumName = album,
        localUri = uri,
        localPath = path,
        localDateAddedSeconds = dateAdded,
        trackNumber = track,
        localId = id.toLongOrNull()?.takeIf { uri != null },
        year = year,
    )

    companion object {
        /** [song] as kept: its lasting fields only. */
        fun of(song: Song): StoredSong = StoredSong(
            id = song.localId?.toString() ?: song.videoId,
            uri = song.localUri,
            path = song.localPath,
            title = song.title,
            artist = song.artist,
            album = song.albumName,
            albumId = song.albumId,
            artistId = song.artistId,
            durationMs = song.durationMillis().takeIf { it > 0 },
            track = song.trackNumber,
            year = song.year,
            dateAdded = song.localDateAddedSeconds,
            artworkUrl = song.thumbnailUrl?.takeIf { song.isOnline() },
        )

        /** How far two lengths may differ and still be one recording (a re-scan can read a length a little differently). */
        const val LENGTH_SLACK_MS = 2_000L
    }
}

/** What a song is told apart by in the stores ([StoredSong.key]): its content URI, or its id. */
val Song.storeKey: String get() = localUri ?: videoId

/**
 * The song on this phone a kept one is, looked for in [ready] in this order: by content URI, by file path, then by title and artist
 * (case set aside) with lengths within [StoredSong.LENGTH_SLACK_MS]. The last two find songs again after MediaStore renumbered its
 * files (a card put back in, a full re-scan, a backup restored on another phone). A URI hit counts only when the song there is
 * still the kept one (same path, or same title with lengths that agree): MediaStore hands a freed row id to another file. Null when
 * none matches: the song is listed as not on this phone, never dropped. A YouTube Music track ([StoredSong.isOnline]) is not on the
 * phone to be found: it is itself.
 */
fun LibraryState.Ready.resolve(stored: StoredSong): Song? {
    if (stored.isOnline) return stored.toSong(unknownArtist = "")
    stored.uri?.let(byId::get)?.takeIf { it.isStill(stored) }?.let { return it }
    stored.path?.let(byPath::get)?.let { return it }
    val candidates = byTitle[stored.title.lowercase(Locale.ROOT)] ?: return null
    val artist = stored.artist?.lowercase(Locale.ROOT)
    return candidates.firstOrNull { song ->
        (artist == null || song.artist.lowercase(Locale.ROOT) == artist) &&
            lengthsAgree(stored.durationMs, song.durationMillis())
    }
}

/** Whether this song, found at [stored]'s URI, is the one kept there and not another file that took over its row id. */
private fun Song.isStill(stored: StoredSong): Boolean =
    (stored.path != null && localPath == stored.path) ||
        (title.equals(stored.title, ignoreCase = true) && lengthsAgree(stored.durationMs, durationMillis()))

/**
 * The song a listening-history entry ([id], its content URI, with the [title] and [artist] it played under) is on this phone: as
 * [resolve], without a path or length to go by. A YouTube Music track is itself, as it was played ([album], [art]).
 */
fun LibraryState.Ready.resolveListened(id: String, title: String, artist: String, album: String? = null, art: String? = null): Song? =
    if (YouTubeUris.isVideoId(id)) {
        if (title.isBlank()) null
        else StoredSong(id = id, title = title, artist = artist, album = album, artworkUrl = art).toSong(unknownArtist = "")
    } else if (title.isBlank()) {
        byId[id]
    } else {
        resolve(StoredSong(id = id, uri = id.takeIf { it.startsWith("content:") }, title = title, artist = artist.ifBlank { null }))
    }

private fun lengthsAgree(kept: Long?, found: Long): Boolean =
    kept == null || kept <= 0 || found <= 0 || abs(kept - found) <= StoredSong.LENGTH_SLACK_MS
