package com.fahadali.onemusic.youtube

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Headers.Companion.toHeaders
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.youtube.potoken.BadWebViewException
import com.fahadali.onemusic.engine.youtube.potoken.PO_TOKEN_HTML
import com.fahadali.onemusic.engine.youtube.potoken.PoTokenException
import com.fahadali.onemusic.engine.youtube.potoken.PoTokenMinter
import com.fahadali.onemusic.engine.youtube.potoken.buildExceptionForJsError
import com.fahadali.onemusic.engine.youtube.potoken.parseChallengeData
import com.fahadali.onemusic.engine.youtube.potoken.parseIntegrityTokenData
import com.fahadali.onemusic.engine.youtube.potoken.stringToU8
import com.fahadali.onemusic.engine.youtube.potoken.u8ToBase64
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.fahadali.onemusic.ui.common.QuietWebChromeClient

/**
 * The phone's BotGuard page ([PoTokenMinter]): a hidden WebView that loads [PO_TOKEN_HTML], runs YouTube's challenge and then mints
 * PoTokens for the stream resolver. Created on the main thread (WebView requires it); nothing on the main thread ever waits for it:
 * [create] and [generatePoToken] suspend and are awaited from the resolver's IO work.
 */
class PoTokenWebView private constructor(
    context: Context,
    // Completed exactly once, when initialization ends (the page, or why it failed).
    private val ready: CompletableDeferred<PoTokenWebView>,
) : PoTokenMinter {
    private val webView = WebView(context)
    private val scope = MainScope()

    // Initialization ends once: its errors can arrive from several paths (JS console "Uncaught",
    // botguard request failure, renderer gone), and only the first one counts.
    private val initResumed = AtomicBoolean(false)

    @Volatile
    private var closed = false

    /**
     * Set when the renderer died or a generate timed out. The render-gone callback isn't
     * delivered reliably enough on its own; callers check this to recreate immediately.
     */
    @Volatile
    override var isDead: Boolean = false
        private set
    private val poTokenContinuations =
        Collections.synchronizedMap(HashMap<String, Continuation<String>>())
    // Makes each generatePoToken call's continuation key unique (see generatePoToken).
    private val requestCounter = java.util.concurrent.atomic.AtomicLong()
    private val exceptionHandler = CoroutineExceptionHandler { _, t ->
        onInitializationErrorCloseAndCancel(t)
    }
    private lateinit var expirationInstant: Instant

    //region Initialization
    init {
        val webViewSettings = webView.settings
        //noinspection SetJavaScriptEnabled we want to use JavaScript!
        webViewSettings.javaScriptEnabled = true
        webViewSettings.userAgentString = USER_AGENT
        webViewSettings.blockNetworkLoads = true // the WebView does not need internet access

        // so that we can run async functions and get back the result
        webView.addJavascriptInterface(this, JS_INTERFACE)

        webView.webChromeClient = object : QuietWebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                val msg = m.message()
                // Log all console messages for debugging
                when (m.messageLevel()) {
                    ConsoleMessage.MessageLevel.ERROR -> TrackLog.e(TAG, "JS: $msg")
                    ConsoleMessage.MessageLevel.WARNING -> TrackLog.w(TAG, "JS: $msg")
                    else -> TrackLog.d(TAG, "JS: $msg")
                }

                if (msg.contains("Uncaught")) {
                    val fmt = "\"$msg\", source: ${m.sourceId()} (${m.lineNumber()})"
                    if (initResumed.get()) {
                        // Post-init: our static HTML already executed fine, so an uncaught error
                        // here comes from Google's remotely-served botguard/minter JS — transient,
                        // NOT a BadWebViewException, which would permanently disable poTokens for
                        // the session in PoTokenGenerator (same rationale as onRenderProcessGone).
                        TrackLog.e(TAG, "Uncaught JavaScript error after initialization")
                        isDead = true
                        val exception = PoTokenException(fmt)
                        close()
                        popAllPoTokenContinuations().forEach { (_, cont) ->
                            runCatching { cont.resumeWithException(exception) }
                        }
                    } else {
                        val exception = BadWebViewException(fmt)
                        TrackLog.e(TAG, "This WebView implementation is unavailable")

                        onInitializationErrorCloseAndCancel(exception)
                        popAllPoTokenContinuations().forEach { (_, cont) ->
                            runCatching { cont.resumeWithException(exception) }
                        }
                    }
                }
                // Recorded above in the track log; handled, so the WebView does not echo it to logcat.
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            // API 26+ callback; on providers that don't deliver it the withTimeout nets in
            // create()/generatePoToken() carry the recovery.
            @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.O)
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                val didCrash = runCatching { detail.didCrash() }.getOrNull()
                TrackLog.e(TAG, "PoToken WebView render process gone (didCrash=$didCrash)")
                isDead = true
                // Transient (OOM kill under memory pressure), NOT a BadWebViewException — that
                // would permanently disable poTokens for the session in PoTokenGenerator.
                val exception = PoTokenException("WebView render process gone (didCrash=$didCrash)")
                onInitializationErrorCloseAndCancel(exception)
                popAllPoTokenContinuations().forEach { (_, cont) ->
                    runCatching { cont.resumeWithException(exception) }
                }
                // Consume the event so the framework doesn't kill the app process.
                return true
            }
        }
    }

    /**
     * Must be called right after instantiating [PoTokenWebView] to perform the actual
     * initialization. This will asynchronously go through all the steps needed to load BotGuard,
     * run it, and obtain an `integrityToken`.
     */
    private fun loadHtmlAndObtainBotguard() {
        TrackLog.d(TAG, "loadHtmlAndObtainBotguard() called")

        scope.launch(exceptionHandler) {
            val html = PO_TOKEN_HTML

            // calls downloadAndRunBotguard() when the page has finished loading
            val data = html.replaceFirst("</script>", "\n$JS_INTERFACE.downloadAndRunBotguard()</script>")
            webView.loadDataWithBaseURL("https://www.youtube.com", data, "text/html", "utf-8", null)
        }
    }

    /**
     * Called during initialization by the JavaScript snippet appended to the HTML page content in
     * [loadHtmlAndObtainBotguard] after the WebView content has been loaded.
     */
    @JavascriptInterface
    fun downloadAndRunBotguard() {
        TrackLog.d(TAG, "downloadAndRunBotguard() called")

        makeBotguardServiceRequest(
            "https://www.youtube.com/api/jnn/v1/Create",
            "[ \"$REQUEST_KEY\" ]",
            parse = ::parseChallengeData,
        ) { parsedChallengeData ->
            webView.evaluateJavascript(
                """try {
                    data = $parsedChallengeData
                    runBotGuard(data).then(function (result) {
                        this.webPoSignalOutput = result.webPoSignalOutput
                        $JS_INTERFACE.onRunBotguardResult(result.botguardResponse)
                    }, function (error) {
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    })
                } catch (error) {
                    $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                }""",
                null
            )
        }
    }

    /**
     * Called during initialization by the JavaScript snippets from either
     * [downloadAndRunBotguard] or [onRunBotguardResult].
     */
    @JavascriptInterface
    fun onJsInitializationError(error: String) {
        if (BuildConfig.DEBUG) {
            TrackLog.e(TAG, "PO-token JavaScript initialization failed")
        }
        onInitializationErrorCloseAndCancel(buildExceptionForJsError(error))
    }

    /**
     * Called during initialization by the JavaScript snippet from [downloadAndRunBotguard] after
     * obtaining the BotGuard execution output [botguardResponse].
     */
    @JavascriptInterface
    fun onRunBotguardResult(botguardResponse: String) {
        TrackLog.d(TAG, "BotGuard answered (${botguardResponse.length} chars)")
        makeBotguardServiceRequest(
            "https://www.youtube.com/api/jnn/v1/GenerateIT",
            "[ \"$REQUEST_KEY\", \"$botguardResponse\" ]",
            parse = ::parseIntegrityTokenData,
        ) { (integrityToken, expirationTimeInSeconds) ->
            TrackLog.d(TAG, "GenerateIT response received")
            try {
                TrackLog.d(TAG, "Parsed integrity token; expires in $expirationTimeInSeconds sec")

                // leave 10 minutes of margin just to be sure
                expirationInstant = Instant.now().plusSeconds(expirationTimeInSeconds).minus(10, ChronoUnit.MINUTES)

                // Store integrityToken and create the minter callback ONCE
                // NOTE: createPoTokenMinter is now async, so we use .then()
                TrackLog.d(TAG, "Evaluating createPoTokenMinter JavaScript...")
                webView.evaluateJavascript(
                    """try {
                        console.log('[JS] Setting integrityToken and calling createPoTokenMinter...');
                        this.integrityToken = $integrityToken
                        console.log('[JS] integrityToken set, now calling createPoTokenMinter...');
                        createPoTokenMinter(webPoSignalOutput, integrityToken).then(function() {
                            console.log('[JS] createPoTokenMinter .then() resolved!');
                            $JS_INTERFACE.onMinterCreated()
                        }).catch(function(error) {
                            console.log('[JS] createPoTokenMinter .catch() error: ' + error);
                            $JS_INTERFACE.onJsInitializationError(error + "\n" + (error.stack || ''))
                        })
                    } catch (error) {
                        console.log('[JS] createPoTokenMinter SYNC error: ' + error);
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    }""",
                    null
                )
            } catch (e: Exception) {
                TrackLog.e(TAG, "Failed to start the minter type=${e::class.simpleName ?: "unknown"}")
                onInitializationErrorCloseAndCancel(PoTokenException("starting the minter failed: ${e.message}"))
            }
        }
    }
    /**
     * Called during initialization after the poToken minter has been created successfully.
     */
    @JavascriptInterface
    fun onMinterCreated() {
        TrackLog.d(TAG, "poToken minter created successfully, initialization complete")
        if (initResumed.compareAndSet(false, true)) {
            ready.complete(this)
        }
    }
    //endregion

    //region Obtaining poTokens
    override suspend fun generatePoToken(identifier: String): String {
        if (isDead || closed) {
            // Fail fast (no fixed timeout wait): PoTokenGenerator's retry path recreates the
            // WebView from scratch.
            throw PoTokenException("PoToken WebView is dead/closed — instance must be recreated")
        }
        // Continuations are keyed by a per-call unique key, not the raw identifier: concurrent
        // calls for the same videoId (player + prefetch/download) would otherwise silently
        // overwrite each other's continuation and orphan one caller into the timeout.
        val requestKey = "$identifier#${requestCounter.incrementAndGet()}"
        return try {
            withTimeout(GENERATE_TIMEOUT_MS) {
                generatePoTokenInternal(identifier, requestKey)
            }
        } catch (e: TimeoutCancellationException) {
            // A renderer that never answers is wedged/dead (safety net for providers where
            // onRenderProcessGone doesn't fire) — drop the pending continuation and fail fast;
            // PoTokenGenerator's retry recreates the WebView from scratch.
            isDead = true
            popPoTokenContinuation(requestKey)
            TrackLog.e(TAG, "PO-token generation timed out after ${GENERATE_TIMEOUT_MS}ms")
            throw PoTokenException("poToken generation timed out after ${GENERATE_TIMEOUT_MS}ms")
        }
    }

    private suspend fun generatePoTokenInternal(identifier: String, requestKey: String): String {
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                TrackLog.d(TAG, "PO-token generation requested")
                addPoTokenEmitter(requestKey, cont)
                // The IIFE keeps requestKey/u8Identifier lexically captured per call: bare globals
                // here would let a concurrent call reassign them before this call's promise
                // resolves, delivering this token to the other call's continuation.
                webView.evaluateJavascript(
                    """(function() {
                        var requestKey = "$requestKey"
                        try {
                            var u8Identifier = ${stringToU8(identifier)}
                            obtainPoToken(u8Identifier).then(function(poTokenU8) {
                                $JS_INTERFACE.onObtainPoTokenResult(requestKey, poTokenU8.join(","))
                            }).catch(function(error) {
                                $JS_INTERFACE.onObtainPoTokenError(requestKey, error + "\n" + (error.stack || ''))
                            })
                        } catch (error) {
                            $JS_INTERFACE.onObtainPoTokenError(requestKey, error + "\n" + error.stack)
                        }
                    })()""",
                    null
                )
            }
        }
    }

    /**
     * Called by the JavaScript snippet from [generatePoToken] when an error occurs in calling the
     * JavaScript `obtainPoToken()` function.
     */
    @JavascriptInterface
    fun onObtainPoTokenError(requestKey: String, error: String) {
        if (BuildConfig.DEBUG) {
            TrackLog.e(TAG, "PO-token JavaScript callback failed")
        }
        // Always transient here: the minter was already created successfully, so even a
        // "SyntaxError" comes from Google's challenge/program data, not a broken WebView engine —
        // buildExceptionForJsError's BadWebViewException mapping would permanently disable
        // poTokens for the session in PoTokenGenerator.
        popPoTokenContinuation(requestKey)?.resumeWithException(PoTokenException(error))
    }

    /**
     * Called by the JavaScript snippet from [generatePoToken] with the per-call request key and the
     * result of the JavaScript `obtainPoToken()` function.
     */
    @JavascriptInterface
    fun onObtainPoTokenResult(requestKey: String, poTokenU8: String) {
        TrackLog.d(TAG, "Encoded PO-token result received")
        val poToken = try {
            u8ToBase64(poTokenU8)
        } catch (t: Throwable) {
            popPoTokenContinuation(requestKey)?.resumeWithException(t)
            return
        }

        TrackLog.d(TAG, "PO token decoded")
        popPoTokenContinuation(requestKey)?.resume(poToken)
    }

    override val isExpired: Boolean
        get() = Instant.now().isAfter(expirationInstant)
    //endregion

    //region Handling multiple emitters
    private fun addPoTokenEmitter(identifier: String, continuation: Continuation<String>) {
        poTokenContinuations[identifier] = continuation
    }

    private fun popPoTokenContinuation(identifier: String): Continuation<String>? {
        return poTokenContinuations.remove(identifier)
    }

    private fun popAllPoTokenContinuations(): Map<String, Continuation<String>> {
        val result = poTokenContinuations.toMap()
        poTokenContinuations.clear()
        return result
    }
    //endregion

    //region Utils
    /**
     * Posts [data] to BotGuard's [url], reads and [parse]s the answer off the main thread (the JSON never touches it), then hands the
     * parsed result to [handleParsed] on the main thread, where the page is.
     */
    private fun <T> makeBotguardServiceRequest(
        url: String,
        data: String,
        parse: (String) -> T,
        handleParsed: (T) -> Unit,
    ) {
        scope.launch(exceptionHandler) {
            val requestBuilder = okhttp3.Request.Builder()
                .post(data.toRequestBody())
                .headers(mapOf(
                    "User-Agent" to USER_AGENT,
                    "Accept" to "application/json",
                    "Content-Type" to "application/json+protobuf",
                    "x-goog-api-key" to GOOGLE_API_KEY,
                    "x-user-agent" to "grpc-web-javascript/0.1",
                ).toHeaders())
                .url(url)
            // .use{} so the response is closed on the non-200 path too (an unread body would
            // otherwise strand its connection).
            val (httpCode, body) = withContext(Dispatchers.IO) {
                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    response.code to if (response.code == 200) response.body?.string() else null
                }
            }
            // Treat an empty 200 body as a failure too: handleResponseBody would otherwise pass
            // "" to parseChallengeData/parseIntegrityTokenData and fail later with a murkier error.
            if (body.isNullOrEmpty()) {
                onInitializationErrorCloseAndCancel(PoTokenException("Invalid botguard response (code=$httpCode, empty body)"))
            } else {
                val parsed = withContext(Dispatchers.Default) { runCatching { parse(body) } }
                parsed.fold(handleParsed) { e ->
                    TrackLog.e(TAG, "Failed to parse the BotGuard answer type=${e::class.simpleName ?: "unknown"}")
                    onInitializationErrorCloseAndCancel(PoTokenException("parsing the BotGuard answer failed: ${e::class.simpleName}"))
                }
            }
        }
    }

    private fun onInitializationErrorCloseAndCancel(error: Throwable) {
        close()
        if (initResumed.compareAndSet(false, true)) {
            // Nobody may be waiting any more (the init timed out): completing is harmless then.
            ready.completeExceptionally(error)
        }
    }

    override fun close() {
        if (closed) return
        closed = true

        scope.cancel()

        // WebView methods must run on the thread that created the WebView (main), but some
        // callers arrive on the JavaBridge thread (onJsInitializationError) — post the teardown
        // there instead of letting it throw and leak the instance.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            destroyWebView()
        } else {
            Handler(Looper.getMainLooper()).post { destroyWebView() }
        }
    }

    @MainThread
    private fun destroyWebView() {
        // After a render-process crash some WebView methods can throw — never let teardown crash.
        runCatching {
            webView.clearHistory()
            webView.clearCache(true)

            webView.loadUrl("about:blank")

            webView.onPause()
            webView.removeAllViews()
            webView.destroy()
        }.onFailure { TrackLog.w(TAG, "PO-token WebView teardown failed type=${it::class.simpleName ?: "unknown"}") }
    }
    //endregion

    companion object {
        private const val TAG = "OM/PoTokenPage"

        // YouTube's own public web-client constants (what youtube.com sends from every browser), not credentials of any account.
        private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
        private const val JS_INTERFACE = "PoTokenWebView"

        // Init does network round-trips (botguard Create/GenerateIT) + JS execution; a WebView
        // that hasn't finished after this long has a dead/wedged renderer or dead network.
        private const val INIT_TIMEOUT_MS = 45_000L

        // A live renderer mints a poToken in well under a second.
        private const val GENERATE_TIMEOUT_MS = 15_000L

        private val httpClient: OkHttpClient get() = Http.client

        /**
         * Makes a page and waits, off the main thread, until it can mint. The WebView is made and loaded on the main thread, which only
         * starts the work; the wait is on the caller's thread.
         */
        suspend fun create(context: Context): PoTokenWebView {
            val ready = CompletableDeferred<PoTokenWebView>()
            val page = withContext(Dispatchers.Main) {
                PoTokenWebView(context.applicationContext, ready).also { it.loadHtmlAndObtainBotguard() }
            }
            try {
                return withTimeout(INIT_TIMEOUT_MS) { ready.await() }
            } catch (e: TimeoutCancellationException) {
                TrackLog.e(TAG, "PoTokenWebView init timed out after ${INIT_TIMEOUT_MS}ms")
                closeQuietly(page)
                throw PoTokenException("PoTokenWebView init timed out after ${INIT_TIMEOUT_MS}ms")
            } catch (e: CancellationException) {
                // The caller gave up: the half-made page must not leak.
                closeQuietly(page)
                throw e
            } catch (e: Exception) {
                closeQuietly(page)
                throw e
            }
        }

        private suspend fun closeQuietly(potWv: PoTokenWebView?) {
            if (potWv == null) return
            withContext(NonCancellable + Dispatchers.Main) {
                // Marked as finished, so a late page or network callback does nothing.
                potWv.initResumed.set(true)
                potWv.close()
            }
        }
    }
}
