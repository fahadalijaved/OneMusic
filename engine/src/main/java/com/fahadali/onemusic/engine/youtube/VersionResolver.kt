package com.fahadali.onemusic.engine.youtube

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.DebugLog as Log
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter
import com.fahadali.onemusic.engine.youtube.model.SongVideoPair
import com.fahadali.onemusic.engine.youtube.model.VersionTimeMap
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import java.util.concurrent.ConcurrentHashMap

/**
 * A track's other version: the song a music video is of ([resolveAudio]), or the music video of a song ([resolveVideo]).
 *
 * YouTube Music's own pairing (the watch queue's Song / Video switch, [next] read by [InnertubeParser.parseVersionPair]) is asked
 * first, because it is an answer rather than a guess, and it says how the two line up in time ([timeMap], kept both ways round).
 * Only then a search ([search], judged by [TrackMatcher]), which may find nothing: nothing is a normal answer and the track stays as it
 * is. Signed out YouTube pairs nothing, and the switch is an account feature: every call returns its input untouched.
 *
 * Answers are kept for the process; a search that failed (rather than found nothing) is not kept, so a later play asks again.
 */
class VersionResolver(
    private val signedIn: () -> Boolean,
    private val next: suspend (String) -> JsonElement,
    private val search: suspend (String, OnlineSearchFilter) -> Result<List<Song>>,
) {
    private val audioVersions = ConcurrentHashMap<String, Song>()
    private val videoVersions = ConcurrentHashMap<String, Song>()
    private val noVideo = ConcurrentHashMap.newKeySet<String>()
    private val timeMaps = ConcurrentHashMap<Pair<String, String>, VersionTimeMap>()
    private val switchPairs = ConcurrentHashMap<String, PairAnswer>()
    private val swappedVideos = ConcurrentHashMap<String, Song>()

    /** A Song / Video switch answer, kept even when it is "none" (a [pair] of null). */
    private class PairAnswer(val pair: SongVideoPair?)

    fun cachedAudioVersion(videoId: String): Song? = audioVersions[videoId]

    fun cachedVideoVersion(videoId: String): Song? = videoVersions[videoId]

    /** Switching [audioId] back to video returns to [video], the row it was made from. */
    fun rememberVideoVersion(audioId: String, video: Song) {
        videoVersions[audioId] = video
        noVideo -= audioId
    }

    /** How a position in [fromId] maps into [toId], when YouTube paired the two itself; null for a pair found by search. */
    fun timeMap(fromId: String, toId: String): VersionTimeMap? = timeMaps[fromId to toId]

    /** The song [video] is of, or [video] itself (not a video, signed out, or nothing found). */
    suspend fun resolveAudio(video: Song): Song {
        if (!video.isVideo || !signedIn()) return video
        audioVersions[video.videoId]?.let { return it }
        officialVersion(video, wantAudio = true)?.let { audio ->
            audioVersions[video.videoId] = audio
            swappedVideos.putIfAbsent(audio.videoId, video)
            return audio
        }
        val target = TrackMatcher.targetOf(video)
        var failed = false
        for (query in TrackMatcher.queries(target)) {
            val rows = search(query, OnlineSearchFilter.SONGS).onFailure { failed = true }.getOrNull().orEmpty()
            TrackMatcher.best(rows, target)?.let { match ->
                audioVersions[video.videoId] = match
                if (match.videoId != video.videoId) swappedVideos.putIfAbsent(match.videoId, video)
                return match
            }
        }
        if (!failed) audioVersions[video.videoId] = video
        return video
    }

    /** The music video of [song], or null (already a video, signed out, or none found). */
    suspend fun resolveVideo(song: Song): Song? {
        if (song.isVideo || !signedIn()) return null
        videoVersions[song.videoId]?.let { return it }
        if (song.videoId in noVideo) return null
        officialVersion(song, wantAudio = false)?.let { video ->
            videoVersions[song.videoId] = video
            return video
        }
        val target = TrackMatcher.targetOf(song)
        var failed = false
        for (query in TrackMatcher.queries(target)) {
            val rows = search(query, OnlineSearchFilter.VIDEOS).onFailure { failed = true }.getOrNull().orEmpty()
            TrackMatcher.best(rows, target)?.let { match ->
                videoVersions[song.videoId] = match
                return match
            }
        }
        if (!failed) noVideo += song.videoId
        return null
    }

    /** The other half of [song]'s pair as YouTube Music states it (and its time map, kept), or null. Signed in only. */
    suspend fun officialVersion(song: Song, wantAudio: Boolean): Song? {
        if (!signedIn()) return null
        val pair = try {
            InnertubeParser.parseVersionPair(next(song.videoId), song.videoId, wantAudio)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "version pair lookup failed: ${e.message}")
            null
        } ?: return null
        pair.timeMap?.let { map ->
            timeMaps[song.videoId to pair.song.videoId] = map
            timeMaps[pair.song.videoId to song.videoId] = map.inverted()
        }
        return pair.song
    }

    /**
     * The Song / Video switch of [song] as YouTube Music pairs it ([InnertubeParser.parseSongVideoPair]): the other half whichever
     * kind it is, and the time map (kept, both ways round). Signed in only; one `next` per track, kept for the process. A lookup
     * that failed is not kept, so the next asks again.
     */
    suspend fun songVideoPair(song: Song): SongVideoPair? {
        if (!signedIn()) return null
        switchPairs[song.videoId]?.let { return it.pair }
        val pair = try {
            InnertubeParser.parseSongVideoPair(next(song.videoId), song.videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "song/video pair lookup failed: ${e.message}")
            return null
        }
        switchPairs[song.videoId] = PairAnswer(pair)
        if (pair != null) {
            switchPairs.putIfAbsent(pair.other.videoId, PairAnswer(pair.reversed(song)))
            pair.timeMap?.let { map ->
                timeMaps[song.videoId to pair.other.videoId] = map
                timeMaps[pair.other.videoId to song.videoId] = map.inverted()
            }
            if (pair.ownIsVideo) audioVersions.putIfAbsent(song.videoId, pair.other) else videoVersions.putIfAbsent(song.videoId, pair.other)
        }
        return pair
    }

    /** The music video [audioId] was swapped in for ([resolveAudio]), if one was: the way back to the picture. */
    fun videoSwappedFor(audioId: String): Song? = swappedVideos[audioId]

    private companion object {
        const val TAG = "OM/Versions"
    }
}
