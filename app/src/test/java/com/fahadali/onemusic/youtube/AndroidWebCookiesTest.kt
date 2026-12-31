package com.fahadali.onemusic.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The expired cookies that clear the page's jar take the forms Chromium accepts for Google's login cookies: every one `Secure` (a
 * `__Secure-` name is refused without it), a `__Host-` one host-only at `/`, and the others on each domain they may have been set on.
 * Robolectric's cookie manager does not enforce the prefixes, so the forms themselves are what is checked.
 */
class AndroidWebCookiesTest {

    @Test
    fun everyExpiryIsSecure() {
        for (name in listOf("SAPISID", "__Secure-3PSID", "__Secure-1PAPISID", "__Host-GAPS")) {
            val forms = AndroidWebCookies.expiries(name, "music.youtube.com")
            assertTrue(forms.isNotEmpty())
            forms.forEach { form ->
                assertTrue(form, form.split(';').map(String::trim).contains("Secure"))
                assertTrue(form, form.startsWith("$name=;"))
                assertTrue(form, form.contains("Max-Age=0"))
            }
        }
    }

    @Test
    fun aHostCookieGetsTheOneFormChromiumTakes() {
        val forms = AndroidWebCookies.expiries("__Host-1PLSID", "accounts.google.com")
        assertEquals(1, forms.size)
        val form = forms.single()
        assertFalse(form, form.contains("Domain="))
        assertTrue(form, form.split(';').map(String::trim).contains("Path=/"))
    }

    @Test
    fun aSecureCookieIsClearedOnTheSiteWideDomain() {
        val forms = AndroidWebCookies.expiries("__Secure-3PSID", "music.youtube.com")
        assertTrue(forms.any { it.endsWith("Path=/; Domain=.youtube.com") })
        assertTrue(forms.any { it.endsWith("Path=/; Domain=music.youtube.com") })
        assertTrue("host-only too", forms.any { it.endsWith("Secure; Path=/") })
        assertFalse("never the public suffix", forms.any { it.endsWith("Domain=.com") || it.endsWith("Domain=com") })
    }
}
