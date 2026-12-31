package com.fahadali.onemusic.ui.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The storage card's bar and line: the downloads' part, everything used, and when it is bound again. */
class StorageBarTest {

    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    @Test
    fun theBarShowsTheDownloadsThenEverythingUsed() {
        val numbers = StorageBar.Numbers(downloads = 16 * gb, songCache = 2 * gb, free = 64 * gb, total = 128 * gb)
        assertEquals(125, numbers.progress)
        assertEquals(500, numbers.secondary)
    }

    @Test
    fun aFewMegabytesStillShowAsASliver() {
        val numbers = StorageBar.Numbers(downloads = 3 * mb, songCache = 0, free = 100 * gb, total = 128 * gb)
        assertEquals(StorageBar.MIN_SLIVER, numbers.progress)
        assertTrue(numbers.secondary >= numbers.progress)
        assertEquals(0, StorageBar.Numbers(0, 0, 100 * gb, 128 * gb).progress)
    }

    @Test
    fun usedIsNeverLessThanTheDownloadsAndTheCache() {
        // The volume says more is free than the downloads leave (another volume, a stale reading): the bar still adds up.
        val numbers = StorageBar.Numbers(downloads = 40 * gb, songCache = 10 * gb, free = 120 * gb, total = 128 * gb)
        assertEquals(390, numbers.secondary)
        assertEquals(0, StorageBar.Numbers(1 * gb, 0, 0, 0).secondary)
    }

    @Test
    fun itBindsAgainOnlyForAMegabyteOrMore() {
        val a = StorageBar.Numbers(gb, 0, 10 * gb, 128 * gb)
        assertFalse(a.differsFrom(a.copy(downloads = gb + 1000)))
        assertTrue(a.differsFrom(a.copy(free = 10 * gb - mb)))
        assertTrue(a.differsFrom(null))
    }

    @Test
    fun theLineSaysEachPart() {
        val text = object : DownloadText {}
        assertEquals(
            "●\u00A0Downloads 1.4 GB \u2003●\u00A0Other 640 MB\n22.3 GB free",
            text.storageLine((1.4 * gb).toLong(), 640 * mb, (22.3 * gb).toLong()),
        )
        // The grey is everything used but the downloads: the song cache, other apps and the system.
        val numbers = StorageBar.Numbers(downloads = 16 * gb, songCache = 2 * gb, free = 64 * gb, total = 128 * gb)
        assertEquals(48 * gb, numbers.other)
        assertEquals("7.1 MB", Sizes.short((7.1 * mb).toLong()))
    }
}
