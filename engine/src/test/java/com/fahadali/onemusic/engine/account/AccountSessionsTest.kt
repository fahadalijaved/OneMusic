package com.fahadali.onemusic.engine.account

import com.fahadali.onemusic.engine.store.JsonFileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSessionsTest {
    private val a = GoogleAccountSession("a", "cookie-a", profiles = listOf(
        YouTubeProfile("a-personal", "Personal"), YouTubeProfile("a-brand", "Brand"),
    ))
    private val b = GoogleAccountSession("b", "cookie-b", profiles = listOf(
        YouTubeProfile("b-personal", "Personal"), YouTubeProfile("b-brand", "Brand"),
    ))

    @Test fun `profiles retain account then profile ordering`() {
        assertEquals(listOf("a" to "a-personal", "a" to "a-brand", "b" to "b-personal", "b" to "b-brand"),
            flattenedProfiles(listOf(a, b)))
    }

    @Test fun `next previous and boundaries do not wrap`() {
        assertEquals("a" to "a-brand", adjacentProfile(listOf(a, b), "a", "a-personal", true))
        assertEquals("b" to "b-personal", adjacentProfile(listOf(a, b), "b", "b-brand", false))
        assertNull(adjacentProfile(listOf(a, b), "a", "a-personal", false))
        assertNull(adjacentProfile(listOf(a, b), "b", "b-brand", true))
    }

    @Test fun `one profile has no adjacent profile`() {
        val only = GoogleAccountSession("a", "cookie", profiles = listOf(YouTubeProfile("p", "Personal")))
        assertNull(adjacentProfile(listOf(only), "a", "p", true))
        assertNull(adjacentProfile(listOf(only), "a", "p", false))
    }

    @Test fun `an identity that is not listed has no neighbour`() {
        assertNull(adjacentProfile(listOf(a, b), "a", "gone", true))
    }

    @Test fun `ids prefer the real identity and never carry the cookie`() {
        assertEquals("page", profileId("page", "sync", "Name"))
        assertEquals("sync", profileId(null, "sync", "Name"))
        assertTrue(YouTubeProfile(profileId(null, null, "Name"), "Name").isPlaceholder)
        assertFalse(YouTubeProfile(profileId("page", null, "Name"), "Name").isPlaceholder)
        val id = sessionId("SAPISID=secret-value", null)
        assertEquals(24, id.length)
        assertFalse(id.contains("secret"))
        assertEquals("sync", sessionId("SAPISID=x", "sync"))
    }

    @Test fun `logs never show the cookie or the email`() {
        val session = GoogleAccountSession("id", "SAPISID=secret-value", "Name", "someone@example.com")
        assertFalse(session.toString().contains("secret-value"))
        assertFalse(session.toString().contains("example.com"))
        val captured = CapturedSession("SAPISID=secret-value", null, "sync", "0", "visitor-secret", "1.0", true)
        assertFalse(captured.toString().contains("secret-value"))
        assertFalse(captured.toString().contains("visitor-secret"))
    }

    @Test fun `the accounts file round-trips and reads old files without new fields`() {
        val file = AccountsFile(
            accounts = listOf(a, b.copy(expired = true)),
            activeAccountId = "b",
            activeProfileId = "b-brand",
            transition = AccountTransition("a", "b", 5L),
        )
        val json = JsonFileStore.json
        val text = json.encodeToString(AccountsFile.serializer(), file)
        assertEquals(file, json.decodeFromString(AccountsFile.serializer(), text))
        val old = """{"accounts":[{"accountId":"a","cookie":"c","profiles":[{"profileId":"p","name":"N"}]}]}"""
        val read = json.decodeFromString(AccountsFile.serializer(), old)
        assertEquals("p", read.active?.activeProfile?.profileId)
        assertFalse(read.accounts.single().expired)
        assertNull(read.transition)
    }
}
