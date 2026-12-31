package com.fahadali.onemusic.engine.playback.stream

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InterruptedIOException

/** A stream ready to fetch: its URL and the headers the request must carry to match whoever minted it. */
data class ResolvedStream(val url: String, val headers: Map<String, String>)

/**
 * YouTube's [StreamSource]: an `onemusic-src://watch?v=<id>` address becomes the googlevideo URL [StreamResolver] settles on, with
 * the headers of the client that minted it ([StreamResolver.mediaHeadersFor]).
 *
 * Runs on Media3's loader thread, which may block, so the resolve is waited for with `runBlocking`, capped at [timeoutMs]. The
 * resolver bounds its own walk (its InnerTubeX ask and its extraction fallback each have a budget, see
 * [StreamResolver.INNERTUBEX_BUDGET_MS]), and this cap sits just above the two together: a shorter one would give up on a walk that
 * was about to answer. It is the backstop, not the bound: a walk outliving it keeps running and the retry joins it.
 *
 * The loader interrupts its thread when a load is cancelled (a skip, a release); that arrives as an [InterruptedIOException], the
 * type Media3 reads as "cancelled" rather than as a failure.
 */
class YouTubeResolver(
    private val resolveUrl: suspend (String) -> String = StreamResolver::resolve,
    private val headersFor: (String) -> Map<String, String> = StreamResolver::mediaHeadersFor,
    private val timeoutMs: Long = RESOLVE_TIMEOUT_MS,
) : StreamSource {

    override fun handles(uri: Uri): Boolean = YouTubeUris.videoIdOf(uri) != null

    override fun resolve(spec: DataSpec): DataSpec {
        val videoId = YouTubeUris.videoIdOf(spec.uri) ?: throw IOException("not a YouTube track address")
        val stream = streamFor(videoId)
        return spec.buildUpon()
            .setUri(Uri.parse(stream.url))
            .setHttpRequestHeaders(stream.headers)
            .build()
    }

    /** The stream of [videoId], waited for on this thread. */
    fun streamFor(videoId: String): ResolvedStream {
        val url = try {
            runBlocking(TrackLog.about(videoId)) { withTimeout(timeoutMs) { resolveUrl(videoId) } }
        } catch (e: TimeoutCancellationException) {
            throw IOException("resolving $videoId took longer than ${timeoutMs / 1000}s", e)
        } catch (e: InterruptedException) {
            throw InterruptedIOException("resolving $videoId was interrupted").apply { initCause(e) }
        } catch (e: IOException) {
            throw e
        } catch (e: CancellationException) {
            throw InterruptedIOException("resolving $videoId was cancelled").apply { initCause(e) }
        } catch (e: RuntimeException) {
            // Anything else the resolver lets out is still a failed load, not a crash of the loader.
            throw IOException("resolving $videoId failed: ${e.message}", e)
        }
        return ResolvedStream(url, headersFor(url))
    }

    companion object {
        /** The longest a track's stream is waited for: the resolver's own budgets, plus room for its checks and set-up. */
        const val RESOLVE_TIMEOUT_MS =
            StreamResolver.INNERTUBEX_BUDGET_MS + StreamResolver.EXTRACTION_BUDGET_MS + 10_000L
    }
}
