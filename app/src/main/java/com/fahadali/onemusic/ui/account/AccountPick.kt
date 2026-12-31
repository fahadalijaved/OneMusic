package com.fahadali.onemusic.ui.account

import android.app.Activity
import com.fahadali.onemusic.engine.account.WebSessionMode
import java.net.URLEncoder

/**
 * Signing in with a Google account that is already on the phone: the sign-in page first offers the system's account chooser, and
 * the address chosen there goes to Google's page, which then opens at that account (password, passkey or "Is it you?" on the phone).
 *
 * - Offered only when signing in (choosing a channel needs no account) and only on a phone with Google's account type: a phone
 *   without it goes straight to the page, as before.
 * - Anything but a chosen Google account (cancelled, nothing chosen, another type) opens the page as before, with no address.
 * - The address is private: it goes into the page's address and nowhere else; it is never logged.
 */
object AccountPick {

    /** Google's account type on the phone. */
    const val GOOGLE = "com.google"

    /** Google's sign-in page for YouTube Music, as it has always been opened: Google asks for the account. */
    const val LOGIN_URL = "https://accounts.google.com/ServiceLogin" +
        "?ltmpl=music&service=youtube&prompt=select_account" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

    private const val LOGIN_BASE = "https://accounts.google.com/ServiceLogin" +
        "?ltmpl=music&service=youtube" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

    /** Whether the phone's accounts are offered before the page: signing in, on a phone with Google's account type. */
    fun offer(mode: WebSessionMode, accountTypes: Collection<String>): Boolean =
        mode == WebSessionMode.SIGN_IN && GOOGLE in accountTypes

    /**
     * The chooser's answer: the address of the Google account chosen, or null to open the page as before (cancelled, nothing
     * chosen, another type of account, or something that is not an address).
     */
    fun chosen(resultCode: Int, type: String?, name: String?): String? {
        if (resultCode != Activity.RESULT_OK || type != GOOGLE) return null
        val email = name?.trim().orEmpty()
        return email.takeIf { it.length in 3..320 && it.indexOf('@') in 1 until it.length - 1 && it.none(Char::isWhitespace) }
    }

    /**
     * The page to open. With an address, Google's page starts at that account: `Email` is what ServiceLogin hands its identifier
     * step today, and `login_hint` (the standard name, passed along too) is kept for when that changes; "choose an account" is left
     * out, the account has been chosen. Without one, the page as it has always been opened.
     */
    fun signInUrl(email: String?): String {
        if (email.isNullOrBlank()) return LOGIN_URL
        val encoded = URLEncoder.encode(email.trim(), Charsets.UTF_8.name())
        return "$LOGIN_BASE&Email=$encoded&login_hint=$encoded"
    }
}
