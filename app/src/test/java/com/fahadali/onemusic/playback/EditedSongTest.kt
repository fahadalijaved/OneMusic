package com.fahadali.onemusic.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.EditedSong
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.queueTier
import com.fahadali.onemusic.engine.playback.toMediaItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A song in the queue whose file was edited: its rows show the new info in their old places, and its file is opened again. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class EditedSongTest {

    private val player = ExoPlayer.Builder(ApplicationProvider.getApplicationContext<Context>()).setLooper(Looper.getMainLooper()).build()

    private fun song(id: Int, title: String = "Song $id") = "content://media/external/audio/media/$id".let { uri ->
        Song(videoId = uri, title = title, artist = "Ada Ferreira", thumbnailUrl = "$uri/albumart?v=1", albumName = "Harbour Songs", localUri = uri)
    }

    private val edited = song(2, title = "High Tide").copy(thumbnailUrl = "content://media/external/audio/media/2/albumart?v=2")

    @After
    fun release() = player.release()

    @Test
    fun everyRowOfTheSongShowsTheNewInfoInItsPlace() {
        val rows = listOf(song(1), song(2).copy(queueTier = QueueTier.USER_QUEUE, queueEntryId = "row-b"), song(3), song(2))
        player.setMediaItems(rows.map(Song::toMediaItem))

        EditedSong.apply(player, edited, fileMoved = true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            listOf("Song 1", "High Tide", "Song 3", "High Tide"),
            (0 until 4).map { player.getMediaItemAt(it).mediaMetadata.title.toString() },
        )
        val next = player.getMediaItemAt(1)
        assertEquals("row-b", next.queueEntryId)
        assertEquals(QueueTier.USER_QUEUE, next.queueTier)
        assertEquals("a new address, so no old cover is shown", edited.thumbnailUrl, next.mediaMetadata.artworkUri.toString())
        assertEquals("the song playing isn't touched", 0, player.currentMediaItemIndex)
        assertEquals(Player.STATE_IDLE, player.playbackState)
    }

    @Test
    fun theSongPlayingIsOpenedAgainWhereItIs() {
        player.setMediaItems(listOf(song(1), song(2)).map(Song::toMediaItem), 1, 42_000)
        player.prepare()
        player.play()

        EditedSong.apply(player, edited, fileMoved = true)

        assertEquals("High Tide", player.currentMediaItem?.mediaMetadata?.title.toString())
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(42_000, player.currentPosition)
        assertEquals(true, player.playWhenReady)
        assertNotEquals("it loads again", Player.STATE_IDLE, player.playbackState)
    }

    @Test
    fun aNewCoverAloneDoesNotOpenTheFileAgain() {
        player.setMediaItems(listOf(song(1), song(2)).map(Song::toMediaItem), 1, 42_000)
        val source = player.currentTimeline.getUidOfPeriod(1)

        EditedSong.apply(player, edited, fileMoved = false)

        assertEquals(edited.thumbnailUrl, player.currentMediaItem?.mediaMetadata?.artworkUri.toString())
        assertEquals(42_000, player.currentPosition)
        assertEquals("the same row, only its info has changed", source, player.currentTimeline.getUidOfPeriod(1))
    }
}
