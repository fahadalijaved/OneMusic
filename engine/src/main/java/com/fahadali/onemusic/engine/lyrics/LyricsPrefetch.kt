package com.fahadali.onemusic.engine.lyrics

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Looks up the next song's lyrics while this one plays, so a skip lands on lyrics already in the cache.
 *
 * On each change of track it waits [IDLE_MS] (a run of skips asks for nothing), then asks [lyrics] for the song after the current one.
 * One lookup at a time: the next change of track cancels it. Never while offline (Offline mode, no network, a captive portal). The
 * lookup itself runs on the repository's IO threads; only the player is read here, on the main thread.
 */
class LyricsPrefetch(
    private val lyrics: LyricsRepository,
    private val trackOf: (MediaItem) -> LyricsTrack?,
) : ServiceFeature {

    private var events: Job? = null
    private var pending: Job? = null

    override fun onAttach(host: ServiceHost) {
        events = host.scope.launch {
            host.events.collect { event ->
                if (event is PlaybackEvent.TrackChanged) schedule(host)
            }
        }
    }

    override fun onDetach() {
        pending?.cancel()
        pending = null
        events?.cancel()
        events = null
    }

    private fun schedule(host: ServiceHost) {
        pending?.cancel()
        pending = host.scope.launch {
            delay(IDLE_MS)
            if (host.runtime[OFFLINE_REASON] != OfflineReason.NONE) return@launch
            val next = nextItem(host) ?: return@launch
            val track = trackOf(next) ?: return@launch
            lyrics.forTrack(track)
        }
    }

    private fun nextItem(host: ServiceHost): MediaItem? {
        val player = host.player
        val index = player.nextMediaItemIndex
        if (index == C.INDEX_UNSET || index !in 0 until player.mediaItemCount) return null
        return player.getMediaItemAt(index)
    }

    companion object {
        /** How long a track has to stay current before the next one's lyrics are looked up. */
        const val IDLE_MS = 2_000L
    }
}
