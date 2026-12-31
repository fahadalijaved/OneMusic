package com.fahadali.onemusic.share

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.download.CachedCopy
import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import org.robolectric.annotation.Config

/**
 * Where a lyrics video's sound comes from: the download first, then a complete copy in the song cache, then the phone's own file, and
 * silence otherwise. Never the network: nothing here has any way to reach it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ShareAudioSourceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val song = Song(videoId = "madeup00001", title = "Paper Boats", artist = "The Quiet Canal", thumbnailUrl = null)

    private fun cached(bytes: ByteArray) = object : CachedCopy {
        override val length = bytes.size.toLong()
        override fun writeTo(out: java.io.OutputStream) = out.write(bytes)
    }

    @Test fun aShortCopyFromTheCacheIsNotUsed() {
        val scratch = File(tmp.root, "audio.bin")
        val short = object : CachedCopy {
            override val length = 10L
            override fun writeTo(out: java.io.OutputStream) = out.write(byteArrayOf(1))
        }
        val choice = ShareAudioSource({ null }, { short }, scratch).choose(song)
        assertEquals(ShareAudioSource.Choice.Silent, choice)
        assertTrue(!scratch.exists())
    }

    @Test fun theDownloadComesFirst() {
        val source = ShareAudioSource({ "content://downloads/1" }, { cached(byteArrayOf(1, 2, 3)) }, tmp.newFile("a.bin"))
        val choice = source.choose(song.copy(localUri = "content://media/7"))
        assertEquals(ShareAudioSource.Choice.Uri("content://downloads/1", ShareAudioSource.From.DOWNLOAD), choice)
    }

    @Test fun thenTheSongCacheCopiedToAFile() {
        val scratch = File(tmp.root, "audio.bin")
        val source = ShareAudioSource({ null }, { cached(byteArrayOf(4, 5, 6)) }, scratch)
        val choice = source.choose(song) as ShareAudioSource.Choice.Uri
        assertEquals(ShareAudioSource.From.SONG_CACHE, choice.from)
        assertTrue(scratch.exists())
        assertEquals(listOf<Byte>(4, 5, 6), scratch.readBytes().toList())
    }

    @Test fun thenThePhonesOwnFile() {
        val source = ShareAudioSource({ null }, { null }, tmp.newFile("a.bin"))
        val choice = source.choose(song.copy(localUri = "content://media/7"))
        assertEquals(ShareAudioSource.Choice.Uri("content://media/7", ShareAudioSource.From.PHONE), choice)
    }

    @Test fun otherwiseSilence() {
        val source = ShareAudioSource({ null }, { null }, tmp.newFile("a.bin"))
        assertEquals(ShareAudioSource.Choice.Silent, source.choose(song))
    }
}
