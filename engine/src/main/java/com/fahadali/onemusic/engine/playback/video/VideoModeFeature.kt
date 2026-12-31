package com.fahadali.onemusic.engine.playback.video

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.mediaItemEntryIds
import com.fahadali.onemusic.engine.playback.mediaItemTiers
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.queueTier
import com.fahadali.onemusic.engine.playback.stream.asAudioVersionOf
import com.fahadali.onemusic.engine.playback.stream.asVideoVersionOf
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.MusicVideoType
import com.fahadali.onemusic.engine.youtube.model.SongVideoPair
import com.fahadali.onemusic.engine.youtube.model.VersionTimeMap
import com.fahadali.onemusic.engine.youtube.stream.InnerTubeXResolver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the Song / Video switch learns what a track is and what its other half is. */
interface Counterparts {
    /** What [videoId]'s `player` response said it is, once a stream of it was asked for. */
    fun typeOf(videoId: String): MusicVideoType?

    /** The switch's pair for [song] as YouTube Music's `next` states it (signed in), or null. */
    suspend fun pairOf(song: Song): SongVideoPair?

    /** The music video "Play songs instead of music videos" swapped [audioId] in for, if it did. */
    fun swappedFrom(audioId: String): Song?

    /** How a position in [fromId] maps into [toId], when YouTube Music paired the two. */
    fun timeMap(fromId: String, toId: String): VersionTimeMap?

    /** On the YouTube Music engine. */
    object Online : Counterparts {
        override fun typeOf(videoId: String): MusicVideoType? = InnerTubeXResolver.videoTypeOf(videoId)
        override suspend fun pairOf(song: Song): SongVideoPair? = OnlineMusic.songVideoPair(song)
        override fun swappedFrom(audioId: String): Song? = OnlineMusic.videoSwappedFor(audioId)
        override fun timeMap(fromId: String, toId: String): VersionTimeMap? = OnlineMusic.versionTimeMap(fromId, toId)
    }
}

/**
 * The Song / Video switch in the playback service: which tracks have a picture, which side each is on, and the player's part of it.
 *
 * **What has a picture.** A track is a video when its `player` response says so ([Counterparts.typeOf]: an official video, an upload)
 * or, before that is known, when the row says it is one. A song (a catalogue track) has one when YouTube Music pairs it with its
 * music video in `next` ([Counterparts.pairOf], the queue row's `counterpart`), or when it is standing in for a video it was swapped
 * in for. Either way the switch is offered ([VideoOffer.available]).
 *
 * **The sides.** [VideoChoice] says which side a track is on: the setting "Play songs instead of music videos" by default, the
 * switch for the track it was used on, for the rest of the session. On Video, a video plays with its picture: its row's address asks
 * for it ([PictureUris]) and the player merges the picture with the same audio ([VideoMediaSources]). A song on Video is first
 * swapped for its video, at the matching moment ([Counterparts.timeMap]); a video set to Song is swapped back for its song when it
 * has one, or keeps playing as audio alone.
 *
 * **When the picture loads.** Only while Now Playing gives the player a surface to show it on ([onSurface], [VideoGate]): closed,
 * in the background or locked, the video track is off and the music carries on from the same stream; back on screen, it is on
 * again. A row is only made to carry its picture once the picture has been found ([PictureFinder]), so a failed look-up never
 * stops the music; a picture that fails while playing ([onPlayerError]) gives way to the audio alone at the same moment. With Now
 * Playing open on a song's Song side the picture is looked up already ([prepare]), so that it is there sooner when Video is tapped.
 *
 * The offer says when a frame has been drawn where the picture goes now ([VideoOffer.drawn]); until then the screens show that it is
 * on its way.
 *
 * In a party there is no switch: a video is seldom as long as its song, and everyone hears the same one.
 *
 * Main thread, like the player.
 */
@OptIn(UnstableApi::class)
class VideoModeFeature(
    private val counterparts: Counterparts,
    private val pictures: PictureFinder,
    preferSongs: () -> Boolean,
    private val maxHeight: () -> Int,
    private val clock: () -> Long,
    private val publish: (VideoOffer) -> Unit,
    /** Whether the music sounds somewhere else (on a TV), where only the song goes. */
    private val elsewhere: () -> Boolean = { false },
    /** Where the picture is looked for (off the main thread). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ServiceFeature {

    private val choice = VideoChoice(preferSongs)
    private val gate = VideoGate()
    private var host: ServiceHost? = null
    private val jobs = mutableListOf<Job>()

    private class Track(val id: String, val song: Song)

    /** A track's other half, as found ([pairOf]); a null answer is kept too, so it is asked once. */
    private class Other(val song: Song?, val ownIsVideo: Boolean?)

    private var track: Track? = null
    private val others = HashMap<String, Other>()
    private val failed = HashSet<String>()
    private var failedNote: String? = null
    private var switching: Job? = null
    private var lookup: Job? = null
    private var recheck: Job? = null
    private var videoOn: Boolean? = null
    private var ahead: Job? = null

    /** A frame of the picture has been drawn since it was last asked for. */
    private var drawn = false

    /** The offer as last worked out (a screen that connects gets this at once). */
    var current: VideoOffer = VideoOffer.NONE
        private set

    override fun onAttach(host: ServiceHost) {
        this.host = host
        setVideoTrack(false)
        host.addDeckListener(listener)
        jobs += host.scope.launch {
            host.events.collect { event ->
                if (event is PlaybackEvent.TrackChanged || event == PlaybackEvent.QueueChanged) follow()
            }
        }
        follow()
    }

    override fun onDetach() {
        host?.removeDeckListener(listener)
        jobs.forEach { it.cancel() }
        jobs.clear()
        switching?.cancel()
        lookup?.cancel()
        recheck?.cancel()
        ahead?.cancel()
        host = null
    }

    /** Whether the switch set [videoId] to Video by hand (so "Play songs instead of music videos" leaves it a video). */
    fun keepsVideo(videoId: String): Boolean = choice.choseVideo(videoId)

    /** A screen gave the player a surface ([attached]; also another one in its place) or took it back. */
    fun onSurface(attached: Boolean) {
        gate.onSurface(attached, clock())
        // Another view, or none: empty until the player has drawn into it.
        drawn = false
        apply()
    }

    /** Now Playing is open on the current track's Song side: its picture is looked up now, so a tap on Video finds it known. */
    fun prepare() {
        val host = host ?: return
        val t = track ?: return
        val offer = current
        if (offer.mediaId != t.id || !offer.available || offer.mode == VideoMode.VIDEO || ahead?.isActive == true) return
        val pictureId = pictureOf(t) ?: return
        ahead = host.scope.launch { withContext(io) { pictures.find(pictureId, maxHeight()) } }
    }

    /** The switch, from Now Playing: [video] for Video, else Song, for the current track. */
    fun setMode(video: Boolean) {
        val host = host ?: return
        val t = track ?: return
        if (songsOnly(host)) return
        failedNote = null
        val other = others[t.id]?.song
        val mode = if (video) VideoMode.VIDEO else VideoMode.SONG
        choice.choose(mode, t.id, other?.videoId)
        if (!video) {
            switching?.cancel()
            // A video set to Song plays its song, as YouTube Music does, at the same moment of the music.
            if (isVideo(t) && other != null && !other.isVideo) {
                val position = host.player.currentPosition
                val song = other.asAudioVersionOf(t.song)
                others[song.videoId] = Other(t.song, ownIsVideo = false)
                replaceCurrent(t.id, song.toMediaItem(), mapped(t.id, song.videoId, position))
                return
            }
        }
        apply()
    }

    /**
     * The player stopped on an error. While the current row carries its picture, the picture is the likely cause: the row plays on
     * as audio alone from the same moment, and the track's switch goes back to Song. Returns whether it was handled here.
     */
    fun onPlayerError(error: PlaybackException): Boolean {
        val player = host?.player ?: return false
        val item = player.currentMediaItem ?: return false
        val address = item.localConfiguration?.uri?.toString()
        if (PictureUris.pictureHeightOf(address) == null) return false
        TrackLog.w(TAG, "picture failed (${error.errorCodeName}); playing ${item.mediaId} as audio", about = item.mediaId)
        fail(item.mediaId)
        val position = player.currentPosition
        replaceCurrent(item.mediaId, plain(item), position)
        player.prepare()
        return true
    }

    /** A party began or ended. */
    fun onParty() = apply()

    /** The music went to a TV, or came back. */
    fun onElsewhere() = apply()

    private fun songsOnly(host: ServiceHost) = host.party.inParty || elsewhere()

    // ---- Following the current track ----

    private fun follow() {
        val player = host?.player ?: return
        val item = player.currentMediaItem
        if (item == null) {
            track = null
            offer(VideoOffer.NONE)
            return
        }
        if (track?.id != item.mediaId) {
            val song = item.toSong()
            track = Track(item.mediaId, song)
            drawn = false
            ahead?.cancel()
            if (failedNote != item.mediaId) failedNote = null
            switching?.cancel()
            if (song.isOnline() && item.mediaId !in others) look(song)
        }
        plainOthers(player)
        apply()
    }

    private fun look(song: Song) {
        val host = host ?: return
        lookup?.cancel()
        lookup = host.scope.launch {
            val swapped = counterparts.swappedFrom(song.videoId)
            val pair = try {
                counterparts.pairOf(song)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                null
            }
            val other = pair?.other ?: swapped?.copy(isVideo = true, isVideoOrigin = true)
            others[song.videoId] = Other(other, pair?.ownIsVideo ?: if (swapped != null) false else null)
            if (track?.id == song.videoId) apply()
        }
    }

    private fun isVideo(t: Track): Boolean =
        counterparts.typeOf(t.id)?.hasPicture ?: others[t.id]?.ownIsVideo ?: t.song.isVideo

    /** The id whose picture Video shows for [t]: its own, or its video's; null when it has none. */
    private fun pictureOf(t: Track): String? = when {
        isVideo(t) -> t.id
        else -> others[t.id]?.song?.takeIf { it.isVideo }?.videoId
    }?.takeIf { it !in failed }

    private fun apply() {
        val host = host ?: return
        val t = track ?: return
        val player = host.player
        val available = !songsOnly(host) && t.song.isOnline() && pictureOf(t) != null
        val mode = if (available) choice.modeFor(t.id, isVideo(t)) else VideoMode.SONG
        val merged = isVideo(t) && PictureUris.pictureHeightOf(player.currentMediaItem?.localConfiguration?.uri?.toString()) != null
        val decision = gate.decide(mode, available, merged, clock())
        setVideoTrack(decision.videoOn)
        recheck?.cancel()
        decision.recheckInMs?.let { wait -> recheck = host.scope.launch { delay(wait); apply() } }
        val fetch = decision.needsPicture && switching?.isActive != true
        val size = player.videoSize
        offer(
            VideoOffer(
                mediaId = t.id,
                available = available,
                mode = mode,
                drawn = drawn && merged && mode == VideoMode.VIDEO,
                failed = failedNote == t.id,
                width = if (merged) size.width else 0,
                height = if (merged) size.height else 0,
            ),
        )
        // Last: finding the picture may come straight back (a remembered one) and work all this out again.
        if (fetch) bringPicture(t)
    }

    /** Finds [t]'s picture, then has the player play it: the same row with its picture, or the song's video in its place. */
    private fun bringPicture(t: Track) {
        val host = host ?: return
        val pictureId = pictureOf(t) ?: return
        val height = maxHeight()
        val job = host.scope.launch {
            val picture = withContext(io) { pictures.find(pictureId, height) }
            if (track?.id != t.id || songsOnly(host)) return@launch
            if (picture == null) {
                // Nobody answered, or not with a picture: the switch stays, and Video tapped again asks again.
                giveUp(pictureId, t.id)
                return@launch
            }
            val player = host.player
            if (pictureId == t.id) {
                val item = player.currentMediaItem ?: return@launch
                if (item.localConfiguration?.uri == null) {
                    fail(t.id)
                    return@launch
                }
                replaceCurrent(t.id, withPicture(item, height), player.currentPosition)
            } else {
                val video = others[t.id]?.song ?: return@launch
                others[video.videoId] = Other(t.song, ownIsVideo = true)
                choice.choose(VideoMode.VIDEO, video.videoId)
                val row = withPicture(video.asVideoVersionOf(t.song).toMediaItem(), height)
                replaceCurrent(t.id, row, mapped(t.id, video.videoId, player.currentPosition))
            }
        }
        switching = job
        job.invokeOnCompletion { if (host.scope.coroutineContext[Job]?.isActive != false) host.scope.launch { apply() } }
    }

    /** The picture of [ids] is no good: the track goes without it, and without its switch, from here on. */
    private fun fail(vararg ids: String) {
        failed += ids
        giveUp(*ids)
    }

    /** Back to Song for now, with a word that the video could not be played. */
    private fun giveUp(vararg ids: String) {
        choice.choose(VideoMode.SONG, *ids)
        failedNote = track?.id
        apply()
    }

    private fun mapped(fromId: String, toId: String, positionMs: Long): Long =
        counterparts.timeMap(fromId, toId)?.map(positionMs) ?: positionMs

    /** [row] in place of the current row, if that is still [expectedId], at [positionMs]. */
    private fun replaceCurrent(expectedId: String, row: MediaItem, positionMs: Long) {
        val player = host?.player ?: return
        val index = player.currentMediaItemIndex
        if (index < 0 || index >= player.mediaItemCount || player.getMediaItemAt(index).mediaId != expectedId) return
        drawn = false
        player.replaceMediaItem(index, row)
        player.seekTo(index, positionMs.coerceAtLeast(0))
    }

    /** Rows other than the current one go back to plain audio: a picture is only ever loaded for the track playing. */
    private fun plainOthers(player: Player) {
        val at = player.currentMediaItemIndex
        for (i in 0 until player.mediaItemCount) {
            if (i == at) continue
            val item = player.getMediaItemAt(i)
            if (PictureUris.pictureHeightOf(item.localConfiguration?.uri?.toString()) != null) player.replaceMediaItem(i, plain(item))
        }
    }

    private fun setVideoTrack(on: Boolean) {
        if (videoOn == on) return
        val player = host?.player ?: return
        videoOn = on
        drawn = false
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on)
            .build()
    }

    private fun offer(offer: VideoOffer) {
        if (offer == current) return
        current = offer
        publish(offer)
    }

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) = apply()

        override fun onRenderedFirstFrame() {
            drawn = true
            apply()
        }
    }

    companion object {
        private const val TAG = "OM/Video"

        /** [item] asking for its picture, at most [maxHeight] tall; its queue metadata goes with it. */
        fun withPicture(item: MediaItem, maxHeight: Int): MediaItem {
            val address = item.localConfiguration?.uri?.toString() ?: return item
            return item.buildUpon().setUri(PictureUris.withPicture(address, maxHeight)).build().keeping(item)
        }

        /** [item] as plain audio. */
        fun plain(item: MediaItem): MediaItem {
            val address = item.localConfiguration?.uri?.toString() ?: return item
            return item.buildUpon().setUri(PictureUris.without(address)).build().keeping(item)
        }

        private fun MediaItem.keeping(from: MediaItem): MediaItem = also {
            from.queueEntryId?.let { id -> mediaItemEntryIds[this] = id }
            mediaItemTiers[this] = from.queueTier
        }
    }
}
