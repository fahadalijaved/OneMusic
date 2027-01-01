package com.fahadali.onemusic.ui.player

import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import com.fahadali.onemusic.ui.spotify.ConnectPlayer

/** What the mini player shows, worked out from the playback snapshot ([from]). */
data class MiniPlayerState(
    /** Nothing in the queue: the idle line, the music glyph, only Play (when the open tab has songs). */
    val idle: Boolean = true,
    val title: String = "",
    val artist: String = "",
    /** The cover, or null for the music glyph. */
    val artUri: String? = null,
    /** The pause bars show (playback is meant to run), whether or not sound comes out yet. */
    val playing: Boolean = false,
    /** Waiting for audio while meant to play: a spinner in the play button's place. */
    val buffering: Boolean = false,
    /** The current song can't be played: the artist line says so. */
    val error: Boolean = false,
    /** Previous does something: there is a song (previous restarts it, or goes back). */
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    /** The track's length, 0 while unknown (the progress line stays empty). */
    val durationMs: Long = 0,
    val spotify: Boolean = false,
) {
    companion object {
        internal fun from(snapshot: PlayerSnapshot, track: ConnectPlayer?): MiniPlayerState {
            if (track == null) return from(snapshot)
            return MiniPlayerState(
                idle = false, spotify = true, playing = track.playing, buffering = track.buffering,
                artUri = track.cover, durationMs = track.position.durationMs,
                title = track.title, artist = track.artist, canNext = true, canPrevious = true,
            )
        }

        fun from(snapshot: PlayerSnapshot): MiniPlayerState {
            val song = snapshot.current ?: return MiniPlayerState()
            return MiniPlayerState(
                idle = false,
                title = song.title,
                artist = song.artist,
                artUri = song.thumbnailUrl,
                playing = snapshot.playWhenReady,
                buffering = snapshot.buffering,
                error = snapshot.errorCode != null,
                canPrevious = true,
                canNext = snapshot.hasNext,
                durationMs = snapshot.durationMs,
            )
        }
    }
}
