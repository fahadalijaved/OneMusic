package com.fahadali.onemusic.ui.spotify

import android.annotation.SuppressLint
import android.content.Intent
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SeslProgressBar
import androidx.core.view.WindowCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.spotify.SpotifyLinks
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.QuietWebChromeClient
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.OneDialog
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Spotify manages the session. Only read the list requested by the listener, never the sign-in page. */
class SpotifyBrowserActivity : AppCompatActivity() {
    private var page: WebView? = null
    private var reading: Job? = null
    private var scan: SpotifyScan? = null
    private lateinit var webContext: MutableContextWrapper
    private lateinit var frame: ToolbarLayout
    private var pending: PermissionRequest? = null
    private var permissionDialog: AlertDialog? = null
    private var fallback: AlertDialog? = null
    private lateinit var use: Button
    private var mediaAllowed = false
    private var loginAttempted = false
    private var requested: String? = null
    private var loaded = false
    private val accountOnly get() = intent.getStringExtra(KEY) == ACCOUNT

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Http.offlineMode()) return finish()
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContentView(R.layout.activity_sign_in)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        frame = findViewById(R.id.sign_in_frame)
        frame.appBarLayout.setUseFloatingToolbar(false)
        frame.setTitle(getString(if (accountOnly) R.string.spotify_account_page else R.string.spotify_import_title))
        frame.setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        val progress = findViewById<SeslProgressBar>(R.id.sign_in_progress)
        use = findViewById(R.id.sign_in_use)
        use.setText(if (accountOnly) R.string.spotify_web_done else R.string.spotify_sync_library)
        use.isEnabled = false
        val container = findViewById<FrameLayout>(R.id.sign_in_page)
        container.contentDescription = getString(R.string.spotify_tab)
        webContext = MutableContextWrapper(this)
        val browser = runCatching { WebView(webContext) }.getOrNull() ?: return pasteLink()
        container.addView(browser, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page = browser
        browser.settings.apply {
            // Library and playlists need the wide site, including the very first request after sign-in.
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            userAgentString = desktopAgent(userAgentString.orEmpty())
            allowFileAccess = false
            allowContentAccess = false
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
        }
        browser.webChromeClient = object : QuietWebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.isVisible = newProgress < 100
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                if (!canAskForMedia(request.origin, browser.url, request.resources) ||
                    pending != null || isFinishing || isDestroyed) return request.deny()
                if (mediaAllowed) return request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                pending = request
                permissionDialog = OneDialog(this@SpotifyBrowserActivity)
                    .setTitle(R.string.spotify_media_title)
                    .setMessage(R.string.spotify_media_message)
                    .setNegativeButton(R.string.spotify_deny) { _, _ -> resolvePermission(false) }
                    .setPositiveButton(R.string.spotify_allow) { _, _ -> resolvePermission(true) }
                    .setOnCancelListener { resolvePermission(false) }
                    .show()
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                if (request === pending) {
                    pending = null
                    permissionDialog?.dismiss()
                    permissionDialog = null
                }
            }
        }
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                return request.isForMainFrame && (url.scheme != "https" ||
                    (url.host != "spotify.com" && url.host?.endsWith(".spotify.com") != true))
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                resolvePermission(false)
                fallback?.dismiss()
                loaded = false
                if (scan?.importAll == true) requested = LIBRARY
                stopReading()
                use.isEnabled = false
                frame.setSubtitle(Uri.parse(url).host)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url != view.url) return
                loaded = true
                showPage(view)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (loaded && reading?.isActive != true) showPage(view)
            }
        }
        use.setOnClickListener {
            if (accountOnly) {
                finishAccount(browser)
                return@setOnClickListener
            }
            val target = targetOf(browser.url)
            when {
                scan?.let { it.count.value > 0 || it.result.isCompleted } == true -> runInBackground(browser)
                reading?.isActive == true -> stopReading()
                !isPlayer(browser.url) -> return@setOnClickListener
                target != null -> read(browser, target)
                else -> openList(browser, LIBRARY)
            }
        }
        onBackPressedDispatcher.addCallback(this) {
            when {
                reading?.isActive == true -> stopReading()
                accountOnly -> finishAccount(browser)
                browser.canGoBack() -> browser.goBack()
                else -> finish()
            }
        }
        val key = intent.getStringExtra(KEY)
        if (accountOnly) browser.loadUrl("https://open.spotify.com/")
        else openList(browser, key?.takeIf { it == LIKED || playlistId.matches(it) } ?: LIBRARY)
    }

    /** Account management never starts an import. Only record visible, unambiguous sign-in controls. */
    private fun finishAccount(browser: WebView) {
        if (!isPlayer(browser.url)) return finish()
        browser.evaluateJavascript("""
            (() => {
                if (location.origin !== 'https://open.spotify.com') return null;
                const shown = selectors => document.querySelector(selectors)?.getClientRects().length;
                if (shown('[data-testid="login-button"], [data-testid="login-button-desktop"]')) return false;
                if (shown('[data-testid="user-widget-link"], [data-testid="user-widget-avatar"]')) return true;
                return null;
            })()
        """.trimIndent()) { result ->
            result?.toBooleanStrictOrNull()?.let { SpotifyHistory(graph.device).checked(it) }
            finish()
        }
    }

    /** The phone site only offers an app install for Library. Request the wide web player for lists. */
    private fun openList(browser: WebView, key: String) {
        requested = key
        loaded = false
        use.isEnabled = false
        browser.loadUrl(urlFor(key))
    }

    private fun signIn(browser: WebView) {
        loginAttempted = true
        val key = targetOf(browser.url) ?: LIBRARY
        requested = key
        browser.loadUrl("https://accounts.spotify.com/login?continue=" + Uri.encode(urlFor(key)))
    }

    private fun showPage(browser: WebView) {
        val url = browser.url
        val uri = Uri.parse(url.orEmpty())
        frame.setSubtitle(uri.host)
        if (uri.host == "accounts.spotify.com" && uri.path?.contains("/login") == true) {
            SpotifyHistory(graph.device).checked(false)
            if (requested == null) requested = LIBRARY
        }
        if (accountOnly) {
            use.isEnabled = true
            return
        }
        if (reading?.isActive == true) return
        val target = targetOf(url)
        use.isEnabled = isPlayer(url)
        frame.setTitle(getString(if (use.isEnabled) R.string.spotify_library else R.string.spotify_login))
        use.setText(when {
            !use.isEnabled || target == LIBRARY || isHome(url) -> R.string.spotify_sync_library
            target == null -> R.string.spotify_open_library
            else -> R.string.spotify_use_page
        })
        if (!use.isEnabled) return
        val expected = requested ?: return
        if (expected == target || expected == LIBRARY && isHome(url)) read(browser, expected)
    }

    private fun resolvePermission(allow: Boolean) {
        val request = pending ?: return
        pending = null
        permissionDialog?.dismiss()
        permissionDialog = null
        if (allow && canAskForMedia(request.origin, page?.url, request.resources)) {
            mediaAllowed = true
            request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
        } else request.deny()
    }

    private fun pasteLink() {
        val url = SpotifyLinks.extract(page?.url.orEmpty())
        setResult(PASTE_LINK, Intent().apply { if (url != null) data = Uri.parse(url) })
        finish()
    }

    private fun noRows(browser: WebView) {
        fallback = OneDialog(this)
            .setTitle(R.string.spotify_no_rows)
            .setMessage(R.string.spotify_blocked)
            .setNeutralButton(R.string.spotify_login) { _, _ -> signIn(browser) }
            .setNegativeButton(R.string.spotify_reload) { _, _ -> openList(browser, targetOf(browser.url) ?: LIBRARY) }
            .setPositiveButton(R.string.spotify_use_link) { _, _ -> pasteLink() }
            .show()
    }

    private fun stopReading() {
        reading?.cancel()
        scan?.result?.cancel()
        scan = null
        reading = null
        if (loaded) {
            requested = null
            page?.let(::showPage)
        }
    }

    private fun read(browser: WebView, expected: String) {
        requested = null
        use.setText(android.R.string.cancel)
        frame.setTitle(getString(R.string.spotify_loading_library))
        val session = SpotifyScan(browser, expected, graph.appScope)
        scan = session
        reading = lifecycleScope.launch {
            val progress = launch {
                session.count.collect { count ->
                    if (count > 0) {
                        frame.setTitle(getString(R.string.spotify_reading, count))
                        use.setText(R.string.spotify_background)
                    }
                }
            }
            val result = try {
                session.result.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                progress.cancel()
            }
            if (result != null && session.importAll) {
                // A short library can finish before the user has time to tap Run in background.
                runInBackground(browser)
                return@launch
            }
            scan = null
            reading = null
            if (result == null) {
                showPage(browser)
                if (session.accepts(browser.url)) {
                    if (!loginAttempted && session.signedOut) signIn(browser)
                    else noRows(browser)
                }
            } else {
                setResult(RESULT_OK, result.intent())
                finish()
            }
        }
    }

    private fun runInBackground(browser: WebView) {
        val session = scan ?: return
        val window = if (pending == null) runCatching { SpotifyScanWindow.open(browser) }.getOrNull() else null
        if (window == null || !SpotifyScanService.start(this, session)) {
            window?.close()
            if (session.result.isCompleted) {
                use.isEnabled = true
                use.setText(R.string.spotify_background)
            }
            snack(R.string.spotify_background_unavailable)
            return
        }
        // Only release the activity's observer. The service owns the running scan and its WebView now.
        reading?.cancel()
        reading = null
        scan = null
        page = null
        browser.webChromeClient = scanChromeClient(browser, mediaAllowed)
        browser.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (!session.accepts(url)) session.result.cancel()
            }
        }
        session.window = window
        window.attach(browser, webContext)
        finish()
    }

    override fun onDestroy() {
        reading?.cancel()
        scan?.result?.cancel()
        resolvePermission(false)
        fallback?.dismiss()
        page?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        page = null
        super.onDestroy()
    }

    companion object {
        // Carry over only permission explicitly granted for this window. Never retain the Activity.
        private fun scanChromeClient(current: WebView, allowed: Boolean) = object : QuietWebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                if (allowed && canAskForMedia(request.origin, current.url, request.resources)) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                } else request.deny()
            }
        }

        internal fun urlFor(key: String) = when (key) {
            LIBRARY -> LIBRARY_URL
            LIKED -> "https://open.spotify.com/collection/tracks"
            else -> SpotifyLinks.publicUrl(key)
        }

        private const val LIBRARY_URL = "https://open.spotify.com/collection/playlists"
        private val playlistId = Regex("[A-Za-z0-9]{22}")

        internal fun desktopAgent(original: String): String {
            val chrome = Regex("Chrome/[0-9.]+").find(original)?.value ?: "Chrome/130.0.0.0"
            return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
        }

        private fun path(url: String?): String? = if (isPlayer(url))
            Uri.parse(url).path.orEmpty().replaceFirst(Regex("^/intl-[a-z-]+"), "").trimEnd('/') else null

        internal fun isHome(url: String?) = path(url) == ""

        internal fun targetOf(url: String?): String? = when (val path = path(url)) {
            "/collection", "/collection/playlists" -> LIBRARY
            "/collection/tracks" -> LIKED
            else -> path?.takeIf { it.startsWith("/playlist/") }?.removePrefix("/playlist/")?.takeIf(playlistId::matches)
        }

        private fun isPlayer(url: String?) = url != null && Uri.parse(url).let {
            it.scheme == "https" && it.host == "open.spotify.com" && it.port in listOf(-1, 443) && it.userInfo == null
        }

        internal fun canAskForMedia(origin: Uri, page: String?, resources: Array<String>) =
            isPlayer(origin.toString()) && isPlayer(page) && resources.singleOrNull() == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID

        const val PASTE_LINK = RESULT_FIRST_USER
        const val KEY = "spotify.key"
        const val TITLE = "spotify.title"
        const val ROWS = "spotify.rows"
        const val PARTIAL = "spotify.partial"
        const val LIKED = "liked"
        const val LIBRARY = "library"
        const val ACCOUNT = "account"
    }
}
