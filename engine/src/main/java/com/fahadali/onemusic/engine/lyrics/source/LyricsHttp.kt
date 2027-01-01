package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.net.Http
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One place lyrics come from over the network (or, for the file's own lyrics, from the phone).
 *
 * [find] answers null when the source has no lyrics for [LyricsTrack] (a clean miss, which the repository may remember), and throws
 * an [IOException] when it could not be asked (no network, Offline mode, a server error), which is never remembered.
 */
interface LyricsSourceClient {
    val source: LyricsSource

    suspend fun find(track: LyricsTrack): List<LyricLine>?
}

/**
 * The lyrics sources' HTTP: requests through the app's shared client ([Http.client], so Offline mode stops them like every other request),
 * each naming OneMusic with [USER_AGENT] (LRCLIB asks clients to say who they are), with a deadline far shorter than a stream's: a
 * lyric that arrives after the second chorus is no use, and the other sources are the better answer.
 *
 * Calls are cancellable: a source that lost the race, or ran past its budget, has its request cancelled rather than left running.
 */
class LyricsHttp(private val client: OkHttpClient = shared) {

    /** A request that came back with a status other than success or 404. */
    class Failed(val code: Int) : IOException("HTTP $code")

    /**
     * The body of a GET to [url]; null when the server says there is no such thing (404). Throws [IOException] for anything else
     * that went wrong (the network, Offline mode, a 5xx).
     */
    suspend fun get(url: String, accept: String = "application/json"): String? {
        val request = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", accept)
            .build()
        return execute(request)
    }

    suspend fun post(url: String, form: FormBody, referer: String): String? = execute(
        Request.Builder().url(url).post(form)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .header("Referer", referer)
            .build(),
    )

    private suspend fun execute(request: Request): String? {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            when {
                                it.isSuccessful -> it.body.string()
                                it.code == 404 -> null
                                else -> throw Failed(it.code)
                            }
                        }
                    }
                    result.fold(continuation::resume, continuation::resumeWithException)
                }
            })
        }
    }

    companion object {
        /** OneMusic's agent, with where to find it: what every lyrics request is sent with. */
        val USER_AGENT: String get() = "${Http.userAgent} (+https://github.com/fahadalijaved/OneMusic)"

        /** Derived from the shared client, so its pool, DNS and Offline mode stay common; only the deadlines differ. */
        private val shared: OkHttpClient by lazy {
            Http.client.newBuilder()
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }

        private const val CALL_TIMEOUT_SECONDS = 10L
        private const val CONNECT_TIMEOUT_SECONDS = 5L
    }
}
