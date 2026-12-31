package com.fahadali.onemusic.engine.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.runtime.network
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A run of queue songs passed over offline because they are not on the phone, for the app to say so once ("Skipped 3 songs that
 * aren't on this phone"). [nothingReady]: nothing left in the queue plays offline, so playback paused instead. [serial] tells two
 * notices with the same words apart.
 */
data class OfflineSkipNotice(val skipped: Int, val firstTitle: String?, val nothingReady: Boolean, val serial: Long)

/**
 * Which queue song plays next while the phone is offline: the pure part of [OfflineSkipFeature]. Songs are never taken out of the
 * queue; the ones that need the network are stepped over, in the order the queue plays (shuffle included), round to the start when
 * repeat is on.
 */
object OfflineSkip {

    /** What made the feature look at the current song. */
    enum class Trigger {
        /** Another song became the current one. */
        TRANSITION,

        /** Play was pressed with the current song as it is. */
        PLAY,

        /** The phone went offline (or Offline mode was turned on). */
        WENT_OFFLINE,
    }

    /**
     * The first index after [current] in [order] (the timeline's play order) that [ready] says plays offline; with [wrap] (repeat on)
     * the search goes on from the start of [order] up to [current]. Null when none does, or [current] is not in [order].
     */
    fun nextReady(order: List<Int>, current: Int, ready: (Int) -> Boolean, wrap: Boolean = false): Int? {
        val at = order.indexOf(current)
        if (at < 0) return null
        for (i in at + 1 until order.size) if (ready(order[i])) return order[i]
        if (!wrap) return null
        for (i in 0 until at) if (ready(order[i])) return order[i]
        return null
    }

    /** [nextReady] with the ready indices as a set. */
    fun nextReady(order: List<Int>, current: Int, ready: Set<Int>, wrap: Boolean = false): Int? =
        nextReady(order, current, ready::contains, wrap)

    /** How many songs a jump from [current] to [target] steps over in [order], [current] included (it is not played either). */
    fun passed(order: List<Int>, current: Int, target: Int): Int {
        val from = order.indexOf(current)
        val to = order.indexOf(target)
        if (from < 0 || to < 0) return 0
        return if (to > from) to - from else order.size - from + to
    }

    /**
     * Whether the current song, which does not play offline, is stepped over now. Online nothing is. In Offline mode it always is:
     * no connection is coming. When the phone dropped offline by itself, a song that has already made sound waits for the
     * connection instead (C1's wait: a tunnel mid-song), and so does one that was playing as the phone went offline.
     */
    fun shouldSkip(offline: Boolean, manual: Boolean, ready: Boolean, audible: Boolean, trigger: Trigger): Boolean = when {
        !offline || ready -> false
        trigger == Trigger.WENT_OFFLINE -> !audible
        manual -> true
        trigger == Trigger.TRANSITION -> true
        else -> !audible
    }

    /** The order [timeline] plays its windows in, from its first ([shuffle]: the shuffled order). */
    fun playOrder(timeline: Timeline, shuffle: Boolean): List<Int> {
        if (timeline.isEmpty) return emptyList()
        val out = ArrayList<Int>(timeline.windowCount)
        var index = timeline.getFirstWindowIndex(shuffle)
        while (index != C.INDEX_UNSET && out.size < timeline.windowCount) {
            out += index
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffle)
        }
        return out
    }
}

/**
 * Offline, the queue plays what is on the phone: at a song change, or when Play is pressed on a song that needs the network, the
 * player moves on to the next song that plays offline ([isReady]: a file on the phone, a download, or a song whole in the song cache),
 * in the queue's own order, shuffle and repeat included. Nothing is removed from the queue; once back online every song plays again.
 * When nothing in the queue plays offline, playback pauses. Each run of skips is told once through [PlaybackRuntime.OFFLINE_SKIPS].
 *
 * A song that stalls mid-way because the connection dropped by itself is left to [PlaybackRecovery], which waits for the network; in
 * Offline mode, which no connection ends, a song that needs the network is stepped over at once.
 */
class OfflineSkipFeature(
    /** Whether the YouTube Music song [videoId] plays offline (downloaded, or whole in the song cache). */
    private val isReady: (videoId: String) -> Boolean,
) : ServiceFeature {

    private var host: ServiceHost? = null
    private var job: Job? = null
    private var serial = 0L

    /** The current song made sound since it became current: a stall now is mid-song. */
    private var audible: String? = null

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            audible = null
            look(OfflineSkip.Trigger.TRANSITION)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) look(OfflineSkip.Trigger.PLAY)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) audible = host?.player?.currentMediaItem?.mediaId
        }
    }

    override fun onAttach(host: ServiceHost) {
        this.host = host
        host.addDeckListener(listener)
        job = host.scope.launch {
            host.runtime.network.map { it == NetworkState.OFFLINE }.distinctUntilChanged().drop(1).collect { offline ->
                if (offline) look(OfflineSkip.Trigger.WENT_OFFLINE)
            }
        }
    }

    override fun onDetach() {
        host?.removeDeckListener(listener)
        job?.cancel()
        job = null
        host = null
    }

    /** Whether [item] plays offline: anything that is not a YouTube Music address does (a file on the phone). */
    private fun ready(item: MediaItem): Boolean {
        val videoId = YouTubeUris.videoIdOf(item.localConfiguration?.uri) ?: return true
        return isReady(videoId)
    }

    private fun look(trigger: OfflineSkip.Trigger) {
        val host = host ?: return
        val player = host.player
        val item = player.currentMediaItem ?: return
        val offline = host.runtime.network.value == NetworkState.OFFLINE
        if (!offline) return
        // The song that sounded as the phone went offline plays on from what is buffered; only a song not yet started moves on.
        if (trigger == OfflineSkip.Trigger.WENT_OFFLINE && !player.playWhenReady) return
        val manual = host.runtime[OFFLINE_REASON] == OfflineReason.OFFLINE_MODE
        val isReady = ready(item)
        // A song that came without a gap never said that it began to play.
        val sounding = audible == item.mediaId || trigger == OfflineSkip.Trigger.WENT_OFFLINE && player.isPlaying
        if (!OfflineSkip.shouldSkip(offline, manual, isReady, sounding, trigger)) return
        skip(host, player, item)
    }

    private fun skip(host: ServiceHost, player: Player, item: MediaItem) {
        val order = OfflineSkip.playOrder(player.currentTimeline, player.shuffleModeEnabled)
        val current = player.currentMediaItemIndex
        val target = OfflineSkip.nextReady(order, current, { i -> ready(player.getMediaItemAt(i)) }, wrap = player.repeatMode != Player.REPEAT_MODE_OFF)
        val title = item.mediaMetadata.title?.toString()
        if (target == null || target == current) {
            if (player.playWhenReady) player.pause()
            host.runtime[PlaybackRuntime.OFFLINE_SKIPS] = OfflineSkipNotice(0, title, nothingReady = true, serial = ++serial)
            return
        }
        val skipped = OfflineSkip.passed(order, current, target)
        player.seekTo(target, 0L)
        player.startAgainIfFailed()
        host.runtime[PlaybackRuntime.OFFLINE_SKIPS] = OfflineSkipNotice(skipped, title, nothingReady = false, serial = ++serial)
    }
}
