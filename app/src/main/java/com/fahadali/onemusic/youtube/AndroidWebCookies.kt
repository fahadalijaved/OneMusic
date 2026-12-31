package com.fahadali.onemusic.youtube

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.fahadali.onemusic.engine.account.WebCookies
import com.fahadali.onemusic.engine.net.TrackLog

/**
 * The sign-in page's cookie jar: Android's [CookieManager], shared by every WebView in the process. Called from the account manager's
 * thread, never the main one (the cookie calls used here may run on any thread; the page storage calls go to the main thread).
 *
 * Best effort throughout: a phone mid-update can be without a WebView for a moment, which makes the next sign-in less convenient but
 * must never make signing out crash. Only counts are logged, never a cookie.
 */
class AndroidWebCookies : WebCookies {

    private val main = Handler(Looper.getMainLooper())

    private fun manager(): CookieManager? = runCatching { CookieManager.getInstance() }
        .onFailure { TrackLog.w(TAG, "no cookie manager: ${it::class.simpleName}") }
        .getOrNull()

    /**
     * Google's and YouTube's cookies only, by name, not [CookieManager.removeAllCookies]: the jar may hold other sign-ins later, and
     * signing out of YouTube Music is no reason to leave those. The API has no removal by site, so each cookie is overwritten with an
     * expired one of the same name ([expiries]), on the host and on each parent domain (how it was set is not recorded).
     *
     * Every overwrite carries `Secure`: Chromium refuses a `__Secure-` cookie without it and a `__Host-` one unless it is exactly
     * `Secure; Path=/` with no domain, and those are the cookies that keep a Google login alive.
     */
    override fun clearGoogle() {
        val manager = manager() ?: return
        var cleared = 0
        for (origin in GOOGLE_ORIGINS) {
            val jar = manager.getCookie(origin) ?: continue
            val host = origin.substringAfter("://")
            for (entry in jar.split(';')) {
                val name = entry.substringBefore('=').trim()
                if (name.isEmpty()) continue
                expiries(name, host).forEach { manager.setCookie(origin, it) }
                cleared++
            }
        }
        runCatching { manager.flush() }
        // The pages' own storage can also remember a login; WebStorage wants the main thread.
        main.post { runCatching { WebStorage.getInstance().let { storage -> GOOGLE_ORIGINS.forEach(storage::deleteOrigin) } } }
        TrackLog.d(TAG, "cleared $cleared page cookies")
    }

    /**
     * The jar is one per process, so opening the page for an older saved account would otherwise show whichever account signed in
     * last: its YouTube cookies are replaced with [cookie]'s.
     */
    override fun install(cookie: String) {
        clearGoogle()
        val manager = manager() ?: return
        val entries = cookie.split(';').mapNotNull { entry ->
            val name = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "").trim()
            if (name.isEmpty() || value.isEmpty()) null else "$name=$value; Path=/; Secure"
        }
        for (origin in YOUTUBE_ORIGINS) entries.forEach { manager.setCookie(origin, it) }
        runCatching { manager.flush() }
        TrackLog.d(TAG, "installed ${entries.size} page cookies")
    }

    override fun read(origin: String): String? = manager()?.getCookie(origin)

    companion object {
        private const val TAG = "OM/WebCookies"

        private const val EXPIRED = "Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0"

        /**
         * The `Set-Cookie` values that expire cookie [name] as [host] or any of its parent domains may have set it. A `__Host-` cookie
         * can only be host-only at `/`, so it gets that one form, without a domain, as Chromium requires; every form is `Secure`.
         */
        fun expiries(name: String, host: String): List<String> {
            if (name.startsWith(HOST_PREFIX, ignoreCase = true)) return listOf("$name=; $EXPIRED; Path=/; Secure")
            val base = "$name=; $EXPIRED; Secure"
            val domains = parentDomains(host)
            return buildList {
                for (path in PATHS) {
                    add("$base; Path=$path")
                    domains.forEach { domain -> add("$base; Path=$path; Domain=$domain") }
                }
            }
        }

        /** [host] and each parent of it down to two labels, each also with a leading dot: `music.youtube.com` to `.youtube.com`. */
        private fun parentDomains(host: String): List<String> {
            val labels = host.split('.')
            return (0..labels.size - 2).flatMap { start ->
                val domain = labels.drop(start).joinToString(".")
                listOf(domain, ".$domain")
            }
        }

        private const val HOST_PREFIX = "__Host-"

        private val PATHS = listOf("/", "/accounts", "/ServiceLogin")

        private val GOOGLE_ORIGINS = listOf(
            "https://music.youtube.com",
            "https://www.youtube.com",
            "https://youtube.com",
            "https://accounts.google.com",
            "https://www.google.com",
            "https://google.com",
        )

        private val YOUTUBE_ORIGINS = listOf(
            "https://music.youtube.com",
            "https://www.youtube.com",
            "https://youtube.com",
        )
    }
}
