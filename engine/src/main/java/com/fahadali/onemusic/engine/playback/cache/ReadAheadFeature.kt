package com.fahadali.onemusic.engine.playback.cache

import androidx.media3.common.MediaItem
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.Keys
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Read-ahead's side in the playback service: when a track becomes current or the queue changes, the next track (if it is a YouTube
 * one) is put into the song cache ([AudioCache.prefetchNext]); another next track stops the read under way. Nothing is read ahead
 * while the phone is offline (Offline mode included), nor on mobile data when [Keys.PREFETCH_ON_MOBILE] is off; either one turning
 * true stops it at once. A downloaded next track is not read ahead: its file plays.
 *
 * The current track is noted with the cache too (what its entry says about it, and that it was played).
 */
class ReadAheadFeature(
    private val cache: AudioCache,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Whether a YouTube Music song is downloaded: its file plays, so nothing of it is read ahead. */
    private val downloaded: (videoId: String) -> Boolean = { false },
) : ServiceFeature {

    private val jobs = mutableListOf<Job>()
    private var allowed = true

    override fun onAttach(host: ServiceHost) {
        jobs += host.scope.launch {
            combine(host.runtime.flow(NETWORK_STATE), host.settings.flow(Keys.PREFETCH_ON_MOBILE)) { network, onMobile ->
                mayReadAhead(network, onMobile)
            }.distinctUntilChanged().collect { may ->
                allowed = may
                if (may) refresh(host) else cache.cancelPrefetch()
            }
        }
        jobs += host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    is PlaybackEvent.TrackChanged -> {
                        event.item?.let { noteCurrent(host, it) }
                        refresh(host)
                    }
                    PlaybackEvent.QueueChanged -> refresh(host)
                    PlaybackEvent.QueueEnded -> cache.cancelPrefetch()
                    else -> Unit
                }
            }
        }
    }

    override fun onDetach() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        cache.cancelPrefetch()
    }

    private fun noteCurrent(host: ServiceHost, item: MediaItem) {
        val song = item.toSong().takeIf { it.isOnline() } ?: return
        cache.note(song)
        host.scope.launch(io) { cache.markPlayed(song.videoId) }
    }

    /** The track after the current one, read ahead if it may be; else read-ahead stops. */
    private fun refresh(host: ServiceHost) {
        if (!allowed) {
            cache.cancelPrefetch()
            return
        }
        val deck = host.player
        val next = deck.nextMediaItemIndex.takeIf { it >= 0 && it < deck.mediaItemCount }?.let(deck::getMediaItemAt)
        if (next != null && next.toSong().takeIf { it.isOnline() }?.videoId?.let(downloaded) == true) {
            cache.cancelPrefetch()
            return
        }
        cache.prefetchNext(next)
    }

    companion object {
        /** Whether reading ahead may spend data on [network] ([onMobile]: the setting for metered connections). */
        fun mayReadAhead(network: NetworkState, onMobile: Boolean): Boolean = when (network) {
            NetworkState.OFFLINE -> false
            NetworkState.METERED -> onMobile
            NetworkState.UNMETERED -> true
        }
    }
}
