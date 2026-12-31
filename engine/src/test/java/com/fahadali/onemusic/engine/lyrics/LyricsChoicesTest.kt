package com.fahadali.onemusic.engine.lyrics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Per-song offsets and picked sources: kept, capped, and written once a burst of changes settles. */
class LyricsChoicesTest {

    @get:Rule val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, LyricsChoices.FILE_NAME) }
    private var now = 1_000L

    private fun TestScope.choices(scope: CoroutineScope = backgroundScope) =
        LyricsChoices(file, scope, StandardTestDispatcher(testScheduler), clock = { now })

    @Test
    fun `an offset and a source are kept per song and read back`() = runTest {
        val choices = choices()
        choices.setOffset("yt:abc", 250)
        choices.setSource("yt:abc", LyricsSource.LRCLIB)
        choices.setOffset("yt:def", -9_000)
        assertEquals(250, choices.offsetOf("yt:abc"))
        assertEquals(LyricsSource.LRCLIB, choices.sourceOf("yt:abc"))
        // Held to the slider's range.
        assertEquals(-5_000, choices.offsetOf("yt:def"))
        assertNull(choices.sourceOf("yt:def"))
        choices.flush()

        val again = choices()
        again.load()
        assertEquals(250, again.offsetOf("yt:abc"))
        assertEquals(LyricsSource.LRCLIB, again.sourceOf("yt:abc"))
        assertEquals(-5_000, again.offsetOf("yt:def"))
    }

    @Test
    fun `a burst of changes is written once, a second after the last`() = runTest {
        val choices = choices()
        choices.load()
        for (ms in 10..200 step 10) {
            choices.setOffset("yt:abc", ms)
            advanceTimeBy(100)
        }
        runCurrent()
        assertFalse(file.exists())
        advanceTimeBy(LyricsChoices.WRITE_DELAY_MS)
        runCurrent()
        assertTrue(file.exists())
        assertTrue(file.readText().contains("\"offsetMs\":200"))
        assertTrue(file.readText().contains("\"schemaVersion\":1"))
    }

    @Test
    fun `setting both back to automatic forgets the song`() = runTest {
        val choices = choices()
        choices.setOffset("yt:abc", 300)
        choices.setOffset("yt:abc", null)
        assertTrue(choices.songs.value.isEmpty())
        choices.setSource("yt:abc", LyricsSource.KUGOU)
        choices.forget("yt:abc")
        assertNull(choices.sourceOf("yt:abc"))
    }

    @Test
    fun `past the cap the songs changed longest ago go first`() = runTest {
        val choices = choices()
        for (i in 0 until LyricsChoices.MAX_SONGS) {
            now = 1_000L + i
            choices.setOffset("yt:$i", 100)
        }
        now = 1_000_000L
        choices.setOffset("yt:newest", 100)
        assertEquals(LyricsChoices.MAX_SONGS, choices.songs.value.size)
        assertNull(choices.offsetOf("yt:0"))
        assertEquals(100, choices.offsetOf("yt:1"))
        assertEquals(100, choices.offsetOf("yt:newest"))
    }

    @Test
    fun `a source the app no longer knows reads as automatic`() = runTest {
        file.parentFile!!.mkdirs()
        file.writeText("""{"schemaVersion":1,"songs":{"yt:abc":{"source":"retired_source","offsetMs":120,"at":5}}}""")
        val choices = choices()
        choices.load()
        assertNull(choices.sourceOf("yt:abc"))
        assertEquals(120, choices.offsetOf("yt:abc"))
    }
}
