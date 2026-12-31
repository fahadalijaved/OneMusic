package com.fahadali.onemusic.ui.account

import android.app.Activity
import com.fahadali.onemusic.engine.account.WebSessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The accounts step's rules: when the phone's accounts are offered, what the chooser's answer opens, and the page's address. */
class AccountPickTest {

    @Test
    fun withoutAnAddressThePageOpensAsBefore() {
        val old = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&prompt=select_account" +
            "&continue=https%3A%2F%2Fmusic.youtube.com%2F"
        assertEquals(old, AccountPick.LOGIN_URL)
        assertEquals(old, AccountPick.signInUrl(null))
        assertEquals(old, AccountPick.signInUrl(""))
        assertEquals(old, AccountPick.signInUrl("  "))
    }

    @Test
    fun theAddressGoesToGoogleEncoded() {
        val url = AccountPick.signInUrl("jo.e+music@example.com")
        assertTrue(url, url.startsWith("https://accounts.google.com/ServiceLogin?"))
        val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals("jo.e%2Bmusic%40example.com", query["Email"])
        assertEquals("jo.e%2Bmusic%40example.com", query["login_hint"])
        assertEquals("youtube", query["service"])
        assertEquals("music", query["ltmpl"])
        assertEquals("https%3A%2F%2Fmusic.youtube.com%2F", query["continue"])
        assertFalse("the account is chosen already: Google is not asked to offer a choice", "prompt" in query)
        assertFalse("nothing unencoded", url.contains('@') || url.contains("+music"))
    }

    @Test
    fun anAddressCannotAddParameters() {
        val url = AccountPick.signInUrl("a@b.com&continue=https://evil.example/")
        assertEquals(1, url.split("&continue=").size - 1)
        assertTrue(url.contains("Email=a%40b.com%26continue%3Dhttps%3A%2F%2Fevil.example%2F"))
    }

    @Test
    fun theAccountsAreOfferedWhenSigningInOnAPhoneWithGoogleAccounts() {
        assertTrue(AccountPick.offer(WebSessionMode.SIGN_IN, listOf("com.samsung.android.mobileservice", "com.google")))
        assertFalse("no Google account type on this phone", AccountPick.offer(WebSessionMode.SIGN_IN, listOf("com.samsung.android.mobileservice")))
        assertFalse(AccountPick.offer(WebSessionMode.SIGN_IN, emptyList()))
        assertFalse("choosing a channel needs no account", AccountPick.offer(WebSessionMode.SWITCH_CHANNEL, listOf("com.google")))
    }

    @Test
    fun aChosenGoogleAccountGivesItsAddress() {
        assertEquals("someone@example.com", AccountPick.chosen(Activity.RESULT_OK, "com.google", "someone@example.com"))
        assertEquals("someone@example.com", AccountPick.chosen(Activity.RESULT_OK, "com.google", " someone@example.com "))
    }

    @Test
    fun anythingElseFallsBackToThePageAsBefore() {
        assertNull("cancelled", AccountPick.chosen(Activity.RESULT_CANCELED, "com.google", "someone@example.com"))
        assertNull("cancelled with nothing", AccountPick.chosen(Activity.RESULT_CANCELED, null, null))
        assertNull("no account in the answer", AccountPick.chosen(Activity.RESULT_OK, null, null))
        assertNull("no name", AccountPick.chosen(Activity.RESULT_OK, "com.google", null))
        assertNull("blank name", AccountPick.chosen(Activity.RESULT_OK, "com.google", " "))
        assertNull("another type of account", AccountPick.chosen(Activity.RESULT_OK, "com.example", "someone@example.com"))
        assertNull("not an address", AccountPick.chosen(Activity.RESULT_OK, "com.google", "someone"))
        assertNull("not an address", AccountPick.chosen(Activity.RESULT_OK, "com.google", "@example.com"))
        assertNull("not an address", AccountPick.chosen(Activity.RESULT_OK, "com.google", "someone@"))
        assertNull("not an address", AccountPick.chosen(Activity.RESULT_OK, "com.google", "some one@example.com"))
    }
}
