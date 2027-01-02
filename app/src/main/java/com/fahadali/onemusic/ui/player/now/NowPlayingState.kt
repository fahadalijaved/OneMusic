package com.fahadali.onemusic.ui.player.now

import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import com.fahadali.onemusic.ui.spotify.ConnectPlayer

/** One song as the title shows it, with the identity of its place in the queue (the same song can be queued twice). */
data class InfoSong(val key: String, val title: String, val artist: String) {
    companion object {
        fun of(song: Song) = InfoSong(keyOf(song), song.title, song.artist)

        /** A queue occurrence: the recording and its queue entry. */
        fun keyOf(song: Song) = song.videoId + "\u0000" + (song.queueEntryId ?: "")
    }
}

/** What Now Playing shows, worked out from the playback snapshot ([from]). */
data class NowPlayingState(
    /** Nothing in the queue: the player closes. */
    val idle: Boolean = true,
    val song: InfoSong? = null,
    /** The cover, or null for the music glyph. */
    val artUri: String? = null,
    /** Where the queue came from ("Tracks", an album), or null. */
    val source: String? = null,
    /** The pause glyph shows (playback is meant to run). */
    val playing: Boolean = false,
    /** Waiting for audio while meant to play: a spinner in the play button. */
    val buffering: Boolean = false,
    /** The current song can't be played. */
    val error: Boolean = false,
    val shuffle: Boolean = false,
    /** A Media3 Player.REPEAT_MODE_* value. */
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    /** The track's length, 0 while unknown. */
    val durationMs: Long = 0,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    /** The queue's rows and the current one: the cover swipe's neighbours. */
    val queue: List<Song> = emptyList(),
    val currentIndex: Int = 0,
    val spotify: Boolean = false,
) {
    /**
     * The song a swipe on the cover goes to, toward [next] or back, or null when the queue has none that way. However long this one has
     * played: the cover coming in is that song's, so it never starts this one again.
     */
    fun beside(next: Boolean): CoverSwipe.Beside? =
        neighbourRow(queue.size, currentIndex, next, available = if (next) hasNext else hasPrevious)?.let { CoverSwipe.Beside(it, queue[it].thumbnailUrl) }

    companion object {
        internal fun from(snapshot: PlayerSnapshot, track: ConnectPlayer?): NowPlayingState {
            if (track == null) return from(snapshot)
            return NowPlayingState(
                idle = false, spotify = true, playing = track.playing, buffering = track.buffering,
                artUri = track.cover, durationMs = track.position.durationMs,
                song = InfoSong(track.uri.ifEmpty { "spotify:" + track.title }, track.title, track.artist),
                source = "Spotify", hasNext = true, hasPrevious = true,
                shuffle = track.shuffle, repeatMode = track.repeatMode,
            )
        }

        fun from(snapshot: PlayerSnapshot): NowPlayingState {
            val song = snapshot.current ?: return NowPlayingState()
            return NowPlayingState(
                idle = false,
                song = InfoSong.of(song),
                artUri = song.thumbnailUrl,
                source = song.playbackSource?.takeIf { it.isNotBlank() },
                playing = snapshot.playWhenReady,
                buffering = snapshot.buffering,
                error = snapshot.errorCode != null,
                shuffle = snapshot.shuffle,
                repeatMode = snapshot.repeatMode,
                speed = snapshot.speed,
                durationMs = snapshot.durationMs,
                hasNext = snapshot.hasNext,
                hasPrevious = snapshot.hasPrevious,
                queue = snapshot.queue,
                currentIndex = snapshot.currentIndex,
            )
        }
    }
}

/**
 * The row next to [index] in a queue of [size], toward [next] or back, wrapping at either end as repeat-all does (the queue is the play
 * order, shuffle included), or null when that way is not [available].
 */
fun neighbourRow(size: Int, index: Int, next: Boolean, available: Boolean): Int? {
    if (!available || index !in 0 until size || size < 2) return null
    return if (next) (index + 1) % size else (index + size - 1) % size
}
