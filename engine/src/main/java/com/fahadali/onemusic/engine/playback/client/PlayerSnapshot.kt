package com.fahadali.onemusic.engine.playback.client

import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.queue.LastPlayed
import com.fahadali.onemusic.engine.playback.toSong

/**
 * Everything the screens show about playback except the moving position ([PositionReading]): one immutable value, always
 * published whole, so a screen never draws a title from one moment and a queue from another.
 */
data class PlayerSnapshot(
    /** A controller is connected to the playback service. Before that every other field is its default. */
    val connected: Boolean = false,
    val current: Song? = null,
    /** The current track's row in [queue]. */
    val currentIndex: Int = 0,
    /** The player's queue as rows (recent history, the current track, what comes next). */
    val queue: List<Song> = emptyList(),
    /** Grows by one every time [queue] is read again, so lists can tell a new queue from the same one. */
    val queueRevision: Long = 0,
    /** Playback is meant to run (the play / pause button shows pause), whether or not sound comes out yet. */
    val playWhenReady: Boolean = false,
    /** Sound is coming out. */
    val isPlaying: Boolean = false,
    /** A Media3 Player.STATE_* value. */
    val playbackState: Int = Player.STATE_IDLE,
    /** The app's shuffle (an edit to the queue), as the service reports it. */
    val shuffle: Boolean = false,
    /** A Media3 Player.REPEAT_MODE_* value. */
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val speed: Float = 1f,
    /**
     * The current track's length: the player's word once it has read the track, what the track's row said before that (a queue put
     * back after a restart is not read until it plays), 0 when neither knows.
     */
    val durationMs: Long = 0,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** Why playback stopped on the current track (a Media3 PlaybackException error code), or null. */
    val errorCode: Int? = null,
) {
    /** Waiting for audio while meant to play: the spinner in place of the play glyph. */
    val buffering: Boolean get() = playbackState == Player.STATE_BUFFERING && playWhenReady

    /** Nothing to play. */
    val idle: Boolean get() = current == null

    companion object {
        /** Reads [player] (on its thread) with [queue] as the rows, already read and refreshed by the caller. */
        fun read(player: Player, queue: List<Song>, queueRevision: Long): PlayerSnapshot {
            val duration = player.duration
            val current = player.currentMediaItem?.toSong()
            return PlayerSnapshot(
                connected = true,
                current = current,
                currentIndex = player.currentMediaItemIndex,
                queue = queue,
                queueRevision = queueRevision,
                playWhenReady = player.playWhenReady,
                isPlaying = player.isPlaying,
                playbackState = player.playbackState,
                shuffle = player.shuffleModeEnabled,
                repeatMode = player.repeatMode,
                speed = player.playbackParameters.speed,
                durationMs = if (duration > 0) duration else current?.let(::lengthOf) ?: 0,
                hasPrevious = player.hasPreviousMediaItem(),
                hasNext = player.hasNextMediaItem(),
                errorCode = player.playerError?.errorCode,
            )
        }

        /** What is known of [song]'s length before the player has read it: its row's word, or how long it ran when it last played. */
        private fun lengthOf(song: Song): Long = song.durationMillis().takeIf { it > 0 } ?: LastPlayed.lengthOf(song.videoId)
    }
}
