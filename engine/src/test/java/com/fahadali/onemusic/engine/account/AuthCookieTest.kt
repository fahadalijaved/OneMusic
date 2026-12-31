package com.fahadali.onemusic.engine.account

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Whether a captured cookie header holds a secret requests can be signed with. A substring test passed a jar holding only the secure
 * forms for the plain cookie, and a value that merely mentioned the name: the app then thought it was signed in, sent no signature,
 * and Google answered it as a stranger.
 */
class AuthCookieTest {

    @Test
    fun `plain SAPISID is accepted`() {
        assertTrue(AuthCookies.hasApiSid("SID=abc; SAPISID=secret; HSID=def"))
    }

    @Test
    fun `a jar with only the secure forms is accepted`() {
        assertTrue(AuthCookies.hasApiSid("SID=abc; __Secure-3PAPISID=secret"))
        assertTrue(AuthCookies.hasApiSid("SID=abc; __Secure-1PAPISID=secret"))
    }

    @Test
    fun `leading and trailing whitespace does not hide a cookie`() {
        assertTrue(AuthCookies.hasApiSid("SID=abc;SAPISID=secret;HSID=def"))
        assertTrue(AuthCookies.hasApiSid("  SAPISID = secret  "))
    }

    @Test
    fun `a jar with no signing secret is rejected`() {
        assertFalse(AuthCookies.hasApiSid("SID=abc; HSID=def; SSID=ghi; APISID=jkl"))
        assertFalse(AuthCookies.hasApiSid(""))
    }

    @Test
    fun `a present but empty value is rejected`() {
        assertFalse(AuthCookies.hasApiSid("SID=abc; SAPISID=; HSID=def"))
    }

    @Test
    fun `the name has to be the whole name`() {
        assertFalse(AuthCookies.hasApiSid("APISID=secret"))
        assertFalse(AuthCookies.hasApiSid("NOT-SAPISID=secret"))
        assertFalse(AuthCookies.hasApiSid("PREF=tz=SAPISID"))
    }
}
