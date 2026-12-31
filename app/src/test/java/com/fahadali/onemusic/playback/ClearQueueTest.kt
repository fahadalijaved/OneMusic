package com.fahadali.onemusic.playback

import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * Clear in the queue, on the playback service itself: a long list, of which the player holds only the next stretch, is gone for good
 * and not only for as far as the player had it, and Undo brings all of it back.
 */
class ClearQueueTest : LongListOnTheService() {

    @Test
    fun theRestOfALongListStaysAway() {
        assertTrue("only a stretch is held", upcoming < songs.size - 1)
        assertTrue(run { actions.clearUpcomingWithUndo() })
        assertEquals(0, upcoming)
        assertEquals("Song 0", session.player.currentMediaItem?.mediaMetadata?.title.toString())

        // The list does not come back in with the next song.
        run { actions.addToQueue(songs[40], next = false) }
        until("queued") { upcoming == 1 }
        session.player.seekToNextMediaItem()
        until("on to it") { session.player.currentMediaItem?.mediaId == songs[40].videoId }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(0, upcoming)
    }

    @Test
    fun undoBringsAllOfItBack() {
        val before = upcoming
        run { actions.clearUpcomingWithUndo() }
        until("the undo is offered") { undo != null }
        val token = checkNotNull(undo).token
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        assertNotNull("and holds", undo)
        assertTrue(run { actions.undo(token) })
        assertEquals(before, upcoming)
        assertNull(undo)

        // The list goes on past what was held then.
        session.player.seekTo(20, 0)
        until("more of it comes in") { (0 until held).any { session.player.getMediaItemAt(it).mediaId == songs[before + 5].videoId } }
    }
}
