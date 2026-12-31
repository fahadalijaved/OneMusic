package com.fahadali.onemusic.engine.net

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class HttpTest {

    @Test
    fun testsCannotReachTheNetwork() {
        val error = runCatching {
            Http.client.newCall(Request.Builder().url("https://music.youtube.com/").build()).execute().close()
        }.exceptionOrNull()
        assertTrue("expected a refusal, got $error", error is IOException && error.message.orEmpty().contains("refused"))
    }

    @Test
    fun youTubeAndGoogleHostsAreRecognised() {
        listOf("music.youtube.com", "youtubei.googleapis.com", "rr3---sn-abc.googlevideo.com", "i.ytimg.com", "accounts.google.com",
            "lh3.googleusercontent.com", "YOUTUBE.COM.").forEach { assertTrue(it, Http.isYouTubeHost(it)) }
        listOf("raw.githubusercontent.com", "example.com", "notyoutube.com", "youtube.com.example.org")
            .forEach { assertFalse(it, Http.isYouTubeHost(it)) }
    }

    @Test
    fun ownAgentOnlyWhereNoneWasSet() {
        val server = MockWebServer().apply { start() }
        try {
            Http.appVersion = "1.2.3"
            server.enqueue(MockResponse().setBody("a"))
            server.enqueue(MockResponse().setBody("b"))
            Http.client.newCall(Request.Builder().url(server.url("/x")).build()).execute().close()
            Http.client.newCall(Request.Builder().url(server.url("/y")).header("User-Agent", "Client/9").build()).execute().close()
            assertEquals("OneMusic/1.2.3", server.takeRequest().getHeader("User-Agent"))
            assertEquals("Client/9", server.takeRequest().getHeader("User-Agent"))
        } finally {
            Http.appVersion = ""
            server.shutdown()
        }
    }
}
