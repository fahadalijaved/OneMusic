package com.fahadali.onemusic.engine.playback.stream

import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException

class YouTubeResolverTest {

    private val headers = mapOf("User-Agent" to "test-client")

    @Test
    fun theResolvedStreamCarriesItsClientsHeaders() {
        val asked = mutableListOf<String>()
        val resolver = YouTubeResolver(
            resolveUrl = { id -> asked += id; "https://rr1.example.test/videoplayback?id=$id" },
            headersFor = { headers },
        )
        val stream = resolver.streamFor("dQw4w9WgXcQ")
        assertEquals(listOf("dQw4w9WgXcQ"), asked)
        assertEquals("https://rr1.example.test/videoplayback?id=dQw4w9WgXcQ", stream.url)
        assertEquals(headers, stream.headers)
    }

    @Test
    fun anUnplayableTrackStaysUnplayable() {
        val refusal = UnplayableException("live")
        val resolver = YouTubeResolver(resolveUrl = { throw refusal }, headersFor = { headers })
        try {
            resolver.streamFor("dQw4w9WgXcQ")
            fail()
        } catch (e: IOException) {
            assertSame(refusal, e)
        }
    }

    @Test
    fun aResolveThatNeverEndsIsAFailedLoad() {
        val resolver = YouTubeResolver(resolveUrl = { awaitCancellation() }, headersFor = { headers }, timeoutMs = 10)
        try {
            resolver.streamFor("dQw4w9WgXcQ")
            fail()
        } catch (e: IOException) {
            assertTrue("a timeout is not a cancel", e !is InterruptedIOException)
        }
    }

    @Test
    fun anInterruptedLoaderIsACancelledLoad() {
        val resolver = YouTubeResolver(resolveUrl = { awaitCancellation() }, headersFor = { headers })
        Thread.currentThread().interrupt()
        try {
            resolver.streamFor("dQw4w9WgXcQ")
            fail()
        } catch (e: InterruptedIOException) {
            // Media3 reads this as a cancelled load.
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun anythingElseIsAFailedLoadNotACrash() {
        val resolver = YouTubeResolver(resolveUrl = { error("bad answer") }, headersFor = { headers })
        try {
            resolver.streamFor("dQw4w9WgXcQ")
            fail()
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("bad answer"))
        }
    }
}
