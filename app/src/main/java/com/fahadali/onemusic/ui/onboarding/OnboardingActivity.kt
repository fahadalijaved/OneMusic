package com.fahadali.onemusic.ui.onboarding

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.network
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.account.AccountAvatar
import com.fahadali.onemusic.ui.account.SignInActivity
import com.fahadali.onemusic.ui.common.BusyButton
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.permissions.Access
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.settings.LicenceTextFragment
import com.fahadali.onemusic.ui.settings.OpenSourceLibraries
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shell.MainActivity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.R as OuiR

/**
 * The first run, laid out as One UI 9.5's music app lays its own out ([FirstRunSizes]): Welcome (the app's name, what it is for, a line
 * about the licence), then Permissions (Music and audio, Notifications: both optional), then YouTube Music (signing in, which can
 * wait), one main button under all three. The next page is simply there; only the back gesture moves one.
 *
 * - Continue on Permissions asks Android for the music permission: the tap is the user's own action. Whatever the answer, the YouTube
 *   Music page follows: without the permission the local tabs say so and offer to ask again.
 * - Notifications are asked for only by their own Allow button, never by Continue.
 * - YouTube Music: Sign in opens the sign-in page ([SignInActivity]); signed in, the page shows the account and the pill is Start.
 *   Offline, Sign in is greyed out with a line saying why, following the network live. Not now and Skip open the app signed out.
 * - Back goes back a page (with the predictive back gesture's preview); Back on Welcome leaves, and the first run shows again next
 *   time. The open page and where signing in is survive rotation, folding and unfolding.
 * - Done is stored ([DeviceKeys.ONBOARDING_DONE]); [MainActivity] sends every launch here until then. The first run is the only time
 *   the YouTube Music page is shown; later, Settings > Accounts signs in.
 */
class OnboardingActivity : AppCompatActivity() {

    private val device get() = graph.device

    private lateinit var welcome: View
    private lateinit var permissions: View
    private lateinit var signIn: View
    private lateinit var next: Button
    private lateinit var nextBusy: BusyButton
    private lateinit var notNow: Button
    private lateinit var skip: Button
    private lateinit var status: TextView
    private lateinit var error: View
    private lateinit var errorText: TextView
    private lateinit var musicRow: PermissionRowView
    private lateinit var notificationsRow: PermissionRowView

    /** The page shown: [WELCOME], [PERMISSIONS] or [SIGN_IN]. */
    var page = WELCOME
        private set

    /** Where signing in is on the YouTube Music page. */
    private var phase = SignInPhase.IDLE

    /** What the YouTube Music page shows now. */
    var signInStep: SignInStep = SignInStep.Idle
        private set

    private val openSignIn = registerForActivityResult(SignInActivity.Open()) { result ->
        // Signed in: the account state says so. Closed: as before. No page on this phone: said on the page.
        phase = if (result == SignInActivity.RESULT_UNAVAILABLE) SignInPhase.FAILED else SignInPhase.IDLE
        render()
    }

    /** Android's prompt for the music permission is up (asked by Continue): Continue waits for the answer. */
    private var askingMusic = false

    /** When the page shown came: a quick second tap on Continue cannot ask for a permission on a page not yet seen. */
    private var shownAt = 0L

    private val askMusic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        askingMusic = false
        Permissions.afterAnswer(this, device, Permissions.musicPermission, DeviceKeys.MUSIC_ACCESS, granted)
        showPage(SIGN_IN)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Permissions.afterAnswer(this, device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS, granted)
        showPermissionStates()
    }

    private val backAPage = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = showPage(page - 1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // enableEdgeToEdge() leaves the navigation bar contrast scrim on (3-button navigation, API 29+); One UI apps draw without it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        setContentView(R.layout.activity_onboarding)
        applySystemBarAppearance()
        page = savedInstanceState?.getInt(KEY_PAGE, WELCOME) ?: WELCOME
        askingMusic = savedInstanceState?.getBoolean(KEY_ASKING) ?: false
        phase = savedInstanceState?.getString(KEY_PHASE)?.let { name -> SignInPhase.entries.firstOrNull { it.name == name } } ?: SignInPhase.IDLE

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.onboarding_root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        welcome = findViewById(R.id.onboarding_welcome)
        permissions = findViewById(R.id.onboarding_permissions)
        signIn = findViewById(R.id.onboarding_sign_in)
        ViewCompat.setAccessibilityPaneTitle(welcome, getString(R.string.onboarding_welcome_pane))
        ViewCompat.setAccessibilityPaneTitle(permissions, getString(R.string.permissions_title))
        ViewCompat.setAccessibilityPaneTitle(signIn, getString(R.string.onboarding_sign_in_title))
        setupWelcome()
        setupPermissions()
        setupSignIn()

        next = findViewById(R.id.onboarding_continue)
        next.setOnClickListener { onContinue() }
        nextBusy = BusyButton(next, findViewById(R.id.onboarding_continue_busy))
        notNow = findViewById(R.id.onboarding_not_now)
        notNow.setOnClickListener { finishOnboarding() }
        skip = findViewById(R.id.onboarding_skip)
        skip.setOnClickListener { finishOnboarding() }
        status = findViewById(R.id.onboarding_status)
        error = findViewById(R.id.onboarding_error)
        errorText = findViewById(R.id.onboarding_error_text)

        onBackPressedDispatcher.addCallback(this, backAPage)
        place()
        showPage(page)
        followSignIn()
    }

    /** The YouTube Music page follows the network and the account as they change. */
    private fun followSignIn() {
        val graph = graph
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(graph.runtime.network, graph.accounts.state) { network, account -> network to account }
                    .collect { (network, account) ->
                        latestNetwork = network
                        latestAccount = account
                        render()
                    }
            }
        }
    }

    private var latestNetwork = NetworkState.UNMETERED
    private var latestAccount: AccountState = AccountState.Restoring

    override fun onResume() {
        super.onResume()
        // Back from Android's settings or prompt: the rows show what is allowed now.
        showPermissionStates()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PAGE, page)
        outState.putBoolean(KEY_ASKING, askingMusic)
        outState.putString(KEY_PHASE, phase.name)
    }

    private fun setupWelcome() {
        feature(R.id.welcome_feature_stream, R.string.onboarding_feature_stream_title, R.string.onboarding_feature_stream_text)
        feature(R.id.welcome_feature_files, R.string.onboarding_feature_files_title, R.string.onboarding_feature_files_text)
        feature(R.id.welcome_feature_lyrics, R.string.onboarding_feature_lyrics_title, R.string.onboarding_feature_lyrics_text)
        feature(R.id.welcome_feature_design, R.string.onboarding_feature_design_title, R.string.onboarding_feature_design_text)

        // The notice, then its link to the app's licence (GPL-3.0), in the text colour, bold and underlined.
        val link = getString(R.string.onboarding_notice_link)
        val text = SpannableStringBuilder(getString(R.string.onboarding_notice)).append(' ')
        val start = text.length
        text.append(link)
        text.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) = openLicence()
            override fun updateDrawState(ds: TextPaint) {
                ds.color = getColor(R.color.text_explains)
                ds.isUnderlineText = true
                ds.isFakeBoldText = true
            }
        }, start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        findViewById<TextView>(R.id.welcome_notice).apply {
            this.text = text
            movementMethod = LinkMovementMethod.getInstance()
            highlightColor = 0
        }
    }

    private fun feature(id: Int, @StringRes title: Int, @StringRes text: Int) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.feature_title).setText(title)
        row.findViewById<TextView>(R.id.feature_text).setText(text)
    }

    private fun setupPermissions() {
        val music = getString(Permissions.musicPermissionName)
        musicRow = findViewById(R.id.permission_music)
        musicRow.bind(OuiR.drawable.ic_oui_audio_outline, music, getString(R.string.permission_music_use))
        notificationsRow = findViewById(R.id.permission_notifications)
        notificationsRow.bind(
            OuiR.drawable.ic_oui_notification_outline,
            getString(R.string.permission_notifications),
            getString(R.string.permission_notifications_use),
        )
        // Before Android 13 notifications are not a permission.
        notificationsRow.isVisible = Permissions.notificationsAreAPermission
    }

    private fun setupSignIn() {
        feature(R.id.sign_in_benefit_play, R.string.onboarding_sign_in_play)
        feature(R.id.sign_in_benefit_likes, R.string.onboarding_sign_in_likes)
        feature(R.id.sign_in_benefit_channels, R.string.onboarding_sign_in_channels)
    }

    /** A one-line benefit: its title, without the grey line. */
    private fun feature(id: Int, @StringRes title: Int) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.feature_title).setText(title)
        row.findViewById<TextView>(R.id.feature_text).visibility = View.GONE
    }

    /** The pill, the line above it, Not now, Skip and the account, for the page shown and where signing in is. */
    private fun render() {
        if (!::next.isInitialized) return
        val step = SignInStep.of(latestNetwork, latestAccount, phase)
        signInStep = step
        val onSignIn = page == SIGN_IN
        val done = step is SignInStep.Done
        // Not now says it; the bar's Skip was the same thing twice.
        skip.isVisible = false
        notNow.isVisible = onSignIn && !done
        // Offline is a hint above the pill; a failure is an error row under it (the pill then reads Try again).
        val hint = if (onSignIn && step == SignInStep.Offline) getString(R.string.onboarding_offline) else null
        status.text = hint
        status.isVisible = hint != null
        val failed = onSignIn && step == SignInStep.Failed
        // Set only while shown, so each failure is a change the live region announces.
        errorText.text = if (failed) getString(R.string.onboarding_sign_in_failed) else null
        error.isVisible = failed
        nextBusy.setText(
            getString(
                when {
                    !onSignIn -> R.string.onboarding_continue
                    done -> R.string.onboarding_start
                    step == SignInStep.Failed -> R.string.onboarding_try_again
                    else -> R.string.onboarding_sign_in
                },
            ),
        )
        nextBusy.setBusy(onSignIn && step == SignInStep.SigningIn, getString(R.string.sign_in_busy))
        next.isEnabled = !onSignIn || (step != SignInStep.Offline && step != SignInStep.SigningIn)
        val account = signIn.findViewById<View>(R.id.sign_in_account)
        signIn.findViewById<View>(R.id.sign_in_note).isVisible = !done
        account.isVisible = done
        if (step is SignInStep.Done) {
            signIn.findViewById<TextView>(R.id.sign_in_account_name).text = step.name
            account.contentDescription = step.name + ", " + getString(R.string.onboarding_signed_in)
            AccountAvatar.show(signIn.findViewById(R.id.sign_in_account_avatar), step.avatar)
        }
    }

    /** The rows' states, as Android has them now. */
    private fun showPermissionStates() {
        if (!::musicRow.isInitialized) return
        val music = Permissions.music(this, device)
        musicRow.show(music, askWithButton = false) { access ->
            if (access == Access.OPEN_SETTINGS) Permissions.openAppSettings(this)
        }
        notificationsRow.show(Permissions.notifications(this, device), askWithButton = true, ::onNotificationsAction)
        // Continue asks for the music permission only while it is not allowed: then the caption says so, else only how to change it.
        val change = getString(R.string.permissions_caption_change)
        findViewById<TextView>(R.id.permissions_caption).text =
            if (music == Access.ALLOWED) change
            else getString(R.string.permissions_caption_ask, getString(Permissions.musicPermissionName)) + " " + change
    }

    private fun onNotificationsAction(access: Access) {
        when (access) {
            Access.ALLOWED -> showPermissionStates()
            Access.ASK -> {
                Permissions.beforeAsking(this, device, Manifest.permission.POST_NOTIFICATIONS, DeviceKeys.NOTIFICATIONS)
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Access.OPEN_SETTINGS -> Permissions.openNotificationSettings(this)
        }
    }

    private fun onContinue() {
        if (SystemClock.uptimeMillis() - shownAt < ViewConfiguration.getDoubleTapTimeout()) return
        if (page == WELCOME) {
            showPage(PERMISSIONS)
            return
        }
        if (page == SIGN_IN) {
            when (signInStep) {
                is SignInStep.Done -> finishOnboarding()
                SignInStep.Idle, SignInStep.Failed -> {
                    phase = SignInPhase.SIGNING_IN
                    render()
                    openSignIn.launch(WebSessionMode.SIGN_IN)
                }
                SignInStep.Offline, SignInStep.SigningIn -> Unit
            }
            return
        }
        if (askingMusic) return
        // Android's prompt, when it can still be shown; refused for good or already allowed: on to YouTube Music.
        if (Permissions.music(this, device) == Access.ASK) {
            askingMusic = true
            Permissions.beforeAsking(this, device, Permissions.musicPermission, DeviceKeys.MUSIC_ACCESS)
            askMusic.launch(Permissions.musicPermission)
        } else {
            showPage(SIGN_IN)
        }
    }

    private fun finishOnboarding() {
        if (isFinishing) return
        device[DeviceKeys.ONBOARDING_DONE] = true
        startActivity(Intent(this, MainActivity::class.java).putExtras(intent))
        finish()
    }

    private fun openLicence() = SettingsActivity.open(this, SettingsActivity.Page.LICENCE_TEXT) {
        putExtra(SettingsActivity.EXTRA_TITLE, getString(R.string.about_licence_name))
        putExtra(LicenceTextFragment.EXTRA_TEXT, OpenSourceLibraries.GPL_TEXT)
    }

    /** Every part where One UI has it on this screen. */
    private fun place() {
        val at = FirstRunSizes.of(resources.configuration)
        for (title in listOf(R.id.welcome_title, R.id.permissions_title, R.id.sign_in_title)) {
            findViewById<View>(title).setPadding(px(FirstRunSizes.TITLE_SIDE), px(at.titleTop), px(FirstRunSizes.TITLE_SIDE), px(at.titleBottom))
        }
        findViewById<View>(R.id.welcome_column).updatePadding(left = px(at.welcomeSide), right = px(at.welcomeSide))
        for (list in listOf(R.id.welcome_features, R.id.sign_in_list)) findViewById<ViewGroup>(list).run {
            updatePadding(left = px(at.featureSide), right = px(at.featureSide))
            children.filter { it.findViewById<View>(R.id.feature_title) != null }.forEach { it.updatePadding(bottom = px(at.featureGap)) }
        }
        findViewById<View>(R.id.welcome_notice_row).updatePadding(left = px(at.noticeSide), right = px(at.noticeSide))
        findViewById<View>(R.id.permissions_list).updatePadding(left = px(at.permissionSide), right = px(at.permissionSide))
        findViewById<View>(R.id.permissions_heading).updatePadding(bottom = px(at.headingBottom))
        findViewById<View>(R.id.permissions_caption).updatePadding(top = px(at.closingTop))
        findViewById<View>(R.id.onboarding_actions).updatePadding(bottom = px(at.buttonBottom))
        for (button in listOf(R.id.onboarding_continue_box, R.id.onboarding_not_now)) {
            findViewById<View>(button).updateLayoutParams { width = px(at.buttonWidth) }
        }
    }

    /** Shows [to]: the next page, or the one before, is simply there. */
    private fun showPage(to: Int) {
        if (to != page) shownAt = SystemClock.uptimeMillis()
        page = to
        backAPage.isEnabled = to > WELCOME
        render()
        val shown = pageView(to)
        for (one in listOf(welcome, permissions, signIn)) {
            one.animate().cancel()
            reset(one)
            one.isVisible = one === shown
        }
    }

    private fun pageView(index: Int): View = when (index) {
        WELCOME -> welcome
        PERMISSIONS -> permissions
        else -> signIn
    }

    private fun reset(v: View) {
        v.alpha = 1f
        v.translationX = 0f
        v.scaleX = 1f
        v.scaleY = 1f
    }

    /** Dark system bar icons on the light page, light ones in night mode. */
    private fun applySystemBarAppearance() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun px(dp: Int) = dp(dp.toFloat()).roundToInt()

    companion object {
        const val WELCOME = 0
        const val PERMISSIONS = 1
        const val SIGN_IN = 2

        private const val KEY_PAGE = "onboarding:page"
        private const val KEY_ASKING = "onboarding:askingMusic"
        private const val KEY_PHASE = "onboarding:signIn"

    }
}
