package com.fahadali.onemusic.engine.party

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PartyInviteTest {

    @Test
    fun aLinkSaysTheCodeAndTheServer() {
        for (typed in listOf("music.example.com", "https://music.example.com/", "wss://music.example.com/listen", " music.example.com ")) {
            val link = PartyInvite("K7M2QX", typed).link
            assertEquals("https://music.example.com/join/K7M2QX", link)
            assertEquals(PartyInvite("K7M2QX", "music.example.com"), PartyInvite.read(link!!))
        }
        val inAFolder = PartyInvite("K7M2QX", "example.com:8443/music")
        assertEquals("https://example.com:8443/music/join/K7M2QX", inAFolder.link)
        assertEquals(inAFolder, PartyInvite.read(inAFolder.link!!))
        assertNull(PartyInvite("K7M2QX", "").link)
        assertNull(PartyInvite("K7M2QX", "no address").link)
    }

    @Test
    fun theServersPageHandsItOverUnderTheAppsOwnScheme() {
        assertEquals(PartyInvite("K7M2QX", "music.example.com"), PartyInvite.read("onemusic://music.example.com/join/k7m2qx"))
        assertEquals(PartyInvite("K7M2QX", "music.example.com"), PartyInvite.read("https://music.example.com/join/K7M2QX/?from=chat#missing"))
        assertEquals("typed in capitals", "K7M2QX", PartyInvite.read("HTTPS://MUSIC.EXAMPLE.COM/JOIN/K7M2QX")?.code)
    }

    @Test
    fun anythingElseIsNoInvitation() {
        for (text in listOf(
            "", "K7M2QX", "WIFI:S:home;T:WPA;P:secret;;", "https://example.com", "https://example.com/join/", "https://example.com/join/K7",
            "https://example.com/join/K7M2QX/more", "https:///join/K7M2QX", "https://some one.com/join/K7M2QX", "https://me@example.com/join/K7M2QX",
            "ftp://example.com/join/K7M2QX", "javascript://example.com/join/K7M2QX", "https://localhost.example/join/<b>K7M2QX",
        )) assertNull(text, PartyInvite.read(text))
    }

    /** What a session says does not cross a network in the open, whoever made the link. */
    @Test
    fun aServerWithoutEncryptionIsRefused() {
        assertNull(PartyInvite.read("http://music.example.com/join/K7M2QX"))
        assertEquals(PartyInvite("K7M2QX", "http://127.0.0.1:8787"), PartyInvite.read("http://127.0.0.1:8787/join/K7M2QX"))
    }
}
