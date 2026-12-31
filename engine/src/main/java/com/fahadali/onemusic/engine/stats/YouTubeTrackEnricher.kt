package com.fahadali.onemusic.engine.stats

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Fills in a YouTube Music track's album and artist links for listening history, without ever making the recorder wait: the first
 * time a track is seen its links are asked for once ([links], in [scope]), and the answer is used from then on. Until it comes, the
 * song is recorded as it is. A file on the phone is never asked about.
 */
class YouTubeTrackEnricher(
    private val scope: CoroutineScope,
    private val links: suspend (String) -> Result<Song> = { OnlineMusic.trackLinks(it) },
) : TrackEnricher {

    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val found = ConcurrentHashMap<String, Song>()

    override fun enrich(song: Song): Song {
        if (!song.isOnline()) return song
        val id = song.videoId
        found[id]?.let { return merge(song, it) }
        if (asked.add(id)) {
            scope.launch { links(id).onSuccess { found[id] = it } }
        }
        return song
    }

    private fun merge(song: Song, linked: Song): Song = song.copy(
        albumName = song.albumName?.takeIf { it.isNotBlank() } ?: linked.albumName,
        albumId = song.albumId ?: linked.albumId,
        artistId = song.artistId ?: linked.artistId,
        artists = song.artists.takeIf { it.isNotEmpty() } ?: linked.artists,
    )
}
