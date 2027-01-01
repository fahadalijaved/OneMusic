package com.fahadali.onemusic.screens

import android.accounts.AccountManager
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.account.AccountPick
import com.fahadali.onemusic.ui.account.FakeAccounts
import com.fahadali.onemusic.ui.account.SignInActivity
import com.fahadali.onemusic.ui.onboarding.OnboardingActivity
import com.fahadali.onemusic.ui.settings.SettingsActivity
import org.junit.Assert.assertEquals
import org.robolectric.Shadows.shadowOf

/**
 * YouTube Music sign-in: the first run's third page, the sign-in page's frame (and the accounts step before it) and Settings >
 * Accounts, for every picture class.
 */
object AccountScreens {

    /** First run, page 3: nothing asked yet. */
    fun onboardingIdle() = onboarding("onboarding-sign-in") { _, _ -> }

    /** Page 3 without a network: Sign in greyed out and a line saying why. */
    fun onboardingOffline() = onboarding("onboarding-sign-in-offline", offline = true) { _, _ -> }

    /** Page 3 after a sign-in page that could not be shown: the line and Try again. */
    fun onboardingFailed() = onboarding("onboarding-sign-in-failed") { a, _ ->
        a.findViewById<Button>(R.id.onboarding_continue).performClick()
        val opened = shadowOf(a).nextStartedActivityForResult
        shadowOf(a).receiveResult(opened.intent, SignInActivity.RESULT_UNAVAILABLE, null)
    }

    /** Page 3 signed in: the account and Start. */
    fun onboardingDone() = onboarding("onboarding-sign-in-done") { _, accounts ->
        accounts.state.value = FakeAccounts.signedIn()
    }

    private fun onboarding(name: String, offline: Boolean = false, step: (OnboardingActivity, FakeAccounts) -> Unit) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare(onboarded = false, musicAccess = true)
        val accounts = FakeAccounts()
        Screens.app().graph.accounts = accounts
        ActivityScenario.launch<OnboardingActivity>(Intent(Screens.app(), OnboardingActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(300)
                repeat(2) {
                    // By the app's own clock, which a busy computer moves less than the time that passes: a tap too soon after a page came
                    // is not taken.
                    Screens.stepFrames(30)
                    a.findViewById<Button>(R.id.onboarding_continue).performClick()
                }
                Screens.settle(500)
                assertEquals(OnboardingActivity.SIGN_IN, a.page)
                if (offline) Screens.app().graph.runtime[NETWORK_STATE] = NetworkState.OFFLINE
                step(a, accounts)
                Screens.settle(800)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }

    /** The sign-in page's frame on YouTube Music, "Use this account" offered; the web page is a stand-in. */
    fun signInPage() {
        val name = "sign-in-page"
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        Screens.app().graph.accounts = FakeAccounts()
        SignInActivity.pageForTests = { context ->
            TextView(context).apply {
                text = "Web page"
                gravity = Gravity.CENTER
                setTextColor(Color.GRAY)
                setBackgroundColor(Color.rgb(0xE8, 0xE8, 0xE8))
            }
        }
        try {
            ActivityScenario.launch<SignInActivity>(SignInActivity.intent(Screens.app(), WebSessionMode.SIGN_IN)).use { sc ->
                sc.onActivity { a ->
                    Screens.systemBars(a)
                    Screens.settle(300)
                    a.pageFinished("https://music.youtube.com/")
                    Screens.settle(500)
                    println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                    Screens.shot(a, name)
                }
            }
        } finally {
            SignInActivity.pageForTests = null
        }
    }

    /** Signing in on a phone with Google accounts: the accounts step, before the page. */
    fun signInPick() {
        val name = "sign-in-pick"
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        shadowOf(AccountManager.get(Screens.app())).addAuthenticator(AccountPick.GOOGLE)
        Screens.app().graph.accounts = FakeAccounts()
        SignInActivity.pageForTests = { context -> View(context) }
        try {
            ActivityScenario.launch<SignInActivity>(SignInActivity.intent(Screens.app(), WebSessionMode.SIGN_IN)).use { sc ->
                sc.onActivity { a ->
                    Screens.systemBars(a)
                    Screens.settle(800)
                    assertEquals(true, a.picking)
                    println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                    Screens.shot(a, name)
                }
            }
        } finally {
            SignInActivity.pageForTests = null
        }
    }

    fun signedOut() = accountsPage("account-signed-out", AccountState.SignedOut)
    fun signedIn() = accountsPage("account-signed-in", FakeAccounts.signedIn())
    fun signedInOffline() = accountsPage("account-signed-in-offline", FakeAccounts.signedIn(), offline = true)
    fun expired() = accountsPage("account-expired", FakeAccounts.expired())

    /** The channel picker over the signed-in page. */
    fun channelPicker() = accountsPage("account-channel-picker", FakeAccounts.signedIn(profile = FakeAccounts.BAND)) { a ->
        val f = a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat
        f.findPreference<Preference>("channel")!!.performClick()
    }

    private fun accountsPage(name: String, state: AccountState, offline: Boolean = false, step: (SettingsActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        val graph = Screens.app().graph
        graph.accounts = FakeAccounts(state)
        graph.runtime[NETWORK_STATE] = if (offline) NetworkState.OFFLINE else NetworkState.UNMETERED
        ActivityScenario.launch<SettingsActivity>(Screens.opened(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.YOUTUBE_ACCOUNT))).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1200)
                step(a)
                Screens.settle(800)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a as Activity, name)
            }
        }
    }
}
