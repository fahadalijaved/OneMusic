package com.fahadali.onemusic.engine.youtube

import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.account
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.settings.Keys
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What [YouTubeHistoryFeature] tells; [PlaybackTracker] in the app, a recorder in tests. */
interface PlayReporter {
    fun onPlaying(videoId: String)
    fun onProgress(videoId: String, positionSeconds: Long)
    fun onTrackChanged(positionSeconds: Long)
    fun onPlaybackFinished(positionSeconds: Long)
}

/** The account's own play reporting. */
object TrackerReporter : PlayReporter {
    override fun onPlaying(videoId: String) = PlaybackTracker.onPlaying(videoId)
    override fun onProgress(videoId: String, positionSeconds: Long) = PlaybackTracker.onProgress(videoId, positionSeconds)
    override fun onTrackChanged(positionSeconds: Long) = PlaybackTracker.onTrackChanged(positionSeconds)
    override fun onPlaybackFinished(positionSeconds: Long) = PlaybackTracker.onPlaybackFinished(positionSeconds)
}

/**
 * Plays of YouTube Music tracks go to the account's history, as they would from YouTube Music itself: only while signed in, with
 * [Keys.SEND_PLAYS_TO_ACCOUNT] on and listening history not paused ([Keys.HISTORY_PAUSED]). Follows the service's events and its
 * five-second tick; every report is fire-and-forget ([PlaybackTracker] runs its own requests), so nothing here can hold up or stop
 * playback. A file on the phone is never reported.
 */
class YouTubeHistoryFeature(private val reporter: PlayReporter = TrackerReporter) : ServiceFeature {

    private var job: Job? = null

    /** The track reported as playing, if any; its last known position closes it. */
    private var reporting: String? = null
    private var lastPositionSeconds = 0L

    override fun onAttach(host: ServiceHost) {
        job = host.scope.launch {
            host.events.collect { event ->
                runCatching { handle(host, event) }
            }
        }
    }

    private fun allowed(host: ServiceHost): Boolean =
        host.runtime.account.value is AccountState.SignedIn &&
            host.settings[Keys.SEND_PLAYS_TO_ACCOUNT] && !host.settings[Keys.HISTORY_PAUSED]

    private fun handle(host: ServiceHost, event: PlaybackEvent) {
        when (event) {
            is PlaybackEvent.TrackChanged -> {
                if (reporting != null) reporter.onTrackChanged(lastPositionSeconds)
                reporting = null
                lastPositionSeconds = 0L
                if (host.player.isPlaying) start(host)
            }
            is PlaybackEvent.PlayingChanged -> if (event.playing) start(host)
            PlaybackEvent.Tick -> {
                val id = reporting ?: return start(host)
                if (!allowed(host)) return
                val deck = host.player
                if (deck.currentMediaItem?.mediaId != id) return
                lastPositionSeconds = deck.currentPosition.coerceAtLeast(0L) / 1000
                reporter.onProgress(id, lastPositionSeconds)
            }
            PlaybackEvent.QueueEnded -> finish()
            PlaybackEvent.QueueChanged -> Unit
        }
    }

    private fun start(host: ServiceHost) {
        if (!allowed(host)) return
        val song = host.player.currentMediaItem?.toSong() ?: return
        if (!song.isOnline() || reporting == song.videoId) return
        reporting = song.videoId
        lastPositionSeconds = host.player.currentPosition.coerceAtLeast(0L) / 1000
        reporter.onPlaying(song.videoId)
    }

    private fun finish() {
        if (reporting != null) runCatching { reporter.onPlaybackFinished(lastPositionSeconds) }
        reporting = null
    }

    override fun onDetach() {
        job?.cancel()
        job = null
        finish()
    }
}
