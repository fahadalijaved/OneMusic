package com.fahadali.onemusic.cast

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.cast.CastServer
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CastServerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val here = InetAddress.getLoopbackAddress()
    private val server = CastServer(DefaultDataSource.Factory(context)) { if (it.host == "cover") byteArrayOf(-1, -40, 5).inputStream() else null }
    private val bytes = ByteArray(300_000) { (it * 7).toByte() }
    private val song = Uri.fromFile(File(context.cacheDir, "song.mp3").apply { writeBytes(bytes) })

    private class Answer(val code: Int, val type: String?, val length: String?, val range: String?, val cors: String?, val body: ByteArray)

    private fun ask(address: String, range: String? = null, method: String = "GET"): Answer = (URL(address).openConnection() as HttpURLConnection).run {
        requestMethod = method
        if (range != null) setRequestProperty("Range", range)
        Answer(responseCode, contentType, getHeaderField("Content-Length"), getHeaderField("Content-Range"), getHeaderField("Access-Control-Allow-Origin"), if (responseCode < 400) inputStream.use { it.readBytes() } else ByteArray(0))
    }

    @Before fun open() = assertTrue(server.open(here, here))
    @After fun close() = server.close()

    @Test
    fun `a song whole, and in parts`() {
        val address = server.song(song, "audio/mpeg")
        ask(address).let {
            assertEquals(listOf(200, "audio/mpeg", "300000", null, "*"), listOf(it.code, it.type, it.length, it.range, it.cors))
            assertArrayEquals(bytes, it.body)
        }
        ask(address, "bytes=100-199").let {
            assertEquals(listOf(206, "100", "bytes 100-199/300000"), listOf(it.code, it.length, it.range))
            assertArrayEquals(bytes.copyOfRange(100, 200), it.body)
        }
        ask(address, "bytes=299990-").let {
            assertEquals("bytes 299990-299999/300000", it.range)
            assertArrayEquals(bytes.copyOfRange(299_990, 300_000), it.body)
        }
        assertEquals("bytes 299990-299999/300000", ask(address, "bytes=299990-999999").range)
        assertEquals(416, ask(address, "bytes=300001-").code)
        ask(address, method = "HEAD").let { assertEquals(listOf(200, "300000", 0), listOf(it.code, it.length, it.body.size)) }
        assertEquals(405, ask(address, method = "DELETE").code)
    }

    @Test
    fun `a song nobody knows the length of is never handed out in parts`() {
        val files = DefaultDataSource.Factory(context)
        val vague = DataSource.Factory {
            val file = files.createDataSource()
            object : DataSource by file {
                override fun open(dataSpec: DataSpec): Long = file.open(dataSpec).let { C.LENGTH_UNSET.toLong() }
            }
        }
        CastServer(vague) { null }.use { server ->
            assertTrue(server.open(here, here))
            val address = server.song(song, "audio/mpeg")
            for (range in listOf(null, "bytes=0-", "bytes=100-199", "bytes=299990-")) ask(address, range).let {
                assertEquals("$range", listOf(200, null, null), listOf(it.code, it.length, it.range))
                assertArrayEquals("$range", bytes, it.body)
            }
        }
    }

    @Test
    fun `only what was handed out, and only for as long`() {
        val address = server.song(song, "audio/mpeg")
        assertNotEquals("a new address each time", address, server.song(song, "audio/mpeg"))
        assertEquals(404, ask(address.dropLast(1)).code)
        assertEquals(404, ask(address.substringBeforeLast('/') + "/../song.mp3").code)
        val cover = server.picture(Uri.parse("content://cover/1"))
        assertEquals(listOf(200, "image/jpeg", 3), ask(cover).let { listOf(it.code, it.type, it.body.size) })
        assertEquals(404, ask(server.picture(Uri.parse("content://none/1"))).code)
        server.keep(setOf(cover))
        assertEquals(404, ask(address).code)
        assertEquals(200, ask(cover).code)
    }

    @Test
    fun `nobody but the TV`() {
        val address = server.song(song, "audio/mpeg")
        server.open(here, InetAddress.getByName("192.0.2.1"))
        assertTrue("hung up on", runCatching { ask(address) }.isFailure)
    }

    @Test
    fun `what a file is`() {
        server.look(song)!!.let {
            assertArrayEquals(bytes.copyOf(12), it.head)
            assertEquals(300_000L, it.length)
        }
        assertNull(server.look(Uri.parse("file:///nowhere")))
    }
}
