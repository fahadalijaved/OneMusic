package com.fahadali.onemusic.ui.account

import org.junit.Assert.assertNotEquals
import com.fahadali.onemusic.ui.common.ThemeColors
import android.graphics.Canvas
import android.graphics.Bitmap
import android.content.DialogInterface
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.TwoStatePreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.account.AccountState
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * Settings > Accounts > YouTube Music in each account state: the rows offered, what they open, the offline greying, the switch
 * spinner, the confirmed sign-out, and the Accounts row on the main settings page.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class YouTubeAccountPageTest {

    private fun page(state: AccountState, offline: Boolean = false, block: (SettingsActivity, PreferenceFragmentCompat, FakeAccounts) -> Unit) {
        Screens.prepare()
        val accounts = FakeAccounts(state)
        val graph = Screens.app().graph
        graph.accounts = accounts
        graph.runtime[NETWORK_STATE] = if (offline) NetworkState.OFFLINE else NetworkState.UNMETERED
        val intent = SettingsActivity.intent(Screens.app(), SettingsActivity.Page.YOUTUBE_ACCOUNT)
        ActivityScenario.launch<SettingsActivity>(intent).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                val fragment = a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat
                block(a, fragment, accounts)
            }
        }
    }

    private fun PreferenceFragmentCompat.row(key: String): Preference? = findPreference(key)

    @Test
    fun signedOutOffersSignIn() = page(AccountState.SignedOut) { a, f, accounts ->
        val signIn = f.row("sign_in")!!
        assertTrue(signIn.isEnabled)
        assertNotNull(f.row("signed_out_footer"))
        assertNull(f.row("sign_out"))
        signIn.performClick()
        val opened = shadowOf(a).nextStartedActivity
        assertEquals(SignInActivity::class.java.name, opened.component?.className)
        assertEquals(SignInActivity.MODE_SIGN_IN, opened.getStringExtra(SignInActivity.EXTRA_MODE))
        assertTrue(accounts.calls.isEmpty())
    }

    @Test
    fun signedInShowsTheAccountAndItsChoices() = page(FakeAccounts.signedIn()) { _, f, _ ->
        assertEquals("Alex Rivera", f.row("account_header")!!.title.toString())
        assertEquals("alex.rivera@example.com", f.row("account_header")!!.summary.toString())
        assertEquals("Alex Rivera", f.row("channel")!!.summary.toString())
        assertNotNull(f.row("add_account"))
        assertNotNull("two logins: Switch account", f.row("switch_account"))
        val settings = Screens.app().graph.settings
        val premium = f.row("premium") as TwoStatePreference
        val plays = f.row("send_plays") as TwoStatePreference
        assertFalse("Premium is asked, not detected", premium.isChecked)
        assertTrue("plays go to the account's history by default", plays.isChecked)
        premium.performClick()
        assertTrue(settings[Keys.PREMIUM_AUDIO])
        plays.performClick()
        assertFalse(settings[Keys.SEND_PLAYS_TO_ACCOUNT])
        assertNotNull(f.row("sign_out"))
    }

    /** The account is known only a moment after the page opens: its card came with square corners then. */
    @Test
    fun theFirstCardIsRoundedWhenItsRowsComeLater() = page(AccountState.Restoring) { _, f, accounts ->
        accounts.state.value = FakeAccounts.signedIn()
        Screens.settle(800)
        val list = f.listView
        val card = list.findViewHolderForAdapterPosition(0)!!.itemView
        val picture = Bitmap.createBitmap(list.width, list.height, Bitmap.Config.ARGB_8888)
        list.draw(Canvas(picture))
        val page = ThemeColors.attr(f.requireContext(), androidx.appcompat.R.attr.roundedCornerColor)
        val inside = picture.getPixel(card.left + card.width / 2, card.top + 4)
        assertNotEquals("the card has a colour of its own", page, inside)
        for (x in listOf(card.left + 2, card.right - 3)) assertEquals("a corner at $x", page, picture.getPixel(x, card.top + 2))
    }

    @Test
    fun oneLoginHasNoSwitchAccount() = page(FakeAccounts.signedIn(accounts = listOf(FakeAccounts.ALEX))) { _, f, _ ->
        assertNull(f.row("switch_account"))
        assertNotNull(f.row("channel"))
    }

    @Test
    fun offlineGreysOutWhatNeedsYouTube() = page(FakeAccounts.signedIn(), offline = true) { _, f, _ ->
        val needs = f.getString(R.string.account_needs_network)
        for (key in listOf("channel", "add_account", "switch_account")) {
            val row = f.row(key)!!
            assertFalse(key, row.isEnabled)
            assertEquals(key, needs, row.summary.toString())
        }
        assertTrue("sign out works offline", f.row("sign_out")!!.isEnabled)
        assertTrue(f.row("premium")!!.isEnabled)
        Screens.app().graph.runtime[NETWORK_STATE] = NetworkState.METERED
        Screens.settle(200)
        assertTrue("back online", f.row("channel")!!.isEnabled)
        assertEquals("Alex Rivera", f.row("channel")!!.summary.toString())
    }

    @Test
    fun expiredOffersSignInAgain() = page(FakeAccounts.expired()) { _, f, _ ->
        assertEquals(f.getString(R.string.account_expired), f.row("account_header")!!.summary.toString())
        assertNotNull(f.row("sign_in_again"))
        assertNull(f.row("channel"))
    }

    @Test
    fun aSwitchShowsItsSpinnerInTheRow() = page(FakeAccounts.signedIn()) { _, f, accounts ->
        fun spinner(): Int {
            val list = f.listView
            val position = (0 until list.adapter!!.itemCount).first { list.findViewHolderForAdapterPosition(it)?.let { h ->
                (h.itemView.findViewById<android.widget.TextView>(android.R.id.title))?.text == f.getString(R.string.account_channel)
            } == true }
            return list.findViewHolderForAdapterPosition(position)!!.itemView.findViewById<View>(android.R.id.widget_frame).visibility
        }
        assertEquals(View.GONE, spinner())
        accounts.busy.value = true
        Screens.settle(200)
        assertEquals(View.VISIBLE, spinner())
        accounts.busy.value = false
        Screens.settle(200)
        assertEquals(View.GONE, spinner())
    }

    @Test
    fun signOutIsConfirmed() = page(FakeAccounts.signedIn(accounts = listOf(FakeAccounts.ALEX))) { _, f, accounts ->
        f.row("sign_out")!!.performClick()
        Screens.settle(100)
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue("nothing before the answer", accounts.calls.isEmpty())
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        Screens.settle(300)
        assertEquals(listOf("signOut"), accounts.calls)
        Screens.settle(200)
        assertNotNull("signed out: the page offers Sign in", f.row("sign_in"))
    }

    @Test
    fun theChannelPickerListsTheChannelsAndManageChannels() = page(FakeAccounts.signedIn()) { _, f, accounts ->
        f.row("channel")!!.performClick()
        Screens.settle(300)
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val list = dialog.listView
        assertEquals("three channels and Manage channels", 4, list.adapter.count)
        shadowOf(list).performItemClick(1)
        Screens.settle(300)
        assertTrue(accounts.calls.contains("profile:p-2"))
    }

    @Test
    fun manageChannelsOpensYouTubeMusicAsTheAccount() = page(FakeAccounts.signedIn()) { a, f, _ ->
        f.row("channel")!!.performClick()
        Screens.settle(300)
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        shadowOf(dialog.listView).performItemClick(3)
        Screens.settle(200)
        val opened = shadowOf(a).nextStartedActivity
        assertEquals(SignInActivity::class.java.name, opened.component?.className)
        assertEquals(SignInActivity.MODE_SWITCH_CHANNEL, opened.getStringExtra(SignInActivity.EXTRA_MODE))
    }

    @Test
    fun theSettingsRowSaysWhoIsSignedIn() {
        Screens.prepare()
        val accounts = FakeAccounts(FakeAccounts.signedIn(profile = FakeAccounts.BAND))
        Screens.app().graph.accounts = accounts
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.SETTINGS)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                val f = a.supportFragmentManager.findFragmentById(R.id.settings_page) as PreferenceFragmentCompat
                val row = f.findPreference<Preference>("account_youtube")!!
                assertEquals("Night Owls Band", row.summary.toString())
                accounts.state.value = AccountState.SignedOut
                Screens.settle(200)
                assertEquals(a.getString(R.string.account_not_signed_in), row.summary.toString())
                row.performClick()
                assertEquals(SettingsActivity.Page.YOUTUBE_ACCOUNT.name, shadowOf(a).nextStartedActivity?.getStringExtra(SettingsActivity.EXTRA_PAGE))
            }
        }
    }
}
