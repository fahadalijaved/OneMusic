package com.fahadali.onemusic.playback

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.canFavourite
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.toSong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A YouTube Music track as a queue item: it plays from its own address, comes back as itself, and can be a favourite. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class MediaItemsOnlineTest {

    private val track = Song(videoId = "dQw4w9WgXcQ", title = "Track", artist = "Band", thumbnailUrl = "https://lh3.example.test/c", durationText = "3:33")
    private val file = Song(
        videoId = "content://media/external/audio/media/8",
        title = "File",
        artist = "Me",
        thumbnailUrl = null,
        localUri = "content://media/external/audio/media/8",
    )

    @Test
    fun onlineMeansNoFileAndAVideoId() {
        assertTrue(track.isOnline())
        assertFalse(file.isOnline())
        assertFalse("a short id is not a video", track.copy(videoId = "abc").isOnline())
        assertFalse("a downloaded copy is a file", track.copy(localUri = "content://media/external/audio/media/1").isOnline())
    }

    @Test
    fun aTrackPlaysFromItsOwnAddress() {
        val item = track.toMediaItem()
        assertEquals("dQw4w9WgXcQ", item.mediaId)
        assertEquals("onemusic-src://watch?v=dQw4w9WgXcQ", item.localConfiguration!!.uri.toString())
        assertEquals("dQw4w9WgXcQ", YouTubeUris.videoIdOf(item.localConfiguration!!.uri))
        val back = item.toSong()
        assertTrue(back.isOnline())
        assertEquals("Track", back.title)
        assertEquals("https://lh3.example.test/c", back.thumbnailUrl)
    }

    @Test
    fun aFileStillPlaysFromItsFile() {
        val item = file.toMediaItem()
        assertEquals("content://media/external/audio/media/8", item.localConfiguration!!.uri.toString())
        assertNull(YouTubeUris.videoIdOf(item.localConfiguration!!.uri))
    }

    @Test
    fun bothCanBeFavourites() {
        assertTrue(canFavourite(track))
        assertTrue(canFavourite(file))
        assertFalse(canFavourite(track.copy(videoId = "stream-1")))
    }
}
