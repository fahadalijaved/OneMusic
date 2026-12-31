package com.fahadali.onemusic.engine.account

/** What the sign-in page is opened for. */
enum class WebSessionMode {
    /** No usable session yet: sign in to Google. */
    SIGN_IN,

    /**
     * Signed in, but acting as the wrong channel: YouTube Music itself opens with the account's cookie, so its own account switcher
     * can be used, and the session is taken from whichever channel the page ends up on.
     */
    SWITCH_CHANNEL,
}

/**
 * A session taken from the sign-in page: the cookie, and who the page in front of the user says it is.
 *
 * The identity comes from the live page's `ytcfg`, not from a later fetch of our own: which channel YouTube Music serves by default
 * is not ours to decide, but which channel the page is showing right now is written in the page. Reading it there is what makes
 * "switch to the channel I want, then use this account" work. Each identity field may be null (a personal login need not have a
 * channel); the session is accepted only from a page that says it is signed in, and the account manager checks it with YouTube
 * before anything is stored.
 *
 * [toString] leaves out the cookie and the visitor id.
 */
data class CapturedSession(
    val cookie: String,
    /** `DELEGATED_SESSION_ID`: set only while a brand channel is selected. */
    val pageId: String?,
    /** The identity acted for, sent as `context.user.onBehalfOfUser`. */
    val dataSyncId: String?,
    /** `SESSION_INDEX`: which Google login in the cookie jar. */
    val authUser: String?,
    val visitorData: String?,
    val clientVersion: String?,
    /** Whether the page said it was signed in at all. */
    val loggedIn: Boolean,
) {
    override fun toString(): String =
        "CapturedSession(pageId=${pageId ?: "none"}, dataSyncId=${if (dataSyncId != null) "present" else "none"}, " +
            "authUser=${authUser ?: "none"}, clientVersion=$clientVersion, loggedIn=$loggedIn)"
}
