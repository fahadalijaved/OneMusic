package com.fahadali.onemusic.engine.playback

import androidx.media3.common.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QueueEditorRulesTest {

    private fun item(id: String) = MediaItem.Builder().setMediaId(id).build()

    @Test
    fun anUndoIsOfferedOnlyWhileTheQueueStillHoldsWhatWasLeftInOrder() {
        val a = item("a")
        val b = item("b")
        val c = item("c")
        assertTrue(QueueEditor.isSubsequence(listOf(a, c), listOf(a, b, c)))
        assertTrue(QueueEditor.isSubsequence(emptyList(), listOf(a)))
        assertFalse("reordered since", QueueEditor.isSubsequence(listOf(c, a), listOf(a, b, c)))
        assertFalse("the same song, a different row", QueueEditor.isSubsequence(listOf(item("a")), listOf(a, b)))
    }

    @Test
    fun bulkRowsAreReadFromTheirParallelArrays() {
        val rows = QueueEditor.queueEntryIdentities(
            mediaIds = listOf("a", "b"),
            entryIds = listOf("e1", ""),
            hasEntryIds = booleanArrayOf(true, false),
            occurrences = intArrayOf(0, 1),
        )!!
        assertEquals(2, rows.size)
        assertEquals("e1", rows[0].queueEntryId)
        assertNull(rows[1].queueEntryId)
        assertEquals(1, rows[1].occurrence)
    }

    @Test
    fun badBulkArraysAreRefused() {
        assertNull(QueueEditor.queueEntryIdentities(listOf("a"), listOf("e", "f"), booleanArrayOf(true), intArrayOf(0)))
        assertNull(QueueEditor.queueEntryIdentities(listOf("a"), listOf(""), booleanArrayOf(true), intArrayOf(0)))
        assertNull(QueueEditor.queueEntryIdentities(listOf(" "), listOf(""), booleanArrayOf(false), intArrayOf(0)))
        assertNull(QueueEditor.queueEntryIdentities(listOf("a"), listOf(""), booleanArrayOf(false), intArrayOf(-1)))
        assertNull(QueueEditor.queueEntryIdentities(emptyList(), emptyList(), booleanArrayOf(), intArrayOf()))
    }

    @Test
    fun effectSessionsAreAdvertisedOnlyWhilePlaying() {
        assertTrue(AudioEffectSession.shouldAdvertise(true, androidx.media3.common.Player.STATE_READY, 42))
        assertFalse(AudioEffectSession.shouldAdvertise(false, androidx.media3.common.Player.STATE_READY, 42))
        assertFalse(AudioEffectSession.shouldAdvertise(true, androidx.media3.common.Player.STATE_ENDED, 42))
        assertFalse(AudioEffectSession.shouldAdvertise(true, androidx.media3.common.Player.STATE_READY, 0))
    }
}
