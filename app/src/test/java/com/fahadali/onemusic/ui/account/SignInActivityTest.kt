package com.fahadali.onemusic.ui.account

import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.CapturedSession
import com.fahadali.onemusic.engine.account.WebSessionMode
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.graph
import dev.oneuiproject.oneui.layout.ToolbarLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The sign-in page's frame (the web page itself is a stand-in here): "Use this account" waits until a page has finished loading
 * YouTube Music, never takes anything by itself, and the bar shows the page's address. The extras say which mode it opens in.
 * On a phone with Google accounts, signing in starts with the accounts step: the system's chooser, or the page as before.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SignInActivityTest {

    private val accounts = FakeAccounts()

    @Before
    fun standIn() {
        SignInActivity.pageForTests = { context: Context -> View(context) }
    }

    @After
    fun noStandIn() {
        SignInActivity.pageForTests = null
    }

    private fun open(mode: WebSessionMode, googleAccounts: Boolean = false, block: (SignInActivity) -> Unit) {
        Screens.prepare()
        if (googleAccounts) shadowOf(AccountManager.get(Screens.app())).addAuthenticator(AccountPick.GOOGLE)
        Screens.app().graph.accounts = accounts
        ActivityScenario.launch<SignInActivity>(SignInActivity.intent(Screens.app(), mode)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                block(a)
            }
        }
    }

    private fun SignInActivity.use() = findViewById<Button>(R.id.sign_in_use)

    @Test
    fun theButtonWaitsForYouTubeMusic() = open(WebSessionMode.SIGN_IN) { a ->
        assertFalse(a.use().isEnabled)
        a.pageFinished("https://accounts.google.com/v3/signin/identifier?continue=x")
        assertFalse("still on Google's sign-in", a.use().isEnabled)
        assertEquals("accounts.google.com", a.findViewById<ToolbarLayout>(R.id.sign_in_frame).collapsedSubtitle?.toString())
        a.pageFinished("https://music.youtube.com/")
        assertTrue(a.pageReady)
        assertTrue(a.use().isEnabled)
        assertEquals("music.youtube.com", a.findViewById<ToolbarLayout>(R.id.sign_in_frame).collapsedSubtitle?.toString())
        Screens.settle(200)
        assertTrue("reaching YouTube Music takes nothing by itself", accounts.calls.none { it.startsWith("session") })
        assertFalse(a.isFinishing)
        a.pageFinished("https://accounts.google.com/AccountChooser")
        assertFalse("a page away from YouTube Music takes the offer back", a.use().isEnabled)
    }

    /** The check of a captured session outlives the page: a fold mid-check neither cancels it nor loses its answer. */
    @Test
    fun aCheckFinishesAcrossAFold() {
        Screens.prepare()
        val gate = kotlinx.coroutines.CompletableDeferred<Result<Unit>>()
        val slow = object : com.fahadali.onemusic.engine.account.Accounts by accounts {
            override suspend fun onWebSession(session: CapturedSession, mode: WebSessionMode): Result<Unit> = gate.await()
        }
        Screens.app().graph.accounts = slow
        ActivityScenario.launchActivityForResult<SignInActivity>(SignInActivity.intent(Screens.app(), WebSessionMode.SIGN_IN)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(100)
                a.checkSession(CapturedSession("SAPISID=x", null, "sync", "0", "visitor", "1.0", loggedIn = true))
                Screens.settle(100)
                assertFalse("busy while it is checked", a.use().isEnabled)
            }
            sc.recreate()
            gate.complete(Result.success(Unit))
            val deadline = System.nanoTime() + 20_000_000_000L
            var finishing = false
            while (!finishing && System.nanoTime() < deadline) {
                Screens.settle(50)
                sc.onActivity { a -> finishing = a.isFinishing }
            }
            assertTrue("the page after the fold closes with the answer", finishing)
            assertEquals(android.app.Activity.RESULT_OK, sc.result.resultCode)
        }
    }

    @Test
    fun theModeComesFromTheExtras() {
        val signIn = SignInActivity.intent(Screens.app(), WebSessionMode.SIGN_IN)
        assertEquals("sign_in", signIn.getStringExtra(SignInActivity.EXTRA_MODE))
        val channel = SignInActivity.intent(Screens.app(), WebSessionMode.SWITCH_CHANNEL)
        assertEquals("switch_channel", channel.getStringExtra(SignInActivity.EXTRA_MODE))
        assertEquals("com.fahadali.onemusic.extra.SIGN_IN_MODE", SignInActivity.EXTRA_MODE)
    }

    @Test
    fun backWithoutAPageToGoBackToCloses() = open(WebSessionMode.SWITCH_CHANNEL) { a ->
        assertEquals(a.getString(R.string.sign_in_title), a.findViewById<ToolbarLayout>(R.id.sign_in_frame).collapsedTitle?.toString())
        a.onBackPressedDispatcher.onBackPressed()
        assertTrue(a.isFinishing)
    }

    private fun SignInActivity.shown(id: Int) = findViewById<View>(id).visibility == View.VISIBLE

    /** Taps "Choose an account" and answers for the chooser with [code] and, when given, an account of [type] named [name]. */
    private fun SignInActivity.answerChooser(code: Int, name: String? = null, type: String = AccountPick.GOOGLE) {
        findViewById<Button>(R.id.sign_in_pick_choose).performClick()
        val started = shadowOf(this).nextStartedActivityForResult
        assertEquals("android.accounts.ChooseTypeAndAccountActivity", started.intent.component?.className)
        assertEquals(listOf(AccountPick.GOOGLE), started.intent.getStringArrayExtra("allowableAccountTypes")?.toList())
        val data = name?.let {
            Intent().putExtra(AccountManager.KEY_ACCOUNT_NAME, it).putExtra(AccountManager.KEY_ACCOUNT_TYPE, type)
        }
        shadowOf(this).receiveResult(started.intent, code, data)
        Screens.settle(100)
    }

    @Test
    fun withGoogleAccountsSigningInStartsWithTheAccountsStep() = open(WebSessionMode.SIGN_IN, googleAccounts = true) { a ->
        assertTrue(a.picking)
        assertTrue(a.shown(R.id.sign_in_pick))
        assertTrue(a.shown(R.id.sign_in_pick_choose))
        assertTrue(a.shown(R.id.sign_in_pick_other))
        assertFalse("no Use this account yet", a.shown(R.id.sign_in_use_row))
        assertFalse(a.shown(R.id.sign_in_page))
        assertNull("nothing opened yet", a.openedUrl)
        assertTrue("the jar is left alone until then", accounts.calls.isEmpty())
    }

    @Test
    fun aChosenAccountOpensThePageAtIt() = open(WebSessionMode.SIGN_IN, googleAccounts = true) { a ->
        a.answerChooser(Activity.RESULT_OK, "someone@example.com")
        assertFalse(a.picking)
        assertEquals(AccountPick.signInUrl("someone@example.com"), a.openedUrl)
        assertTrue(a.shown(R.id.sign_in_page))
        assertTrue(a.shown(R.id.sign_in_use_row))
        assertFalse(a.shown(R.id.sign_in_pick))
        assertFalse(a.shown(R.id.sign_in_pick_choose))
        assertEquals("accounts.google.com", a.findViewById<ToolbarLayout>(R.id.sign_in_frame).collapsedSubtitle?.toString())
    }

    @Test
    fun aCancelledChooserOpensThePageAsBefore() = open(WebSessionMode.SIGN_IN, googleAccounts = true) { a ->
        a.answerChooser(Activity.RESULT_CANCELED)
        assertFalse(a.picking)
        assertEquals(AccountPick.LOGIN_URL, a.openedUrl)
        assertTrue(a.shown(R.id.sign_in_use_row))
    }

    @Test
    fun anotherTypeOfAccountOpensThePageAsBefore() = open(WebSessionMode.SIGN_IN, googleAccounts = true) { a ->
        a.answerChooser(Activity.RESULT_OK, "someone@example.com", type = "com.example")
        assertEquals(AccountPick.LOGIN_URL, a.openedUrl)
    }

    @Test
    fun useAnotherAccountOpensThePageAsBefore() = open(WebSessionMode.SIGN_IN, googleAccounts = true) { a ->
        a.findViewById<Button>(R.id.sign_in_pick_other).performClick()
        assertFalse(a.picking)
        assertEquals(AccountPick.LOGIN_URL, a.openedUrl)
        assertNull("no chooser", shadowOf(a).nextStartedActivity)
    }

    @Test
    fun withoutGoogleAccountsThePageOpensAsBefore() = open(WebSessionMode.SIGN_IN) { a ->
        assertFalse(a.picking)
        assertFalse(a.shown(R.id.sign_in_pick))
        assertEquals(AccountPick.LOGIN_URL, a.openedUrl)
    }

    @Test
    fun choosingAChannelNeverAsksForAnAccount() = open(WebSessionMode.SWITCH_CHANNEL, googleAccounts = true) { a ->
        assertFalse(a.picking)
        assertEquals("https://music.youtube.com/", a.openedUrl)
    }

    /** Folded while the accounts step shows: it is still there afterwards, and nothing was opened. */
    @Test
    fun theAccountsStepOutlivesAFold() {
        Screens.prepare()
        shadowOf(AccountManager.get(Screens.app())).addAuthenticator(AccountPick.GOOGLE)
        Screens.app().graph.accounts = accounts
        ActivityScenario.launch<SignInActivity>(SignInActivity.intent(Screens.app(), WebSessionMode.SIGN_IN)).use { sc ->
            sc.onActivity { a -> assertTrue(a.picking) }
            sc.recreate()
            sc.onActivity { a ->
                Screens.settle(100)
                assertTrue(a.picking)
                assertTrue(a.shown(R.id.sign_in_pick_choose))
                assertNull(a.openedUrl)
            }
        }
    }
}
