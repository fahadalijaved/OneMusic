package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.net.OfflineModeException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * A full phone is not a connection problem: the one thing the listener could fix must be the one thing they are told.
 */
class DownloadStorageFailureTest {

    @Test
    fun `enospc is recognised at any depth of the cause chain`() {
        assertTrue(IOException("write failed: ENOSPC (No space left on device)").isOutOfSpace())
        assertTrue(IOException("wrapped", IllegalStateException("No space left on device")).isOutOfSpace())
        assertTrue(IOException("There is not enough space on the disk").isOutOfSpace())
    }

    @Test
    fun `network failures are not storage failures`() {
        assertFalse(IOException("Connection reset by peer").isOutOfSpace())
        assertFalse(IOException("timeout").isOutOfSpace())
        assertNull(storageFailureMessage(IOException("timeout")))
    }

    @Test
    fun `a storage fault is reported as one`() {
        assertEquals("Not enough free storage to finish this download", storageFailureMessage(IOException("ENOSPC")))
        assertEquals(DownloadFailure.NO_SPACE, failureOf(IOException("wrapped", IOException("ENOSPC"))))
    }

    @Test
    fun `every failure has its kind`() {
        assertEquals(DownloadFailure.NETWORK, failureOf(IOException("Connection reset by peer")))
        assertEquals(DownloadFailure.NETWORK, failureOf(OfflineModeException()))
        assertEquals(DownloadFailure.UNAVAILABLE, failureOf(DownloadUnavailableException("No downloadable audio")))
        assertEquals(DownloadFailure.STORAGE_ACCESS, failureOf(DownloadStorageException("refused")))
        assertEquals(DownloadFailure.STOPPED, failureOf(CancellationException("held")))
        assertEquals(DownloadFailure.UNKNOWN, failureOf(IllegalArgumentException("odd")))
    }
}
