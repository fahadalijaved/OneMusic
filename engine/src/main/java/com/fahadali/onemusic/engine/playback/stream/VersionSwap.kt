package com.fahadali.onemusic.engine.playback.stream

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.innertube.Innertube
import com.fahadali.onemusic.engine.youtube.model.VersionTimeMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Play songs instead of music videos" ([Keys.PREFER_AUDIO_VERSIONS]): a YouTube Music music video is heard as the song it is of.
 *
 * Only a YouTube Music track ([Song.isOnline]) that is a video is swapped, only signed in (YouTube pairs versions for an account), and
 * only to a version that is the recording ([resolveAudio]: YouTube's own pairing, else a careful search); with none the video plays as
 * it is. The song takes the video's place in the queue ([asAudioVersionOf]); a position in the video maps into the song through
 * YouTube's time map when it gave one ([positionIn]).
 */
class VersionSwap(
    private val enabled: () -> Boolean,
    private val signedIn: () -> Boolean,
    private val resolveAudio: suspend (Song) -> Song,
    private val timeMap: (String, String) -> VersionTimeMap?,
) {
    /** Whether [song] would be swapped now. */
    fun wants(song: Song): Boolean = song.isVideo && song.isOnline() && enabled() && signedIn()

    /** The song [video] is of, in the video's place; [video] itself when none is found within [timeoutMs] or none is wanted. */
    suspend fun audioFor(video: Song, timeoutMs: Long = ANSWER_TIMEOUT_MS): Song {
        if (!wants(video)) return video
        val audio = withTimeoutOrNull(timeoutMs) { resolveAudio(video) } ?: return video
        if (audio.videoId == video.videoId || audio.isVideo) return video
        return audio.asAudioVersionOf(video)
    }

    /** Where [positionMs] in [from] falls in [to]: through YouTube's time map, else the same moment. */
    fun positionIn(from: String, to: String, positionMs: Long): Long = timeMap(from, to)?.map(positionMs) ?: positionMs

    companion object {
        /** How long a play waits for the song before playing the video as it is. */
        const val ANSWER_TIMEOUT_MS = 4_000L

        /** On the YouTube Music engine (signed in when it holds a session). */
        fun online(enabled: () -> Boolean): VersionSwap = VersionSwap(
            enabled = enabled,
            signedIn = { Innertube.cookie != null },
            resolveAudio = { OnlineMusic.resolveAudio(it) },
            timeMap = { from, to -> OnlineMusic.versionTimeMap(from, to) },
        )
    }
}

/**
 * This song standing in [video]'s place in the queue: the video's tier, entry id, radio and source. An ordinary audio row (not
 * video-origin), so crossfades and the rest treat it as any song.
 */
fun Song.asAudioVersionOf(video: Song): Song = copy(
    isVideo = false,
    isVideoOrigin = false,
    queueTier = video.queueTier,
    queueEntryId = video.queueEntryId,
    radioName = video.radioName,
    playbackSource = video.playbackSource,
    playbackSourceType = video.playbackSourceType,
    playbackSourceId = video.playbackSourceId,
)

/** This music video standing in [song]'s place in the queue, as [asAudioVersionOf] the other way round. */
fun Song.asVideoVersionOf(song: Song): Song = copy(
    isVideo = true,
    isVideoOrigin = true,
    queueTier = song.queueTier,
    queueEntryId = song.queueEntryId,
    radioName = song.radioName,
    playbackSource = song.playbackSource,
    playbackSourceType = song.playbackSourceType,
    playbackSourceId = song.playbackSourceId,
)

/**
 * The swap in the service, for queues the app did not build song by song (a radio, AutoPlay, a playlist): when a track becomes
 * current, it and the one after it are swapped if they are music videos ([VersionSwap.wants]). The next one is swapped ahead, so it
 * starts as the song; the current one is swapped in place at the matching moment ([VersionSwap.positionIn]). A row the queue moved or
 * replaced meanwhile is left alone, and so is everything in a party, where all phones play the very same rows.
 */
class VersionSwapFeature(
    private val swap: VersionSwap,
    /** A video the Song / Video switch set to Video by hand: left as it is ([com.fahadali.onemusic.engine.playback.video.VideoChoice]). */
    private val keepVideo: (String) -> Boolean = { false },
) : ServiceFeature {

    /** The event collector. */
    private val jobs = mutableListOf<Job>()

    /** The look-ups running now; each leaves the set as it ends, so a long session keeps none of the finished ones. */
    private val swaps = HashSet<Job>()
    private val running = HashSet<String>()

    override fun onAttach(host: ServiceHost) {
        jobs += host.scope.launch {
            host.events.collect { event ->
                if (event is PlaybackEvent.TrackChanged || event == PlaybackEvent.QueueChanged) check(host)
            }
        }
    }

    override fun onDetach() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        swaps.toList().forEach { it.cancel() }
        swaps.clear()
        running.clear()
    }

    private fun check(host: ServiceHost) {
        if (!host.settings[Keys.PREFER_AUDIO_VERSIONS] || host.party.inParty) return
        val deck = host.player
        val at = deck.currentMediaItemIndex
        if (at < 0) return
        for (index in at..minOf(at + 1, deck.mediaItemCount - 1)) {
            val song = deck.getMediaItemAt(index).toSong()
            if (!swap.wants(song) || keepVideo(song.videoId)) continue
            val key = song.queueEntryId ?: song.videoId
            if (!running.add(key)) continue
            // Started once it is in the set, so it is always there to be taken out when it ends (on the player's thread).
            val job = host.scope.launch(TrackLog.about(song.videoId), start = CoroutineStart.LAZY) {
                try {
                    val audio = swap.audioFor(song)
                    if (audio.videoId != song.videoId) replace(host, song, audio)
                } finally {
                    running -= key
                    swaps -= coroutineContext[Job]!!
                }
            }
            swaps += job
            job.start()
        }
    }

    /** [audio] in [video]'s row, if the row is still where it was looked for. */
    private fun replace(host: ServiceHost, video: Song, audio: Song) {
        if (host.party.inParty) return
        val deck = host.player
        val index = (0 until deck.mediaItemCount).firstOrNull { i ->
            val item = deck.getMediaItemAt(i).toSong()
            item.videoId == video.videoId && item.queueEntryId == video.queueEntryId
        } ?: return
        if (index == deck.currentMediaItemIndex) {
            val position = swap.positionIn(video.videoId, audio.videoId, deck.currentPosition)
            deck.replaceMediaItem(index, audio.toMediaItem())
            deck.seekTo(index, position)
        } else {
            deck.replaceMediaItem(index, audio.toMediaItem())
        }
    }
}
