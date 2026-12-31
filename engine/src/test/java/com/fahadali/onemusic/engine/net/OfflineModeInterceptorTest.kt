package com.fahadali.onemusic.engine.net

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** In Offline mode nothing is fetched: every request fails before it leaves, with an error that says why. */
class OfflineModeInterceptorTest {

    private lateinit var server: MockWebServer
    @Volatile private var offline = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private val client by lazy { OkHttpClient.Builder().addInterceptor(OfflineModeInterceptor { offline }).build() }

    @Test
    fun `requests go out while offline mode is off`() {
        server.enqueue(MockResponse().setBody("ok"))
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { assertEquals("ok", it.body.string()) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `offline mode refuses a request before it leaves`() {
        offline = true
        try {
            client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
            fail("expected the request to be refused")
        } catch (e: OfflineModeException) {
            assertEquals(0, server.requestCount)
        }
    }

    @Test
    fun `the shared client refuses in offline mode too`() {
        val before = Http.offlineMode
        Http.offlineMode = { true }
        try {
            Http.client.newCall(Request.Builder().url(server.url("/")).build()).execute().close()
            fail("expected the request to be refused")
        } catch (e: OfflineModeException) {
            assertEquals(0, server.requestCount)
        } finally {
            Http.offlineMode = before
        }
    }
}
