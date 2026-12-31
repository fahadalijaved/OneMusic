package com.fahadali.onemusic.engine.account

/** Reading a cookie header without ever logging it. */
object AuthCookies {

    /**
     * Whether a cookie header holds a secret YouTube requests can be signed with.
     *
     * Matched on the whole cookie *name*. A substring test is wrong both ways: `__Secure-3PAPISID` contains "SAPISID", so a jar with
     * only the secure forms would pass a test for the plain one, and a value or another name that merely contains the text would pass
     * too. A session that looks signed in but cannot sign its requests is answered by Google as a stranger: the library quietly comes
     * back empty and no play reaches the history.
     */
    fun hasApiSid(cookieHeader: String): Boolean =
        cookieHeader.split(';').any { entry ->
            val name = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "").trim()
            name in API_SID_NAMES && value.isNotEmpty()
        }

    private val API_SID_NAMES = setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")
}

/**
 * The sign-in page's cookie jar, which is the WebView's and not the app's: the app signs its requests with the cookie it stored, while
 * the page keeps its own copy. A sign-out that leaves the page's copy in place is not one: the next sign-in would be waved straight
 * through as the account just signed out of.
 *
 * The app implements it over Android's `CookieManager`. Called off the main thread.
 */
interface WebCookies {
    /** Forgets every Google and YouTube cookie the page holds (and nothing else in the jar). */
    fun clearGoogle()

    /** Replaces the page's YouTube cookies with [cookie] (a cookie header), so the page opens as that saved account. */
    fun install(cookie: String)

    /** The page's cookie header for [origin], or null. */
    fun read(origin: String): String?
}
