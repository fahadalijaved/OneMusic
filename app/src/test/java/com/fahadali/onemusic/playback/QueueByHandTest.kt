package com.fahadali.onemusic.playback

import android.os.Looper
import com.fahadali.onemusic.engine.model.QueueEntryIdentity
import com.fahadali.onemusic.engine.playback.queueEntryId
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Rows dragged and swiped away in a long list: as the rest of it comes in, no song comes twice and none that was taken out comes back. */
class QueueByHandTest : LongListOnTheService() {

    private val rows: List<String> get() = (0 until held).map { session.player.getMediaItemAt(it).mediaId }

    /** Plays on song by song until the list has come in to its end, and tells every song that was played or is still to come. */
    private fun playThrough(): List<String> {
        val heard = mutableListOf(checkNotNull(session.player.currentMediaItem).mediaId)
        while (session.player.hasNextMediaItem()) {
            val before = session.player.currentMediaItem
            session.player.seekToNextMediaItem()
            until("the next song") { session.player.currentMediaItem !== before }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            heard += checkNotNull(session.player.currentMediaItem).mediaId
            check(heard.size <= songs.size * 2) { "it never ends: $heard" }
        }
        return heard
    }

    private val ids = songs.map { it.videoId }

    @Test
    fun aRowDraggedUpPlaysOnceAndWhereItWasPut() {
        run { actions.moveQueueRow(8, 2) }
        until("moved") { rows[2] == ids[8] }
        assertEquals(ids.toMutableList().apply { add(2, removeAt(8)) }, playThrough())
    }

    @Test
    fun aRowDraggedDownPlaysOnceAndWhereItWasPut() {
        run { actions.moveQueueRow(1, 6) }
        until("moved") { rows[6] == ids[1] }
        assertEquals(ids.toMutableList().apply { add(6, removeAt(1)) }, playThrough())
    }

    @Test
    fun aRowSwipedAwayStaysAway() {
        assertTrue(run { actions.removeWithUndo(3, songs[3].copy(queueEntryId = session.player.getMediaItemAt(3).queueEntryId)) })
        assertFalse(ids[3] in rows)
        assertEquals(ids - ids[3], playThrough())
    }

    @Test
    fun undoPutsASwipedRowBackOnce() {
        run { actions.removeWithUndo(3, songs[3].copy(queueEntryId = session.player.getMediaItemAt(3).queueEntryId)) }
        until("the undo is offered") { undo != null }
        assertTrue(run { actions.undo(checkNotNull(undo).token) })
        assertEquals(ids, playThrough())
    }

    @Test
    fun rowsPickedInAPlainQueueAreTakenOutToo() {
        assertTrue(run { actions.playSongs(songs.take(6), 0) })
        until("the short queue") { held == 6 }
        val picked = listOf(2, 4).map { QueueEntryIdentity(ids[it], session.player.getMediaItemAt(it).queueEntryId, 0) }
        assertTrue(run { actions.removeEntriesWithUndo(picked) })
        assertEquals(listOf(0, 1, 3, 5).map(ids::get), rows)
    }
}
