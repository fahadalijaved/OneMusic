package com.fahadali.onemusic.engine.playback

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.queue.QueueBuilder
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator.asQueueEntry
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.LikeState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.match.youTubeSeedFor
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Most AutoPlay tracks kept queued ahead of the current one at once. */
const val MAX_QUEUED_AUTOPLAY = 10

/**
 * Whether AutoPlay should forget its last seed and try the current track again: it is on, repeat-all is not, no load is under way,
 * and the current track has nothing after it. (A finished load leaves its seed behind so the several player callbacks of one queue
 * edit start one load; once an edit leaves the current track last, that seed would keep the queue empty for ever.)
 */
fun autoplayQueueNeedsRefresh(
    enabled: Boolean,
    repeatAll: Boolean,
    currentIndex: Int,
    itemCount: Int,
    loadInProgress: Boolean,
): Boolean = enabled && !repeatAll && !loadInProgress && currentIndex >= 0 && currentIndex == itemCount - 1

/** Whether disliking [targetVideoId] (it was [previousStatus]) should skip it: only when it is the current track and was not disliked. */
fun shouldSkipAfterDislike(previousStatus: LikeStatus, targetVideoId: String, currentVideoId: String?): Boolean =
    previousStatus != LikeStatus.DISLIKE && targetVideoId == currentVideoId

/** [songs] without the ones the listener disliked ([likeOf]: what the account or this session says of a track). */
fun withoutDisliked(songs: List<Song>, likeOf: (String) -> LikeStatus?): List<Song> =
    songs.filterNot { likeOf(it.videoId) == LikeStatus.DISLIKE }

/**
 * One AutoPlay batch after [seedSong]: YouTube Music's radio for it ([radio]), less the seed, what the listener disliked and anything
 * already in [existing] (the same recording under another id included, [QueueBuilder]), at most [limit] tracks, each an AutoPlay
 * entry carrying where the queue was played from. A file on the phone seeds the radio of its YouTube Music track ([seedFor]: the
 * track itself when it is one, a matched one for a file, null when nothing matches: then nothing comes).
 */
suspend fun loadAutoplayTracks(
    existing: List<Song>,
    seedSong: Song,
    limit: Int = MAX_QUEUED_AUTOPLAY,
    radio: suspend (String) -> Result<List<Song>> = { OnlineMusic.radio(it) },
    likeOf: (String) -> LikeStatus? = { LikeState.overrides.value[it] },
    seedFor: suspend (Song) -> Song? = { it.takeIf(Song::isOnline) },
): Result<List<Song>> {
    if (limit <= 0) return Result.success(emptyList())
    val online = seedFor(seedSong)?.takeIf { it.isOnline() } ?: return Result.success(emptyList())
    val related = radio(online.videoId).getOrElse { return Result.failure(it) }
    val candidates = withoutDisliked(
        related.filter { it.videoId != online.videoId && it.videoId != seedSong.videoId && it.isOnline() },
        likeOf,
    )
    val extra = QueueBuilder.extend(existing, candidates, limit)
    return Result.success(
        extra.map {
            it.copy(
                radioName = seedSong.radioName,
                playbackSource = seedSong.playbackSource,
                playbackSourceType = seedSong.playbackSourceType,
                playbackSourceId = seedSong.playbackSourceId,
                queueEntryId = null,
            ).asQueueEntry(QueueTier.AUTOPLAY)
        },
    )
}

/**
 * AutoPlay in the playback service ([Keys.AUTOPLAY]): when a YouTube Music track becomes current, the queue is topped up to
 * [MAX_QUEUED_AUTOPLAY] AutoPlay tracks after everything else, from that track's radio, so the music goes on when the queue ends.
 * A queue edit that leaves the current track last starts it again. In a bounded context it waits until the context's last track
 * ([ServiceHost.autoplayAllowed]); under repeat-all, in a party that is another phone's ([PartyGate.addsAutoplay]) or with the switch off it adds nothing, and
 * turning the switch off takes the AutoPlay tracks still to come out of the queue. While a sleep timer waits for the end of the queue
 * ([held]) nothing is added either.
 *
 * A file on the phone seeds the radio of the YouTube Music track that is it ([youTubeSeedFor]); with no match it seeds nothing.
 */
class AutoplayFeature(
    private val radio: suspend (String) -> Result<List<Song>> = { OnlineMusic.radio(it) },
    private val likeOf: (String) -> LikeStatus? = { LikeState.overrides.value[it] },
    private val retryDelayMs: Long = RETRY_DELAY_MS,
    private val seedFor: suspend (Song) -> Song? = { youTubeSeedFor(it) },
    private val held: StateFlow<Boolean> = MutableStateFlow(false),
) : ServiceFeature {

    private val jobs = mutableListOf<Job>()
    private var host: ServiceHost? = null
    private var load: Job? = null

    /** The track the last load was for: one load per track, however many callbacks one edit fires. */
    private var seed: String? = null

    /** AutoPlay tracks ahead of the current one at the last queue edit. */
    private var aheadSeen = 0

    override fun onAttach(host: ServiceHost) {
        this.host = host
        jobs += host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    is PlaybackEvent.TrackChanged -> topUp(host)
                    PlaybackEvent.QueueChanged -> refreshIfRunningOut(host)
                    else -> Unit
                }
            }
        }
        jobs += host.scope.launch {
            host.settings.flow(Keys.AUTOPLAY).drop(1).collect { on ->
                load?.cancel()
                load = null
                seed = null
                if (on) {
                    topUp(host)
                } else if (host.party.addsAutoplay) {
                    dropUpcoming(host.player)
                    host.party.onQueueChanged()
                }
            }
        }
        jobs += host.scope.launch {
            // Let go while the music plays on: the queue is topped up again. One that has just played through stays as it is.
            held.drop(1).collect { hold ->
                if (hold || host.player.playbackState == Player.STATE_ENDED) return@collect
                seed = null
                topUp(host)
            }
        }
    }

    override fun onDetach() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        load?.cancel()
        load = null
        host = null
    }

    private fun enabled(host: ServiceHost, deck: ExoPlayer): Boolean =
        host.settings[Keys.AUTOPLAY] && deck.repeatMode != Player.REPEAT_MODE_ALL && host.party.addsAutoplay && !held.value

    private fun aheadOf(deck: ExoPlayer): Int =
        (deck.currentMediaItemIndex + 1 until deck.mediaItemCount).count { deck.getMediaItemAt(it).fromAutoplay }

    /** An edit that emptied or shortened AutoPlay's part of the queue: it is filled again from the current track. */
    private fun refreshIfRunningOut(host: ServiceHost) {
        val deck = host.player
        val ahead = aheadOf(deck)
        val shrank = ahead < aheadSeen
        aheadSeen = ahead
        val running = load?.isActive == true
        val refresh = autoplayQueueNeedsRefresh(
            enabled = enabled(host, deck),
            repeatAll = deck.repeatMode == Player.REPEAT_MODE_ALL,
            currentIndex = deck.currentMediaItemIndex,
            itemCount = deck.mediaItemCount,
            loadInProgress = running,
        ) || (shrank && ahead < MAX_QUEUED_AUTOPLAY && enabled(host, deck) && !running)
        if (!refresh) return
        seed = null
        topUp(host)
    }

    /** Tops AutoPlay's part of the queue up from the current track's radio. */
    private fun topUp(host: ServiceHost) {
        val deck = host.player
        if (!enabled(host, deck) || !host.autoplayAllowed()) return
        val current = deck.currentMediaItem?.toSong() ?: return
        val needed = MAX_QUEUED_AUTOPLAY - aheadOf(deck)
        if (needed <= 0 || seed == current.videoId) return
        seed = current.videoId
        load?.cancel()
        load = host.scope.launch(TrackLog.about(current.videoId)) {
            var retries = MAX_EMPTY_REFRESHES
            while (isActive) {
                val before = this@AutoplayFeature.host?.player ?: return@launch
                val queued = (0 until before.mediaItemCount).map { before.getMediaItemAt(it).toSong() }
                val batch = loadAutoplayTracks(queued, current, needed, radio, likeOf, seedFor).getOrElse {
                    TrackLog.w(TAG, "AutoPlay could not load: ${it.message}")
                    emptyList()
                }
                // Songs coming in would take back the undo of a removal just made.
                host.runtime.flow(PlaybackRuntime.QUEUE_UNDO_NOTICE).first { it == null }
                val now = this@AutoplayFeature.host?.player ?: return@launch
                if (!enabled(host, now) || now.currentMediaItem?.mediaId != current.videoId) return@launch
                if (!host.autoplayAllowed()) {
                    // The undo brought the rest of the list back.
                    seed = null
                    return@launch
                }
                if (batch.isNotEmpty()) {
                    // The queue may have changed while the radio was asked for: checked against what is queued now.
                    val queuedNow = (0 until now.mediaItemCount).map { now.getMediaItemAt(it).toSong() }
                    val room = (MAX_QUEUED_AUTOPLAY - aheadOf(now)).coerceAtLeast(0)
                    val fresh = batch.filterNot { song -> queuedNow.any { QueueBuilder.isSameRecording(it, song) } }.take(room)
                    if (fresh.isNotEmpty()) {
                        now.addMediaItems(fresh.map { it.toMediaItem() })
                        host.party.onQueueChanged()
                    }
                    aheadSeen = aheadOf(now)
                    return@launch
                }
                // Nothing came: while this track is the end of the queue, ask again a little later, a bounded number of times.
                val at = now.currentMediaItemIndex
                if (at < 0 || at != now.mediaItemCount - 1 || retries-- <= 0) {
                    seed = null
                    return@launch
                }
                delay(retryDelayMs)
            }
        }
    }

    /** The AutoPlay tracks still to come leave the queue (the switch was turned off). */
    private fun dropUpcoming(deck: ExoPlayer) {
        for (index in deck.mediaItemCount - 1 downTo deck.currentMediaItemIndex + 1) {
            if (deck.getMediaItemAt(index).fromAutoplay) deck.removeMediaItem(index)
        }
        aheadSeen = 0
    }

    companion object {
        private const val TAG = "OM/Autoplay"

        /** How long AutoPlay waits before asking again when a radio gave nothing new. */
        const val RETRY_DELAY_MS = 30_000L

        /** How many times it asks again. */
        const val MAX_EMPTY_REFRESHES = 2
    }
}
