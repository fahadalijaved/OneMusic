package com.fahadali.onemusic.engine.download

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadDuplicateTest {

    private val saved = mapOf("song-1" to "content://media/external/audio/media/1")

    @Test
    fun `existing saved file suppresses duplicate enqueue`() {
        assertTrue(DownloadPlanner.alreadyDownloaded(saved, "song-1") { true })
    }

    @Test
    fun `missing saved file allows re-download`() {
        assertFalse(DownloadPlanner.alreadyDownloaded(saved, "song-1") { false })
    }

    @Test
    fun `unknown id is not a duplicate`() {
        assertFalse(DownloadPlanner.alreadyDownloaded(saved, "other") { true })
    }
}
