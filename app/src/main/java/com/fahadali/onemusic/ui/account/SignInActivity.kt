package com.fahadali.onemusic.ui.account

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SeslProgressBar
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.Accounts
import com.fahadali.onemusic.engine.account.AuthCookies
import com.fahadali.onemusic.engine.account.CapturedSession
import com.fahadali.onemusic.engine.account.PageSession
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.BusyButton
import com.fahadali.onemusic.ui.common.QuietWebChromeClient
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.youtube.AndroidWebCookies
import com.google.android.material.snackbar.Snackbar
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Google's own sign-in page for YouTube Music, in the app ([MODE_SIGN_IN]), or YouTube Music itself as the saved account, to choose
 * another of its channels there ([MODE_SWITCH_CHANNEL]).
 *
 * - The page is the real one (passkeys, two-step verification and all work); the app never sees a password.
 * - "Use this account" becomes available only once the page has finished loading YouTube Music, and nothing is ever taken without it:
 *   a login with several channels may still be choosing one on that very page.
 * - On the tap: the page's cookie (it must hold a signing secret), flushed, then the page's own identity; both go to the account
 *   manager, which checks them with YouTube before storing anything. Success closes the page with [Activity.RESULT_OK]; a failure says
 *   so and the page stays. Cookie reads, flushing and parsing run off the main thread. The check itself ([SignInCheck]) runs in the
 *   app's scope and its answer outlives the page: folding, turning or a theme change mid-check neither cuts it short nor loses it.
 * - Signing in on a phone with Google accounts starts with the accounts step ([AccountPick]): "Choose an account" opens the system's
 *   account chooser and the page then opens at the account chosen there; "Use another account", or leaving the chooser without one,
 *   opens the page as before. The page is not loaded (nor its jar readied) until then.
 * - Back goes back in the page first, then closes it (cancelled). A phone without a WebView closes it with [RESULT_UNAVAILABLE].
 */
class SignInActivity : AppCompatActivity() {

    private lateinit var frame: ToolbarLayout
    private lateinit var progress: SeslProgressBar
    private lateinit var use: BusyButton
    private lateinit var useButton: Button
    private lateinit var pageFrame: View
    private lateinit var pick: View
    private lateinit var useRow: View
    private lateinit var choose: Button
    private lateinit var other: Button
    private var webView: WebView? = null
    private val check: SignInCheck by viewModels()

    private val mode: WebSessionMode
        get() = if (intent.getStringExtra(EXTRA_MODE) == MODE_SWITCH_CHANNEL) WebSessionMode.SWITCH_CHANNEL else WebSessionMode.SIGN_IN

    /** The page shows YouTube Music, signed in or about to be: the button is offered. */
    var pageReady = false
        private set

    /** The accounts step is showing: the page has not been opened yet. */
    var picking = false
        private set

    /** The address the page was opened at, once it has been (also with a stand-in page, which loads nothing). */
    internal var openedUrl: String? = null
        private set

    /** The system's account chooser; its answer opens the page, at the account chosen or as before. */
    private val chooseAccount = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val email = AccountPick.chosen(
            result.resultCode,
            data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE),
            data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME),
        )
        TrackLog.i(TAG, if (email != null) "account chosen on the phone" else "no account chosen: Google's page asks")
        startPage(email)
    }

    private val back = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val page = webView
            if (page != null && page.canGoBack()) page.goBack() else finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContentView(R.layout.activity_sign_in)
        applySystemBarAppearance()
        frame = findViewById(R.id.sign_in_frame)
        frame.appBarLayout.setUseFloatingToolbar(false)
        frame.setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
        progress = findViewById(R.id.sign_in_progress)
        useButton = findViewById(R.id.sign_in_use)
        use = BusyButton(useButton, findViewById(R.id.sign_in_use_busy))
        useButton.setOnClickListener { capture() }
        pageFrame = findViewById(R.id.sign_in_page)
        pick = findViewById(R.id.sign_in_pick)
        useRow = findViewById(R.id.sign_in_use_row)
        choose = findViewById(R.id.sign_in_pick_choose)
        other = findViewById(R.id.sign_in_pick_other)
        choose.setOnClickListener { chooseAccount() }
        other.setOnClickListener { startPage(null) }
        onBackPressedDispatcher.addCallback(this, back)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { check.step.collect(::render) } }

        val container = findViewById<FrameLayout>(R.id.sign_in_page)
        val test = pageForTests
        val restored = if (test != null) {
            container.addView(test(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            false
        } else {
            val page = runCatching { WebView(this) }.getOrElse {
                TrackLog.w(TAG, "no WebView on this phone: ${it::class.simpleName}")
                setResult(RESULT_UNAVAILABLE)
                finish()
                return
            }
            webView = page
            configure(page)
            container.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            // Turned or folded mid-way: the page comes back where it was, with its jar untouched (preparing it again would sign it out).
            savedInstanceState?.getBundle(KEY_PAGE)?.let { page.restoreState(it) != null } == true
        }
        val opened = savedInstanceState?.getString(KEY_OPENED)
        when {
            restored -> {
                openedUrl = opened
                showAddress(webView?.url ?: opened)
            }
            // Opened before, but the page had nothing to keep yet: open it again where it was.
            opened != null -> open(opened)
            // The accounts step was showing (the chooser's answer, if one is on its way, comes after this).
            savedInstanceState?.getBoolean(KEY_PICKING) == true -> showPick()
            AccountPick.offer(mode, googleAccountTypes()) -> showPick()
            else -> startPage(null)
        }
    }

    /** The account types the phone has authenticators for (no permission needed; the accounts themselves stay hidden). */
    private fun googleAccountTypes(): List<String> =
        runCatching { AccountManager.get(this).authenticatorTypes.map { it.type } }.getOrDefault(emptyList())

    /** The accounts step, in the page's place, with its two pills at the footer. */
    private fun showPick() {
        setPicking(true)
        frame.setSubtitle(null)
        frame.collapsedSubtitle = null
    }

    private fun setPicking(on: Boolean) {
        picking = on
        pick.visibility = if (on) View.VISIBLE else View.GONE
        pageFrame.visibility = if (on) View.INVISIBLE else View.VISIBLE
        choose.visibility = if (on) View.VISIBLE else View.GONE
        other.visibility = if (on) View.VISIBLE else View.GONE
        useRow.visibility = if (on) View.GONE else View.VISIBLE
    }

    /** "Choose an account": the system's chooser, Google accounts only. A phone that cannot show it opens the page as before. */
    private fun chooseAccount() {
        if (!picking) return
        val intent = AccountManager.newChooseAccountIntent(null, null, arrayOf(AccountPick.GOOGLE), null, null, null, null)
        runCatching { chooseAccount.launch(intent) }.onFailure {
            TrackLog.w(TAG, "no account chooser: ${it::class.simpleName}")
            startPage(null)
        }
    }

    /** Leaves the accounts step (if it showed) and opens the page: at [email]'s account, or as before when there is none. */
    private fun startPage(email: String?) {
        setPicking(false)
        open(if (mode == WebSessionMode.SIGN_IN) AccountPick.signInUrl(email) else "$MUSIC_ORIGIN/")
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(page: WebView) {
        page.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true
        }
        // WebAuthn stays off (WebView's default): androidx.webkit's "for the app" mode needs google.com's Digital Asset Links to name
        // this app, and its "for browsers" mode needs Google Password Manager's privileged-browser list to. Neither can be had, so
        // Google's page offers its other ways (password, "Is it you?" on the phone).
        // Google's sign-in moves between its own sites: third-party cookies for this page only.
        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(page, true) }
        page.webChromeClient = object : QuietWebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 0..99) View.VISIBLE else View.GONE
            }
        }
        page.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                showAddress(url)
                setReady(false)
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) = pageFinished(url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // Web pages only: no app links, intents or other schemes from inside the sign-in page.
                val scheme = request.url.scheme?.lowercase()
                return scheme != "https" && scheme != "http"
            }
        }
    }

    /** Readies the page's cookie jar (off the main thread, by the account manager), then loads [url]. */
    private fun open(url: String) {
        openedUrl = url
        showAddress(url)
        val page = webView ?: return
        lifecycleScope.launch {
            graph.accounts.prepareWebSession(mode)
            if (mode == WebSessionMode.SIGN_IN) {
                page.clearCache(true)
                page.clearHistory()
                page.clearFormData()
            }
            page.loadUrl(url)
        }
    }

    /**
     * A page finished loading. Reaching YouTube Music only offers the button: taking the session here, unasked, raced a login still
     * choosing its channel on this page, and stored a made-up "Personal" identity.
     */
    internal fun pageFinished(url: String?) {
        showAddress(url)
        progress.visibility = View.GONE
        setReady(url?.startsWith(MUSIC_ORIGIN) == true)
    }

    private fun setReady(ready: Boolean) {
        pageReady = ready
        if (!use.busy) useButton.isEnabled = ready
    }

    private fun showAddress(url: String?) {
        val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() } ?: return
        frame.setSubtitle(host)
        frame.collapsedSubtitle = host
    }

    /** "Use this account": the page's cookie and identity, checked and stored by the account manager. */
    private fun capture() {
        val page = webView ?: return
        if (!pageReady || use.busy) return
        setBusy(true)
        lifecycleScope.launch {
            val cookies = AndroidWebCookies()
            val cookie = withContext(Dispatchers.IO) {
                cookies.read(MUSIC_ORIGIN)?.takeIf(AuthCookies::hasApiSid)?.also { runCatching { CookieManager.getInstance().flush() } }
            }
            if (cookie == null) return@launch failed()
            val raw = suspendCancellableCoroutine { done -> page.evaluateJavascript(PageSession.PROBE) { done.resume(it) } }
            val session = withContext(Dispatchers.Default) { PageSession.parse(raw, cookie) } ?: return@launch failed()
            checkSession(session)
        }
    }

    /** Hands [session] to the account manager; the answer comes back through [render], to whichever page is showing by then. */
    internal fun checkSession(session: CapturedSession) {
        check.start(graph.appScope, graph.accounts, session, mode)
    }

    private fun render(step: SignInCheck.Step) {
        when (step) {
            SignInCheck.Step.IDLE -> Unit
            SignInCheck.Step.CHECKING -> setBusy(true)
            SignInCheck.Step.ACCEPTED -> {
                setResult(RESULT_OK)
                finish()
            }
            SignInCheck.Step.REFUSED -> {
                check.acknowledge()
                failed()
            }
        }
    }

    private fun failed() {
        setBusy(false)
        findViewById<View>(R.id.sign_in_content).snack(R.string.sign_in_failed, Snackbar.LENGTH_LONG)
    }

    private fun setBusy(busy: Boolean) {
        use.setBusy(busy, getString(R.string.sign_in_busy))
        useButton.isEnabled = !busy && pageReady
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_PICKING, picking)
        openedUrl?.let { outState.putString(KEY_OPENED, it) }
        webView?.let { page -> outState.putBundle(KEY_PAGE, Bundle().also { page.saveState(it) }) }
    }

    override fun onDestroy() {
        webView?.let { page ->
            webView = null
            (page.parent as? ViewGroup)?.removeView(page)
            page.stopLoading()
            page.clearHistory()
            page.destroy()
        }
        super.onDestroy()
    }

    private fun applySystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    /**
     * The account manager's check of a captured session, kept by the page across recreation. It runs in the app's scope, never the
     * page's: a fold cancelling it mid-way would drop a good sign-in, or cut it short after the account was stored.
     */
    class SignInCheck : ViewModel() {
        enum class Step { IDLE, CHECKING, ACCEPTED, REFUSED }

        private val mutable = MutableStateFlow(Step.IDLE)
        val step: StateFlow<Step> = mutable.asStateFlow()

        fun start(scope: CoroutineScope, accounts: Accounts, session: CapturedSession, mode: WebSessionMode) {
            if (mutable.value == Step.CHECKING || mutable.value == Step.ACCEPTED) return
            mutable.value = Step.CHECKING
            scope.launch {
                val result = runCatching { accounts.onWebSession(session, mode) }.getOrElse { Result.failure(it) }
                mutable.value = if (result.isSuccess) Step.ACCEPTED else Step.REFUSED
            }
        }

        /** The refusal has been shown. */
        fun acknowledge() {
            mutable.compareAndSet(Step.REFUSED, Step.IDLE)
        }
    }

    /** Opens the page for a [WebSessionMode] and answers with the result code: OK, cancelled or [RESULT_UNAVAILABLE]. */
    class Open : ActivityResultContract<WebSessionMode, Int>() {
        override fun createIntent(context: Context, input: WebSessionMode): Intent = intent(context, input)

        override fun parseResult(resultCode: Int, intent: Intent?): Int = resultCode
    }

    companion object {
        /** [MODE_SIGN_IN] or [MODE_SWITCH_CHANNEL]. */
        const val EXTRA_MODE = "com.fahadali.onemusic.extra.SIGN_IN_MODE"
        const val MODE_SIGN_IN = "sign_in"
        const val MODE_SWITCH_CHANNEL = "switch_channel"

        /** The phone has no WebView to show the page with. */
        const val RESULT_UNAVAILABLE = Activity.RESULT_FIRST_USER

        private const val TAG = "OM/SignIn"
        private const val KEY_PAGE = "sign_in:page"
        private const val KEY_PICKING = "sign_in:picking"
        private const val KEY_OPENED = "sign_in:opened"
        private const val MUSIC_ORIGIN = "https://music.youtube.com"

        /** Tests put a stand-in for the web page here: the page's frame is shown around it and nothing is loaded. */
        @JvmStatic
        var pageForTests: ((Context) -> View)? = null

        fun intent(context: Context, mode: WebSessionMode): Intent = Intent(context, SignInActivity::class.java)
            .putExtra(EXTRA_MODE, if (mode == WebSessionMode.SWITCH_CHANNEL) MODE_SWITCH_CHANNEL else MODE_SIGN_IN)
    }
}
