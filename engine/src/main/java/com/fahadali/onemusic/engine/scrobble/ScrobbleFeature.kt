package com.fahadali.onemusic.engine.scrobble

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.toSong
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * When a song counts as heard, by the rule the sites themselves give: longer than half a minute, and half of it or four minutes heard,
 * whichever comes first. Fed by the service's ticks while sound comes out, so a pause, a doze or seeking adds nothing.
 */
internal class ScrobbleRule {
    private var key: String? = null
    private var heardMs = 0L
    private var done = false

    /** Another [step] of [song] was heard ([lengthMs] 0: not known). True the one time it becomes a scrobble. */
    fun heard(song: String, step: Long, lengthMs: Long): Boolean {
        if (song != key) restart(song)
        heardMs += step
        if (done || lengthMs in 1 until SHORTEST_MS) return false
        val enough = if (lengthMs > 0) minOf(lengthMs / 2, ENOUGH_MS) else ENOUGH_MS
        if (heardMs < enough) return false
        done = true
        return true
    }

    /** The same song from the start again (repeat), or another. */
    fun restart(song: String? = null) {
        key = song
        heardMs = 0L
        done = false
    }

    private companion object {
        const val SHORTEST_MS = 30_000L
        const val ENOUGH_MS = 4 * 60_000L
    }
}

/** Tells the listening sites the listener is signed in to what plays, and what has been heard ([Scrobbler]). */
class ScrobbleFeature(private val scrobbler: Scrobbler, private val clock: () -> Long = System::currentTimeMillis) : ServiceFeature {

    private var job: Job? = null
    private val rule = ScrobbleRule()

    /** The song playing, when it began and whether its page says so yet. */
    private var current: String? = null
    private var startedAt = 0L

    override fun onAttach(host: ServiceHost) {
        job = host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    // Not when the row playing was only put in another form: the song's video, its audio again, an edited title.
                    is PlaybackEvent.TrackChanged -> if (event.previousEnded || event.item?.let(::listenOf) != current) {
                        current = null
                        rule.restart()
                    }
                    PlaybackEvent.Tick -> onTick(host)
                    else -> Unit
                }
            }
        }
        // What waited since the last time the app ran.
        host.scope.launch { scrobbler.sendWaiting() }
    }

    /** What stays the same through one listen: the queue row, or without one the song. */
    private fun listenOf(item: MediaItem): String = item.queueEntryId ?: item.mediaId

    private fun onTick(host: ServiceHost) {
        val deck = host.player
        val item = deck.currentMediaItem ?: return
        if (!deck.isPlaying) return
        val song = item.toSong()
        if (song.localUri == null && !song.isOnline()) return
        val length = deck.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: song.durationMillis()
        val listen = listenOf(item)
        if (current != listen) {
            current = listen
            startedAt = clock() / 1000 - PlaybackEvent.PROGRESS_TICK_MS / 1000
            host.scope.launch { scrobbler.playing(song, length) }
        }
        // Of the song, not of the clock: at double speed twice as much of it goes by.
        val heard = (PlaybackEvent.PROGRESS_TICK_MS * deck.playbackParameters.speed).toLong()
        if (rule.heard(listen, heard, length)) heard(host, song, length, startedAt)
    }

    private fun heard(host: ServiceHost, song: Song, length: Long, since: Long) {
        host.scope.launch { scrobbler.heard(song, length, since) }
    }

    override fun onDetach() {
        job?.cancel()
        job = null
    }
}
