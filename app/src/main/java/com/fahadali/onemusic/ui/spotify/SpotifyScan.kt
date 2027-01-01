package com.fahadali.onemusic.ui.spotify

import android.content.Intent
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.spotify.SpotifyBrowserActivity.Companion.LIBRARY
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/** The same job and page stay alive when the user hands a running scan to the service. */
internal class SpotifyScan(
    val browser: WebView,
    val expected: String,
    scope: CoroutineScope,
) {
    data class Result(val id: String, val title: String, val rows: List<Pair<String, String>>, val partial: Boolean) {
        fun intent(): Intent = Intent().putExtra(SpotifyBrowserActivity.KEY, id).putExtra(SpotifyBrowserActivity.TITLE, title)
            .putExtra(SpotifyBrowserActivity.PARTIAL, partial)
            .putStringArrayListExtra(SpotifyBrowserActivity.ROWS, ArrayList(rows.flatMap { listOf(it.first, it.second) }))
    }

    var window: SpotifyScanWindow? = null
    val importAll = expected == LIBRARY
    var signedOut = false
        private set
    val count = MutableStateFlow(0)
    val result = scope.async(Dispatchers.Main.immediate) { read(expected) { count.value = it } }

    fun accepts(url: String?, key: String = expected) = SpotifyBrowserActivity.targetOf(url) == key ||
        key == LIBRARY && SpotifyBrowserActivity.isHome(url)

    /** A fresh document for each list. A redirect or stale callback must never populate another list. */
    suspend fun playlist(key: String, progress: (Int) -> Unit): Result? {
        check(importAll && key != LIBRARY)
        val url = SpotifyBrowserActivity.urlFor(key)
        val loaded = withTimeoutOrNull(30_000L) {
            suspendCancellableCoroutine<Boolean> { ready ->
                browser.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame || accepts(request.url.toString(), key)) return false
                        if (request.url.host == "accounts.spotify.com" && request.url.path?.contains("/login") == true) {
                            signedOut = true
                            SpotifyHistory(browser.context.graph.device).checked(false)
                        }
                        if (ready.isActive) ready.resume(false)
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        if (ready.isActive && view.url == url && accepts(url, key)) ready.resume(true)
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                        if (request.isForMainFrame && ready.isActive) ready.resume(false)
                    }
                }
                browser.loadUrl(url)
            }
        }
        if (loaded != true) {
            browser.stopLoading()
            return null
        }
        return read(key, progress)
    }

    private suspend fun read(key: String, progress: (Int) -> Unit): Result? {
        val assets = browser.context.applicationContext.assets
        val script = withContext(Dispatchers.IO) { assets.open("spotify_page.js").bufferedReader().use { it.readText() } }
        val seen = linkedSetOf<Pair<String, String>>()
        var size = 0
        var title = ""
        var partial = true
        var idle = 0
        var waitingSince: Long? = null
        var first = true
        // Only interactive previews return rows through Binder. Bulk imports stay in process.
        val limit = if (importAll) 5_000_000 else 150_000
        for (step in 0 until (if (importAll) 10_000 else 600)) {
            if (Http.offlineMode() || !accepts(browser.url, key)) {
                seen.clear()
                break
            }
            val result = withTimeoutOrNull(10_000L) {
                suspendCancellableCoroutine<String?> { continuation ->
                    browser.evaluateJavascript("$script($first, ${key == LIBRARY})") { continuation.resume(it) }
                }
            }
            val batch = result?.let { runCatching { JSONObject(it) }.getOrNull() }
            // A transient hidden document or an empty viewport during the handoff is not
            // the last page. Do not advance the end-of-list counter until frames resume.
            if (batch == null || batch.optBoolean("waiting")) {
                val now = SystemClock.elapsedRealtime()
                if (waitingSince == null) waitingSince = now
                if (now - waitingSince >= 30_000L) break
                delay(500L)
                continue
            }
            if (batch.optString("id") != key) return null
            waitingSince = null
            first = false
            if (batch.optBoolean("signedOut")) {
                // The sign-in button may flash during page hydration.
                if (step < 6) {
                    delay(500L)
                    continue
                }
                signedOut = true
                SpotifyHistory(browser.context.graph.device).checked(false)
                return null
            }
            title = batch.optString("title").take(200)
            val rows = batch.optJSONArray("rows") ?: break
            val before = seen.size
            for (i in 0 until rows.length()) {
                val row = rows.optJSONArray(i) ?: continue
                val pair = row.optString(0).take(200) to row.optString(1).take(200)
                if (pair.first.isBlank() || pair.second.isBlank()) continue
                if (seen.add(pair)) size += pair.first.length + pair.second.length + 16
                if (size > limit) break
            }
            progress(seen.size)
            if (size > limit) break
            idle = if (seen.size == before) idle + 1 else 0
            if (seen.isEmpty()) {
                if (importAll && key == LIBRARY && idle >= 8 && batch.optBoolean("liked") && accepts(browser.url, key)) {
                    return Result(key, title, emptyList(), false)
                }
                if (idle >= 24) break
                delay(500L)
                continue
            }
            if (rows.length() > 0 && batch.optBoolean("end") && idle >= 3) {
                partial = false
                break
            }
            if (idle >= 16) break
            delay(if (batch.optBoolean("end")) 650L else 300L)
        }
        if (seen.isEmpty() || !accepts(browser.url, key)) return null
        if (key == SpotifyBrowserActivity.LIKED) SpotifyHistory(browser.context.graph.device).checked(true)
        return Result(key, title, seen.toList(), partial)
    }
}
