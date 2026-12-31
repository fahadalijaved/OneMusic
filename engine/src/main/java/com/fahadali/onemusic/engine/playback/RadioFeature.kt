package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator.asQueueEntry
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.youtube.LikeState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.match.youTubeSeedFor
import com.fahadali.onemusic.engine.youtube.model.LikeStatus

/** How many tracks a radio starts with; AutoPlay tops it up from there. */
const val INITIAL_RADIO_TRACKS = 24

/** How asking for a radio went. */
enum class RadioResult {
    /** The radio plays (or follows the song playing now). */
    STARTED,

    /** A song on the phone with no YouTube Music track that is it: nothing changed. */
    NO_MATCH,

    /** No network: nothing changed. */
    OFFLINE,

    /** The radio could not be had, or the queue was changed while it loaded: nothing changed. */
    FAILED,
}

/**
 * A radio started from a song ([SessionCommands.START_RADIO]): YouTube Music's own radio for it, loaded before the player is touched
 * so a failed request leaves the queue as it was. A song on the phone is first matched to its YouTube Music track; with no match there
 * is no radio ([RadioResult.NO_MATCH]).
 *
 * If the listener changed the queue (anything but AutoPlay's part) while the radio loaded, it gives up: the radio never replaces a queue
 * built meanwhile. Otherwise, when the seed is the song playing, the radio goes in after it and the old rest of the queue goes, so the
 * song plays on uninterrupted; any other seed plays at once, followed by the radio. The radio's tracks are AutoPlay tracks: as they
 * run low, AutoPlay ([AutoplayFeature]) adds more from the track playing, so the radio goes on.
 *
 * [clearContext]: the service forgets the bounded context (an album) the queue came from, so it does not top the old queue up again.
 */
class RadioFeature(
    private val radio: suspend (String) -> Result<List<Song>> = { OnlineMusic.radio(it) },
    private val seedFor: suspend (Song) -> Song? = { youTubeSeedFor(it) },
    private val likeOf: (String) -> LikeStatus? = { LikeState.overrides.value[it] },
    private val clearContext: () -> Unit = {},
) : ServiceFeature {

    private var host: ServiceHost? = null

    override fun onAttach(host: ServiceHost) {
        this.host = host
    }

    override fun onDetach() {
        host = null
    }

    /** Starts the radio of [seed]. Main thread (the player's). */
    suspend fun start(seed: Song): RadioResult {
        val host = host ?: return RadioResult.FAILED
        if (host.runtime.network.value == NetworkState.OFFLINE) return RadioResult.OFFLINE
        val before = manualQueue(host)
        // Whether the seed is the song playing now, and where: the radio then follows it, and only while it still plays.
        val playingAt = host.player.currentMediaItemIndex.takeIf { it >= 0 && host.player.currentMediaItem?.mediaId == seed.videoId }
        val online = seedFor(seed) ?: return if (seed.isOnline()) RadioResult.FAILED else RadioResult.NO_MATCH
        val station = seed.copy(
            radioName = seed.title,
            playbackSource = seed.title,
            playbackSourceType = PlaybackSourceType.SHARED_LINK,
            playbackSourceId = online.videoId,
            queueEntryId = null,
        )
        // The radio is asked for the YouTube Music track; its rows carry the station's name and source.
        val asked = station.copy(videoId = online.videoId, localUri = null, localPath = null)
        val related = loadAutoplayTracks(listOf(seed, online), asked, INITIAL_RADIO_TRACKS, radio, likeOf).getOrElse {
            TrackLog.w(TAG, "radio could not load: ${it.message}")
            return RadioResult.FAILED
        }
        if (related.isEmpty()) return RadioResult.FAILED
        val now = this.host ?: return RadioResult.FAILED
        if (manualQueue(now) != before) return RadioResult.FAILED
        // The seed was playing, and the player has moved on from it meanwhile (it ended): the queue the listener has now is left alone
        // rather than replaced.
        if (playingAt != null && now.player.currentMediaItemIndex != playingAt) return RadioResult.FAILED
        apply(now, station, related, followCurrent = playingAt != null)
        return RadioResult.STARTED
    }

    /**
     * [related] into the queue: after the song playing ([followCurrent]: the seed, or the same row swapped for its other version
     * meanwhile), else the station's seed plays at once followed by them.
     */
    private fun apply(host: ServiceHost, station: Song, related: List<Song>, followCurrent: Boolean) {
        val deck = host.player
        host.party.onLocalIntent()
        clearContext()
        val at = deck.currentMediaItemIndex
        val items = related.map { it.toMediaItem() }
        if (followCurrent && at >= 0) {
            // The seed plays on untouched (replacing it would start it again from the top). The radio first, then the old rest goes:
            // removing first would leave the seed last for a moment, and AutoPlay would answer that with this radio a second time.
            deck.addMediaItems(at + 1, items)
            val oldTail = at + 1 + items.size
            if (oldTail < deck.mediaItemCount) deck.removeMediaItems(oldTail, deck.mediaItemCount)
            return
        }
        val first = QueueShuffle.withQueueMetadata(station.asQueueEntry(QueueTier.CONTEXT).toMediaItem(), newCanonicalIndex = 0)
        QueueShuffle.setCanonicalContext(listOf(first))
        deck.setMediaItems(listOf(first) + items, 0, 0L)
        deck.prepare()
        deck.play()
    }

    /** The queue as the listener built it: everything but AutoPlay's tracks, by id. */
    private fun manualQueue(host: ServiceHost): List<String> {
        val deck = host.player
        return (0 until deck.mediaItemCount).map { deck.getMediaItemAt(it) }.filterNot { it.fromAutoplay }.map { it.mediaId }
    }

    private companion object {
        const val TAG = "OM/Radio"
    }
}
