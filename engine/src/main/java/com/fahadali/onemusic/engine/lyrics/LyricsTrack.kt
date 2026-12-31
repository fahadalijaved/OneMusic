package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isLocalTrackId
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris

/**
 * The song lyrics are looked up for.
 *
 * [videoId] is set for a YouTube Music song (streamed or downloaded), [localUri] for anything with a file on the phone: a song on the
 * phone, or a download's file. A downloaded YouTube Music song has both: its file is read first, and the network is asked by its
 * video id. [mediaId] is the queue item's id. [durationMs] is 0 when not known yet (LRCLIB and KuGou then match less well).
 */
data class LyricsTrack(
    val mediaId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val videoId: String? = null,
    val localUri: String? = null,
    /** The recording's ISRC, where a tag named it (lrc.red then fetches its document directly). */
    val isrc: String? = null,
) {
    /**
     * The name this song's lyrics are kept under (the cache, the per-song offset and choice): `yt:<videoId>` for a YouTube Music song,
     * `local:<mediaId>:<seconds>` for a file on the phone (the length tells two edits of a file apart once it is replaced).
     */
    val key: String
        get() = if (videoId != null) "yt:$videoId" else "local:$mediaId:${durationMs / 1000}"

    companion object {
        /**
         * The track for [song]; [downloadedUri] is its download's file, when it has one. [durationMs] is the player's figure where
         * it has one, else the row's own "m:ss".
         */
        fun of(song: Song, durationMs: Long = 0L, downloadedUri: String? = null): LyricsTrack {
            val local = song.localUri ?: song.videoId.takeIf(::isLocalTrackId)
            val videoId = song.videoId.takeIf { local == null && YouTubeUris.isVideoId(it) }
                ?: song.videoId.takeIf { downloadedUri != null && YouTubeUris.isVideoId(it) }
            return LyricsTrack(
                mediaId = song.videoId,
                title = song.title,
                artist = song.artist,
                album = song.albumName,
                durationMs = durationMs.takeIf { it > 0 } ?: parseDuration(song.durationText),
                videoId = videoId,
                localUri = downloadedUri ?: local,
            )
        }

        /** "3:25" or "1:02:03" as milliseconds; 0 for anything else. */
        fun parseDuration(text: String?): Long {
            val parts = text?.trim()?.split(':')?.takeIf { it.size in 2..3 } ?: return 0L
            val numbers = parts.map { it.toLongOrNull() ?: return 0L }
            return numbers.fold(0L) { total, part -> total * 60 + part } * 1000
        }
    }
}
