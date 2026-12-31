package com.fahadali.onemusic.engine.youtube.potoken

import android.util.Log
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.fahadali.onemusic.engine.net.TrackLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * One loaded BotGuard: a browser page that has run the challenge, holds an
 * integrity token, and mints PoTokens from it until it expires or dies. The
 * app hosts it in a hidden Android WebView loading [PO_TOKEN_HTML].
 */
interface PoTokenMinter {
    /** Past the integrity token's lifetime, less a margin. */
    val isExpired: Boolean

    /** The page crashed, threw after start-up, or a mint timed out. */
    val isDead: Boolean

    /** A PoToken bound to [identifier] — a visitor data or a video id. */
    suspend fun generatePoToken(identifier: String): String

    /** Tears the page down, on whatever thread the browser needs. */
    fun close()
}

/**
 * BotGuard PoTokens for YouTube's web clients, minted in a browser page.
 *
 * Keeps one loaded page per session (visitor data): the session's streaming
 * token is minted once when the page is made, and each track's player token is
 * minted from the same page. A page that has expired, died or belongs to
 * another session is replaced; a mint that fails on an old page gets one retry
 * on a fresh one.
 *
 * A page is loaded apart from the ask that wanted it. One ask waits [POTOKEN_TIMEOUT_MS] at most, but a cold page (a first
 * browser start, BotGuard's own round trips) can take far longer to be ready. If the wait were the page's life, every ask would
 * throw its half-made page away and the next would start again from nothing, so no ask would ever have a token. The page goes on
 * loading after the ask gives up, and the next ask in the same session picks it up.
 *
 * @param createMinter loads a new BotGuard page; the platform's browser.
 * @param available whether this platform can host a page at all.
 * @param warmScope where pages load, outliving the ask that started them.
 */
class PoTokenGenerator(
    private val createMinter: suspend () -> PoTokenMinter,
    private val available: () -> Boolean = { true },
    private val warmScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val TAG = "OM/PoToken"

    private var webViewBadImpl = false // whether the platform's browser turned out to be unusable

    private val webPoTokenGenLock = Mutex()
    private var webPoTokenSessionId: String? = null
    private var webPoTokenStreamingPot: String? = null
    private var webPoTokenGenerator: PoTokenMinter? = null

    /** A page loading for [warmingSessionId], with its streaming token: started by an ask, kept past that ask's wait. */
    private var warming: Deferred<Pair<PoTokenMinter, String>>? = null
    private var warmingSessionId: String? = null

    suspend fun getWebClientPoToken(videoId: String, sessionId: String): PoTokenResult? {
        val supported = available()
        TrackLog.d(TAG, "WebView state: supported=$supported, badImpl=$webViewBadImpl")
        if (!supported || webViewBadImpl) {
            TrackLog.d(TAG, "WebView not available: supported=$supported, badImpl=$webViewBadImpl")
            return null
        }
        return try {
            withTimeout(POTOKEN_TIMEOUT_MS) {
                getWebClientPoToken(videoId, sessionId, forceRecreate = false)
            }
        } catch (e: TimeoutCancellationException) {
            TrackLog.w(TAG, "poToken generation timed out after ${POTOKEN_TIMEOUT_MS}ms; proceeding without PoToken")
            // Also to logcat in every build, beside the resolver's outcome lines: a client that needs a PoToken is asked without one.
            runCatching { Log.w("OneMusicPlayback", "poToken generation timed out after ${POTOKEN_TIMEOUT_MS}ms; asking without one") }
            clearGenerator()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: BadWebViewException) {
            TrackLog.e(TAG, "Could not obtain PO token because WebView is unavailable")
            webViewBadImpl = true
            null
        } catch (e: Exception) {
            TrackLog.e(TAG, "PO token generation failed type=${e::class.simpleName ?: "unknown"}")
            throw e
        }
    }

    suspend fun close() {
        webPoTokenGenLock.withLock { dropWarming() }
        clearGenerator()
    }

    /** Stops a page still loading and closes one that loaded but was never picked up. Under [webPoTokenGenLock]. */
    private fun dropWarming() {
        val loading = warming ?: return
        warming = null
        warmingSessionId = null
        if (loading.isCompleted && !loading.isCancelled) {
            runCatching { loading.getCompleted().first.close() }
        } else {
            loading.cancel()
        }
    }

    private suspend fun clearGenerator() {
        webPoTokenGenLock.withLock {
            try {
                webPoTokenGenerator?.close()
            } catch (error: Exception) {
                TrackLog.e(TAG, "PO token WebView cleanup failed type=${error::class.simpleName ?: "unknown"}")
            }
            webPoTokenGenerator = null
            webPoTokenStreamingPot = null
            webPoTokenSessionId = null
        }
    }

    internal companion object {
        const val POTOKEN_TIMEOUT_MS = 8_000L
    }

    private suspend fun getWebClientPoToken(videoId: String, sessionId: String, forceRecreate: Boolean): PoTokenResult {
        val (poTokenGenerator, streamingPot, hasBeenRecreated) = run {
            val loading = webPoTokenGenLock.withLock {
                val current = webPoTokenGenerator
                val shouldRecreate = forceRecreate || current == null || current.isExpired || current.isDead ||
                    webPoTokenSessionId != sessionId
                if (!shouldRecreate) return@run Triple(current!!, webPoTokenStreamingPot!!, false)
                // A page already loading for this session (a forced recreate excepted) is waited on, not started again.
                val reuse = warming?.takeIf { !forceRecreate && warmingSessionId == sessionId && !it.isCancelled }
                reuse ?: run {
                    TrackLog.d(TAG, "Creating new PoTokenWebView (forceRecreate=$forceRecreate)")
                    dropWarming()
                    current?.close()
                    webPoTokenGenerator = null
                    webPoTokenStreamingPot = null
                    webPoTokenSessionId = null
                    warmScope.async {
                        val newGenerator = createMinter()
                        try {
                            newGenerator to newGenerator.generatePoToken(sessionId)
                        } catch (t: Throwable) {
                            runCatching { newGenerator.close() }
                            throw t
                        }
                    }.also {
                        warming = it
                        warmingSessionId = sessionId
                    }
                }
            }
            // Only this wait is bounded by the ask's timeout; the page keeps loading if it runs out.
            val (newGenerator, newStreamingPot) = try {
                loading.await()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                webPoTokenGenLock.withLock { if (warming === loading) { warming = null; warmingSessionId = null } }
                throw t
            }
            webPoTokenGenLock.withLock {
                if (warming === loading) {
                    warming = null
                    warmingSessionId = null
                    webPoTokenGenerator = newGenerator
                    webPoTokenStreamingPot = newStreamingPot
                    webPoTokenSessionId = sessionId
                    TrackLog.d(TAG, "Streaming PO token generated")
                }
            }
            Triple(newGenerator, newStreamingPot, true)
        }
        val playerPot = try {
            poTokenGenerator.generatePoToken(videoId)
        } catch (throwable: Throwable) {
            if (hasBeenRecreated) {
                throw throwable
            } else {
                TrackLog.e(TAG, "PO-token generation failed; recreating WebView")
                return getWebClientPoToken(videoId = videoId, sessionId = sessionId, forceRecreate = true)
            }
        }
        TrackLog.d(TAG, "PO token generated successfully")
        return PoTokenResult(
            playerRequestPoToken = streamingPot,
            streamingDataPoToken = playerPot,
        )
    }

    /** This generator as InnerTubeX's token provider, for WEB_REMIX and the other BotGuard clients. */
    fun asTokenProvider(): TokenProvider = object : TokenProvider {
        override val capabilities = TokenProviderCapabilities(
            providers = setOf(PoTokenProviderKind.WEB_BOTGUARD),
            usesWebView = true,
        )

        override suspend fun getPoToken(
            videoId: String,
            visitorData: String,
            cookie: String?,
        ): com.metrolist.innertubex.extraction.PoTokenResult? =
            getWebClientPoToken(videoId, visitorData)?.let { token ->
                com.metrolist.innertubex.extraction.PoTokenResult(
                    playerRequestToken = token.playerRequestPoToken,
                    streamingDataToken = token.streamingDataPoToken,
                    visitorData = visitorData,
                )
            }

        override suspend fun close() {
            this@PoTokenGenerator.close()
        }
    }
}
