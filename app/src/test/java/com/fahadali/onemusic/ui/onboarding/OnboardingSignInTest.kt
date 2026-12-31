package com.fahadali.onemusic.ui.onboarding

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.account.FakeAccounts
import com.fahadali.onemusic.ui.account.SignInActivity
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The first run's YouTube Music page: three dots; Sign in opens the sign-in page and never signs in by itself; offline it is greyed
 * out with a line saying why, following the network live; a page that cannot be shown says so and offers Try again; signed in, the
 * account and Start; Not now and Skip open the app signed out.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class OnboardingSignInTest {

    private val accounts = FakeAccounts()

    /** The time a second tap on the button is taken for the first one's. */
    private fun pass() = shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))

    private fun onSignInPage(block: (OnboardingActivity) -> Unit) {
        Screens.prepare(onboarded = false, musicAccess = true)
        Screens.app().graph.accounts = accounts
        ActivityScenario.launch<OnboardingActivity>(Intent(Screens.app(), OnboardingActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                pass()
                a.next().performClick()
                pass()
                a.next().performClick()
                pass()
                Screens.settle(100)
                assertEquals(OnboardingActivity.SIGN_IN, a.page)
                block(a)
            }
        }
    }

    private fun OnboardingActivity.next() = findViewById<Button>(R.id.onboarding_continue)
    private fun OnboardingActivity.status() = findViewById<TextView>(R.id.onboarding_status)

    @Test
    fun signInOpensTheSignInPageAndNothingMore() = onSignInPage { a ->
        assertEquals(SignInStep.Idle, a.signInStep)
        assertEquals(a.getString(R.string.onboarding_sign_in), a.next().text.toString())
        assertTrue(a.next().isEnabled)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.onboarding_not_now).visibility)
        assertFalse("Not now says it here", a.findViewById<View>(R.id.onboarding_skip).isShown)
        a.next().performClick()
        Screens.settle(100)
        val opened = shadowOf(a).nextStartedActivityForResult
        assertEquals(SignInActivity::class.java.name, opened.intent.component?.className)
        assertEquals(SignInActivity.MODE_SIGN_IN, opened.intent.getStringExtra(SignInActivity.EXTRA_MODE))
        assertEquals(SignInStep.SigningIn, a.signInStep)
        assertFalse("waiting: the pill cannot be tapped again", a.next().isEnabled)
        assertTrue("nothing is taken by the first run itself", accounts.calls.none { it.startsWith("session") })

        // The sign-in page closed without an account: back to Sign in.
        shadowOf(a).receiveResult(opened.intent, Activity.RESULT_CANCELED, null)
        Screens.settle(100)
        assertEquals(SignInStep.Idle, a.signInStep)
        assertFalse(Screens.app().graph.device[DeviceKeys.ONBOARDING_DONE])
    }

    @Test
    fun offlineGreysOutSignInAndFollowsTheNetwork() = onSignInPage { a ->
        val runtime = Screens.app().graph.runtime
        runtime[NETWORK_STATE] = NetworkState.OFFLINE
        Screens.settle(100)
        assertEquals(SignInStep.Offline, a.signInStep)
        assertFalse(a.next().isEnabled)
        assertEquals(View.VISIBLE, a.status().visibility)
        assertEquals(a.getString(R.string.onboarding_offline), a.status().text.toString())
        assertEquals("Not now still works", View.VISIBLE, a.findViewById<View>(R.id.onboarding_not_now).visibility)
        runtime[NETWORK_STATE] = NetworkState.METERED
        Screens.settle(100)
        assertEquals(SignInStep.Idle, a.signInStep)
        assertTrue(a.next().isEnabled)
        assertEquals(View.GONE, a.status().visibility)
    }

    @Test
    fun aPageThatCannotBeShownOffersTryAgain() = onSignInPage { a ->
        a.next().performClick()
        val opened = shadowOf(a).nextStartedActivityForResult
        shadowOf(a).receiveResult(opened.intent, SignInActivity.RESULT_UNAVAILABLE, null)
        Screens.settle(100)
        assertEquals(SignInStep.Failed, a.signInStep)
        assertEquals(a.getString(R.string.onboarding_try_again), a.next().text.toString())
        assertEquals(a.getString(R.string.onboarding_sign_in_failed), a.findViewById<TextView>(R.id.onboarding_error_text).text.toString())
        assertTrue("an error row under the pill", a.findViewById<View>(R.id.onboarding_error).isShown)
        assertFalse("not the hint above it", a.status().isShown)
        a.next().performClick()
        assertEquals(SignInActivity::class.java.name, shadowOf(a).nextStartedActivityForResult.intent.component?.className)
    }

    @Test
    fun signedInShowsTheAccountAndStartOpensTheApp() = onSignInPage { a ->
        a.next().performClick()
        val opened = shadowOf(a).nextStartedActivityForResult
        accounts.state.value = FakeAccounts.signedIn()
        shadowOf(a).receiveResult(opened.intent, Activity.RESULT_OK, null)
        Screens.settle(100)
        val step = a.signInStep as SignInStep.Done
        assertEquals("Alex Rivera", step.name)
        assertEquals(View.VISIBLE, a.findViewById<View>(R.id.sign_in_account).visibility)
        assertEquals("Alex Rivera", a.findViewById<TextView>(R.id.sign_in_account_name).text.toString())
        assertEquals(a.getString(R.string.onboarding_start), a.next().text.toString())
        assertEquals(View.GONE, a.findViewById<View>(R.id.onboarding_not_now).visibility)
        assertEquals(View.GONE, a.findViewById<View>(R.id.onboarding_skip).visibility)
        a.next().performClick()
        assertTrue(Screens.app().graph.device[DeviceKeys.ONBOARDING_DONE])
        assertEquals(MainActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
    }

    @Test
    fun notNowOpensTheAppSignedOut() = onSignInPage { a ->
        a.findViewById<Button>(R.id.onboarding_not_now).performClick()
        assertTrue(Screens.app().graph.device[DeviceKeys.ONBOARDING_DONE])
        assertTrue(a.isFinishing)
        assertTrue(accounts.calls.isEmpty())
    }

    @Test
    fun backGoesToPermissions() = onSignInPage { a ->
        a.onBackPressedDispatcher.onBackPressed()
        Screens.settle(200)
        assertEquals(OnboardingActivity.PERMISSIONS, a.page)
        assertEquals(View.GONE, a.findViewById<View>(R.id.onboarding_not_now).visibility)
        assertEquals(a.getString(R.string.onboarding_continue), a.next().text.toString())
    }
}
