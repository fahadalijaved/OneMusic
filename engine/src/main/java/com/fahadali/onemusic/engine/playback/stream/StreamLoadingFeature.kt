package com.fahadali.onemusic.engine.playback.stream

import androidx.media3.common.Player
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost

/**
 * Publishes [PlaybackRuntime.STREAM_LOADING]: whether the song playing is a YouTube Music song that is buffering (and not played from
 * its download). Downloads stand aside between their ranges while it is, so they never make the song stall.
 *
 * Unlike the stream status, this runs whether or not a screen listens: downloads run with the app in the background. One player
 * listener; no ticks.
 */
class StreamLoadingFeature(
    private val isDownloaded: (videoId: String) -> Boolean = { false },
) : ServiceFeature {

    private var host: ServiceHost? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
                publish(player)
            }
        }
    }

    override fun onAttach(host: ServiceHost) {
        this.host = host
        host.addDeckListener(listener)
        publish(host.player)
    }

    override fun onDetach() {
        host?.let {
            it.removeDeckListener(listener)
            it.runtime[PlaybackRuntime.STREAM_LOADING] = false
        }
        host = null
    }

    private fun publish(player: Player) {
        val host = host ?: return
        val videoId = YouTubeUris.videoIdOf(player.currentMediaItem?.localConfiguration?.uri)
        val loading = videoId != null && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING && !isDownloaded(videoId)
        if (host.runtime[PlaybackRuntime.STREAM_LOADING] != loading) host.runtime[PlaybackRuntime.STREAM_LOADING] = loading
    }
}
