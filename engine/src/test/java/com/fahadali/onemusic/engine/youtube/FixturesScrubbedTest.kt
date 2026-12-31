package com.fahadali.onemusic.engine.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The saved responses hold nothing of a real account: no cookies, visitor data, tokens, e-mail addresses or names of people, and
 * channel ids only in the placeholder form `UC000…`.
 */
class FixturesScrubbedTest {

    private val forbidden = listOf(
        Regex("""(?i)"(visitorData|poToken|datasyncId|delegatedSessionId|cookie|email)"\s*:\s*"[^"]+""""),
        Regex("""(?i)\b(SAPISID|__Secure-[0-9A-Z]+PSID|SID|HSID|SSID|APISID|LOGIN_INFO)="""),
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""),
        Regex("""(?i)SAPISIDHASH"""),
    )

    private val channelId = Regex("""UC[A-Za-z0-9_-]{22}""")

    @Test
    fun fixturesHoldNothingPersonal() {
        val files = Fixtures.all()
        assertTrue("no fixtures found", files.isNotEmpty())
        for (file in files) {
            val text = file.readText()
            for (pattern in forbidden) {
                assertEquals("${file.name}: ${pattern.pattern}", emptyList<String>(), pattern.findAll(text).map { it.value }.toList())
            }
            val realIds = channelId.findAll(text).map { it.value }.filterNot { it.startsWith("UC000000") }.toList()
            assertEquals("${file.name}: channel ids must be placeholders", emptyList<String>(), realIds)
        }
    }
}
