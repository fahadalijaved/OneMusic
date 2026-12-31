package com.fahadali.onemusic.engine.playback.video

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.fahadali.onemusic.engine.net.MonotonicClock
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.stream.StreamSource
import com.fahadali.onemusic.engine.youtube.stream.InnerTubeXResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap

/** A music video's picture, ready to fetch: a video-only stream and the identity its fetch has to wear. */
data class Picture(
    val videoId: String,
    val url: String,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val headers: Map<String, String>,
    /** Every height the video is offered at, largest first. */
    val heights: List<Int>,
)

/** Finds a track's picture ahead of playing it ([VideoModeFeature] asks before it swaps the picture in). */
fun interface PictureFinder {
    /** The picture of [videoId], at most [maxHeight] tall where the video allows; null when it has none. */
    suspend fun find(videoId: String, maxHeight: Int): Picture?
}

/** A way to ask for a picture; [VideoStreams] goes through them in this order. */
enum class PictureRoute {
    /** The one client that has just handed over a song's sound. */
    SOUNDS_CLIENT,

    /** InnerTubeX's own order for video. */
    ANY,

    /**
     * As an age-restricted video. Asked for video, InnerTubeX tries the TV and VR clients first, which cannot serve one of those; asked
     * for it as one, it goes to the signed-in clients.
     */
    AS_RESTRICTED,
}

/**
 * Music videos' pictures: found through InnerTubeX ([InnerTubeXResolver.extractVideo], the same client catalogue and ciphers the
 * audio uses) and remembered for [ttlMs], so the look-up made before Video is switched on ([find]) is the one the player's load then
 * uses ([resolve], a [StreamSource] for picture addresses, [PictureUris]).
 *
 * A look-up goes on by itself, whoever asked for it: who asks again meanwhile (Song and Video tapped in turn) waits for the same one.
 * Clients that do not answer take eight seconds each, so a route that has said nothing for [besideMs] gets the next one beside it, and
 * the first picture found is taken.
 *
 * A remembered picture is reused for a lower ceiling only when it is what that ceiling would pick anyway ([VideoQuality.pick]); a
 * refused fetch ([onRefused]) forgets it, so the next load finds a fresh one.
 */
class VideoStreams(
    private val extract: suspend (videoId: String, maxHeight: Int, route: PictureRoute) -> InnerTubeXResolver.VideoStream? = ::ask,
    private val clock: () -> Long = { MonotonicClock.nowMs() },
    private val ttlMs: Long = TTL_MS,
    private val timeoutMs: Long = RESOLVE_TIMEOUT_MS,
    private val besideMs: Long = BESIDE_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : PictureFinder, StreamSource {

    private class Found(val picture: Picture, val maxHeight: Int, val at: Long)

    private val found = ConcurrentHashMap<String, Found>()
    private val running = ConcurrentHashMap<String, Deferred<Picture?>>()

    override suspend fun find(videoId: String, maxHeight: Int): Picture? {
        remembered(videoId, maxHeight)?.let { return it }
        val key = "$videoId@$maxHeight"
        val look = running.computeIfAbsent(key) { scope.async(TrackLog.about(videoId), CoroutineStart.LAZY) { look(videoId, maxHeight) } }
        look.invokeOnCompletion { running.remove(key, look) }
        return look.await()
    }

    private suspend fun look(videoId: String, maxHeight: Int): Picture? {
        val from = clock()
        val stream = withTimeoutOrNull(timeoutMs) { race(videoId, maxHeight) }
        TrackLog.w(TAG, "picture of $videoId: ${stream?.let { "${it.width}x${it.height} from ${it.profileId}" } ?: "none"} in ${clock() - from}ms", about = videoId)
        if (stream == null) return null
        val picture = Picture(
            videoId = videoId,
            url = stream.url,
            width = stream.width,
            height = stream.height,
            mimeType = stream.mimeType,
            headers = stream.headers,
            heights = stream.heights,
        )
        if (found.size >= MAX_REMEMBERED) found.clear()
        found[videoId] = Found(picture, maxHeight, clock())
        return picture
    }

    /** The first picture a route finds; null when none does. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun race(videoId: String, maxHeight: Int): InnerTubeXResolver.VideoStream? {
        val answers = Channel<InnerTubeXResolver.VideoStream?>(Channel.UNLIMITED)
        val left = ArrayDeque(PictureRoute.entries)
        // Not this look-up's children: it does not wait for the ones that lost.
        val jobs = mutableListOf<Job>()
        var open = 0
        fun next() {
            val route = left.removeFirst()
            open++
            jobs += scope.launch(TrackLog.about(videoId)) { answers.send(attempt(videoId, maxHeight, route)) }
        }
        try {
            next()
            while (open > 0) {
                val answered = select {
                    answers.onReceive { stream ->
                        open--
                        if (stream != null) return@onReceive stream
                        if (left.isNotEmpty()) next()
                        null
                    }
                    if (left.isNotEmpty()) onTimeout(besideMs) { next(); null }
                }
                if (answered != null) return answered
            }
            return null
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    private suspend fun attempt(videoId: String, maxHeight: Int, route: PictureRoute): InnerTubeXResolver.VideoStream? = try {
        extract(videoId, maxHeight, route)
    } catch (e: Exception) {
        // A time limit inside the look-up looks like being cancelled; only the race's own end is.
        currentCoroutineContext().ensureActive()
        TrackLog.w(TAG, "picture of $videoId, $route: ${e.javaClass.simpleName}: ${e.message}", about = videoId)
        null
    }

    /** A remembered picture of [videoId] still fresh and right for [maxHeight], or null. */
    fun remembered(videoId: String, maxHeight: Int): Picture? {
        val entry = found[videoId] ?: return null
        if (clock() - entry.at >= ttlMs) {
            found.remove(videoId, entry)
            return null
        }
        val p = entry.picture
        val fits = entry.maxHeight == maxHeight || p.height == VideoQuality.pick(p.heights, maxHeight)
        return p.takeIf { fits }
    }

    override fun handles(uri: Uri): Boolean = PictureUris.pictureOf(uri) != null

    /** The picture address in [spec] pointed at its stream; waits on the loader thread for a look-up when none is remembered. */
    override fun resolve(spec: DataSpec): DataSpec {
        val (videoId, maxHeight) = PictureUris.pictureOf(spec.uri) ?: throw IOException("not a picture address")
        val picture = remembered(videoId, maxHeight) ?: try {
            runBlocking(TrackLog.about(videoId)) { find(videoId, maxHeight) }
        } catch (e: InterruptedException) {
            throw InterruptedIOException("finding the picture of $videoId was interrupted").apply { initCause(e) }
        } catch (e: CancellationException) {
            throw InterruptedIOException("finding the picture of $videoId was cancelled").apply { initCause(e) }
        } ?: throw IOException("$videoId has no picture")
        return spec.buildUpon().setUri(Uri.parse(picture.url)).setHttpRequestHeaders(picture.headers).build()
    }

    /** googlevideo refused a picture's [url] mid-playback: it is forgotten, and InnerTubeX hears of it as for audio. */
    fun onRefused(url: String, responseCode: Int) {
        if (responseCode !in REFUSALS) return
        val entry = found.entries.firstOrNull { it.value.picture.url == url } ?: return
        found.remove(entry.key)
        InnerTubeXResolver.onVideoRefused()
    }

    /** Forgets every picture (a sign-in or sign-out: they were minted for the old session). */
    fun clear() = found.clear()

    companion object {
        private const val TAG = "OM/Video"

        /** googlevideo URLs live for hours; this only saves a second look-up while a track plays. */
        const val TTL_MS = 30 * 60 * 1000L

        const val RESOLVE_TIMEOUT_MS = 45_000L

        /** How long a route may say nothing before the next one is asked beside it. */
        const val BESIDE_MS = 2_500L

        private suspend fun ask(videoId: String, maxHeight: Int, route: PictureRoute): InnerTubeXResolver.VideoStream? = when (route) {
            PictureRoute.SOUNDS_CLIENT -> InnerTubeXResolver.soundsClient?.let { InnerTubeXResolver.extractVideo(videoId, maxHeight, client = it) }
            PictureRoute.ANY -> InnerTubeXResolver.extractVideo(videoId, maxHeight)
            PictureRoute.AS_RESTRICTED -> InnerTubeXResolver.extractVideo(videoId, maxHeight, ageRestricted = true)
        }

        private const val MAX_REMEMBERED = 16
        private val REFUSALS = setOf(403, 404, 410)
    }
}
