package com.fahadali.onemusic.engine.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DownloadStoreSpaceTest {

    @Test
    fun `insufficient storage raises a distinct error instead of a network error`() {
        val error = assertThrows(DownloadStore.InsufficientSpaceException::class.java) {
            DownloadStore.requireFreeSpace(availableBytes = 1024, minimumBytes = 64 * 1024 * 1024)
        }
        assertEquals(true, error.message?.contains("Not enough free storage"))
        assertEquals(DownloadFailure.NO_SPACE, failureOf(error))
    }

    @Test
    fun `sufficient storage passes`() {
        DownloadStore.requireFreeSpace(availableBytes = 64 * 1024 * 1024, minimumBytes = 64 * 1024 * 1024)
    }

    @Test
    fun `the default minimum is 64 MB`() {
        assertEquals(64L * 1024 * 1024, DownloadStore.MIN_FREE_BYTES)
        assertThrows(DownloadStore.InsufficientSpaceException::class.java) {
            DownloadStore.requireFreeSpace(DownloadStore.MIN_FREE_BYTES - 1)
        }
    }
}
