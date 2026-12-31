package com.fahadali.onemusic.ui.player.queue

import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the queue page lists, how long it says is left, and the one move a drop sends. */
class QueuePageTest {
    private fun song(id: String, tier: QueueTier = QueueTier.CONTEXT, length: String? = "3:00", source: String? = null, entry: String? = id) =
        Song(videoId = id, title = id, artist = "Artist", thumbnailUrl = null, durationText = length, queueTier = tier,
            playbackSource = source, queueEntryId = entry)

    private fun kinds(items: List<QueueItem>) = items.map {
        when (it) {
            is QueueItem.Top -> "${it.position}/${it.count}"
            is QueueItem.Row -> "${it.place}:${it.track.song.videoId}"
            QueueItem.NothingNext -> "nothing"
        }
    }

    @Test
    fun `the songs come in running order with no headings between them`() {
        val queue = listOf(song("old"), song("now"), song("mine", QueueTier.USER_QUEUE), song("album"), song("radio", QueueTier.AUTOPLAY))
        assertEquals(
            listOf("HISTORY:old", "NOW:now", "USER:mine", "CONTEXT:album", "AUTOPLAY:radio"),
            kinds(queueItems(splitQueue(queue, 1, showHistory = true))),
        )
        assertEquals(
            listOf("NOW:now", "USER:mine", "CONTEXT:album", "AUTOPLAY:radio"),
            kinds(queueItems(splitQueue(queue, 1))),
        )
    }

    @Test
    fun `only the current song leaves a note under it`() {
        assertEquals(listOf("NOW:a", "nothing"), kinds(queueItems(splitQueue(listOf(song("a")), 0))))
    }

    /** The songs played before count, shown or not. */
    @Test
    fun `the line over the songs says which of how many plays, and in what order`() {
        val queue = listOf(song("old"), song("now"), song("a"), song("b"))
        val snapshot = PlayerSnapshot(connected = true, current = queue[1], currentIndex = 1, queue = queue, shuffle = true)
        for (history in listOf(false, true)) {
            assertEquals(QueueItem.Top(2, 4, shuffled = true), QueuePage.from(snapshot, history).items.first())
        }
    }

    @Test
    fun `nothing queued lists nothing`() {
        assertTrue(queueItems(splitQueue(emptyList(), 0)).isEmpty())
        assertTrue(QueuePage.from(PlayerSnapshot(connected = true), showHistory = true).empty)
    }

    @Test
    fun `the current row says whether it plays`() {
        val tracks = splitQueue(listOf(song("a"), song("b")), 0)
        assertTrue((queueItems(tracks, playing = true)[0] as QueueItem.Row).playing)
        assertFalse((queueItems(tracks, playing = false)[0] as QueueItem.Row).playing)
    }

    @Test
    fun `places say what a row can do`() {
        assertTrue(RowPlace.USER.draggable && RowPlace.CONTEXT.draggable && RowPlace.AUTOPLAY.draggable)
        assertFalse(RowPlace.NOW.draggable || RowPlace.HISTORY.draggable)
        assertFalse(RowPlace.NOW.removable)
        assertTrue(RowPlace.HISTORY.removable && RowPlace.USER.removable)
        assertTrue(RowPlace.CONTEXT.queueable && RowPlace.AUTOPLAY.queueable)
        assertFalse(RowPlace.USER.queueable || RowPlace.HISTORY.queueable || RowPlace.NOW.queueable)
    }

    @Test
    fun `time left is the rest of this song and every song after it`() {
        val queue = listOf(song("old"), song("now", length = "4:00"), song("a", length = "2:30"), song("b", length = null))
        val page = QueuePage.from(
            PlayerSnapshot(connected = true, current = queue[1], currentIndex = 1, queue = queue, durationMs = 240_000),
            showHistory = false,
        )
        assertEquals(3, page.songCount)
        assertEquals(60_000L + 150_000L, page.timeLeftMs(180_000))
        // Past the end of a song (a stale reading) counts as none of it left.
        assertEquals(150_000L, page.timeLeftMs(300_000))
    }

    @Test
    fun `a drop sends one move from the row's index to the index of the row whose place it took`() {
        val queue = listOf(song("now"), song("a"), song("b"), song("c"), song("d"))
        val before = splitQueue(queue, 0).context
        val after = listOf(before[1], before[2], before[0], before[3])
        assertEquals(1 to 3, dropMove(before, after, before[0].key))
        val up = listOf(before[3], before[0], before[1], before[2])
        assertEquals(4 to 1, dropMove(before, up, before[3].key))
        assertNull(dropMove(before, before, before[1].key))
        assertNull(dropMove(before, after.dropLast(1), before[0].key))
    }
}
