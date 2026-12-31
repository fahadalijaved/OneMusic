package com.fahadali.onemusic.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.download.DownloadedFile
import com.fahadali.onemusic.engine.download.DownloadedFiles
import com.fahadali.onemusic.engine.playback.stream.DownloadedDataSource
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A downloaded song is read from its file, with nothing asked of the song cache or the network; a download whose file is gone is
 * reported and streams as if it had never been downloaded.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DownloadedDataSourceTest {

    @get:Rule val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val id = "dQw4w9WgXcQ"

    /** The rest of the chain: it records what it was asked for and serves [bytes]. */
    private class Next(private val bytes: ByteArray) : DataSource {
        val opened = mutableListOf<Uri>()
        private var position = 0
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun open(dataSpec: DataSpec): Long {
            opened += dataSpec.uri
            position = dataSpec.position.toInt()
            return (bytes.size - position).toLong()
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= bytes.size) return -1
            val n = minOf(length, bytes.size - position)
            System.arraycopy(bytes, position, buffer, offset, n)
            position += n
            return n
        }
        override fun getUri(): Uri? = opened.lastOrNull()
        override fun close() = Unit
    }

    private class Files(var file: DownloadedFile?) : DownloadedFiles {
        val missing = mutableListOf<String>()
        override fun fileFor(videoId: String): DownloadedFile? = file
        override fun markMissing(videoId: String) {
            missing += videoId
        }
    }

    private fun readAll(source: DataSource, spec: DataSpec): ByteArray {
        source.open(spec)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == -1) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toByteArray()
    }

    private fun source(files: DownloadedFiles, next: DataSource) =
        DownloadedDataSource(files, DefaultDataSource.Factory(context).createDataSource(), next)

    @Test
    fun `a downloaded song is read from its file and nothing else is asked`() {
        val bytes = ByteArray(10_000) { (it % 97).toByte() }
        val file = File(folder.root, "song.m4a").apply { writeBytes(bytes) }
        val next = Next(ByteArray(5))
        val files = Files(DownloadedFile("content://media/external/audio/media/7", file.path, "audio/mp4"))
        assertArrayEquals(bytes, readAll(source(files, next), DataSpec(YouTubeUris.watch(id))))
        assertTrue("the chain below was not asked", next.opened.isEmpty())
    }

    @Test
    fun `a seek into a downloaded song reads from that byte`() {
        val bytes = ByteArray(10_000) { (it % 97).toByte() }
        val file = File(folder.root, "song.m4a").apply { writeBytes(bytes) }
        val files = Files(DownloadedFile("file://" + file.path, file.path, "audio/mp4"))
        val read = readAll(source(files, Next(ByteArray(0))), DataSpec.Builder().setUri(YouTubeUris.watch(id)).setPosition(4_000).build())
        assertArrayEquals(bytes.copyOfRange(4_000, bytes.size), read)
    }

    @Test
    fun `a download whose file is gone is reported and streams instead`() {
        val streamed = ByteArray(300) { 3 }
        val next = Next(streamed)
        val gone = File(folder.root, "gone.m4a")
        val files = Files(DownloadedFile("file://" + gone.path, gone.path, "audio/mp4"))
        assertArrayEquals(streamed, readAll(source(files, next), DataSpec(YouTubeUris.watch(id))))
        assertEquals(listOf(id), files.missing)
        assertEquals("the song's own address went on down the chain", listOf(YouTubeUris.watch(id)), next.opened)
    }

    @Test
    fun `a song that is not downloaded, or a file on the phone, goes on down the chain`() {
        val next = Next(ByteArray(10) { 1 })
        readAll(source(Files(null), next), DataSpec(YouTubeUris.watch(id)))
        val local = Uri.parse("content://media/external/audio/media/42")
        readAll(source(Files(DownloadedFile("x", null, "audio/mp4")), next), DataSpec(local))
        assertEquals(listOf(YouTubeUris.watch(id), local), next.opened)
    }

    @Test
    fun `the file is read by its path for m4a and ogg, by its address otherwise`() {
        val file = File(folder.root, "a.m4a").apply { writeBytes(ByteArray(1)) }
        assertEquals(Uri.fromFile(file), DownloadedDataSource.addressOf(DownloadedFile("content://media/external/audio/media/1", file.path, "audio/mp4")))
        assertEquals(Uri.fromFile(file), DownloadedDataSource.addressOf(DownloadedFile("content://media/external/audio/media/1", file.path, "audio/ogg")))
        assertEquals(
            Uri.parse("content://media/external/audio/media/1"),
            DownloadedDataSource.addressOf(DownloadedFile("content://media/external/audio/media/1", file.path, "audio/flac")),
        )
        assertEquals(
            Uri.parse("content://media/external/audio/media/1"),
            DownloadedDataSource.addressOf(DownloadedFile("content://media/external/audio/media/1", null, "audio/mp4")),
        )
    }
}
