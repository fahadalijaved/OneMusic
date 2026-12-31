package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.net.Http
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * A download carries on from the byte it stopped at, and only ever with the same stream. Served by a local server that honours
 * ranges the way googlevideo does (206 with the slice asked for); no request leaves the machine.
 */
class ResumableDownloadTest {

    private val content = Random(7).nextBytes(1_300_000)
    private lateinit var server: MockWebServer
    private val ranges = Collections.synchronizedList(mutableListOf<String>())

    /** Paths that answer 403 once (a URL whose identity was stood down). */
    private val refuseOnce = Collections.synchronizedSet(mutableSetOf<String>())

    /** Answers a range with 200 and the whole file, as a server ignoring ranges does. */
    @Volatile private var ignoreRanges = false

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (refuseOnce.remove(path.substringBefore('?'))) return MockResponse().setResponseCode(403)
                val range = request.getHeader("Range") ?: return MockResponse().setBody(Buffer().write(content))
                ranges += range
                if (ignoreRanges) return MockResponse().setBody(Buffer().write(content))
                val (start, end) = range.removePrefix("bytes=").split('-').map(String::toLong)
                val last = minOf(end, content.size - 1L)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$last/${content.size}")
                    .setBody(Buffer().write(content, start.toInt(), (last - start + 1).toInt()))
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun downloader(chunk: Long = 512L * 1024) = Downloader(
        client = { Http.client },
        headersFor = { emptyMap() },
        rangeBytesFor = { Long.MAX_VALUE },
        onRefused = { _, _ -> },
        chunkBytes = chunk,
    )

    private fun url(path: String = "/videoplayback") = server.url("$path?itag=140").toString()

    @Test
    fun `a fresh download fetches the whole stream in ranges`() = runBlocking {
        val sink = ByteArrayOutputStream()
        val got = downloader().fetch(url(), content.size.toLong(), 0, sink, reresolve = { fail("no refusal"); "" })
        assertEquals(content.size.toLong(), got)
        assertArrayEquals(content, sink.toByteArray())
        assertEquals("bytes=0-524287", ranges.first())
    }

    @Test
    fun `a partial is carried on from its last byte, not fetched again`() = runBlocking {
        val kept = 700_000
        val sink = ByteArrayOutputStream().apply { write(content, 0, kept) }
        downloader().fetch(url(), content.size.toLong(), kept.toLong(), sink, reresolve = { fail("no refusal"); "" })
        assertTrue(ranges.first(), ranges.first().startsWith("bytes=$kept-"))
        assertArrayEquals(content, sink.toByteArray())
    }

    @Test
    fun `progress is reported at most every 256 KB and once at the end`() = runBlocking {
        val reports = mutableListOf<Long>()
        downloader().fetch(url(), content.size.toLong(), 0, ByteArrayOutputStream(), reresolve = { "" }) { written, _ -> reports += written }
        assertEquals(content.size.toLong(), reports.last())
        assertTrue(reports.size <= content.size / Downloader.PROGRESS_STEP.toInt() + 2)
        reports.zipWithNext().dropLast(1).forEach { (a, b) -> assertTrue(b - a >= Downloader.PROGRESS_STEP) }
    }

    @Test
    fun `a refused URL is resolved once more and carries on from the same byte`() = runBlocking {
        refuseOnce += "/old"
        val sink = ByteArrayOutputStream()
        var asked = 0
        downloader().fetch(url("/old"), content.size.toLong(), 0, sink, reresolve = { asked++; url("/fresh") })
        assertEquals(1, asked)
        assertArrayEquals(content, sink.toByteArray())
    }

    @Test
    fun `a fresh URL of another length is never spliced onto the partial`() {
        refuseOnce += "/old"
        val other = server.url("/other?itag=140&clen=${content.size + 1}").toString()
        try {
            runBlocking { downloader().fetch(url("/old"), content.size.toLong(), 0, ByteArrayOutputStream(), reresolve = { other }) }
            fail("expected the transfer to fail")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("changed"))
        }
    }

    @Test
    fun `a server that ignores the range cannot write the start of the file into its middle`() {
        ignoreRanges = true
        val sink = ByteArrayOutputStream().apply { write(content, 0, 1000) }
        try {
            runBlocking { downloader().fetch(url(), content.size.toLong(), 1000, sink, reresolve = { "" }) }
            fail("expected the transfer to fail")
        } catch (e: IOException) {
            assertEquals(1000, sink.size())
        }
    }

    @Test
    fun `the length is read from clen, or from a one-byte range`() {
        assertEquals(1234L, downloader().contentLength(server.url("/x?itag=140&clen=1234").toString()))
        assertEquals(content.size.toLong(), downloader().contentLength(url()))
        assertEquals(140, Downloader.itagOf(url()))
    }

    @Test
    fun `cancelling a transfer ends a read that is blocked on the network`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Range", "bytes 0-${content.size - 1}/${content.size}")
                .setBody(Buffer().write(content))
                .throttleBody(1024, 1, TimeUnit.SECONDS)
        }
        val transfer = async(Dispatchers.IO, start = CoroutineStart.DEFAULT) {
            downloader(chunk = content.size.toLong()).fetch(url(), content.size.toLong(), 0, ByteArrayOutputStream(), reresolve = { "" })
        }
        server.takeRequest(10, TimeUnit.SECONDS)
        transfer.cancel()
        withTimeout(20_000) { transfer.join() }
        assertTrue(transfer.isCancelled)
    }
}
