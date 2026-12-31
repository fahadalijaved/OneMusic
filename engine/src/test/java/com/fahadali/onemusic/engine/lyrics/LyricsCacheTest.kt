package com.fahadali.onemusic.engine.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What [LyricsCache] keeps, for how long, and what it never keeps. Made-up words. */
class LyricsCacheTest {

    @get:Rule val folder = TemporaryFolder()

    private var now = 1_000_000_000L
    private val dir by lazy { File(folder.root, "lyrics") }
    private val cache by lazy { LyricsCache(dir, clock = { now }) }

    private val wordLine = LyricLine(
        timeMs = 1_000,
        text = "grey harbor",
        words = listOf(
            LyricWord(1_000, 1_300, "grey"),
            LyricWord(1_300, 2_000, "harbor", listOf(LyricSyllable(1_300, 1_400, 0, 1), LyricSyllable(1_400, 2_000, 1, 6))),
        ),
        sungUntilMs = 2_100,
        background = LyricLine(1_500, "(harbor)", listOf(LyricWord(1_500, 2_200, "(harbor)"))),
        alignment = LyricAlignment.End,
    )

    private val found = LyricsResult.Found(
        source = LyricsSource.LRC_RED,
        lines = listOf(wordLine, LyricLine(3_000, "a plain timed line")),
        others = mapOf(LyricsSource.LRCLIB to ProviderState.FOUND, LyricsSource.KUGOU to ProviderState.NOT_FETCHED),
    )

    @Test
    fun `lyrics come back whole, words, syllables, echo and side included`() {
        cache.write("yt:abc", found)
        val read = cache.read("yt:abc") as LyricsCache.Entry.Found
        assertEquals(found, read.result)
        assertEquals(LyricsSync.WORD, read.result.sync)
    }

    @Test
    fun `the file is named after a hash of the key, not the key`() {
        cache.write("local:content://media/external/audio/media/42:187", found)
        val name = dir.listFiles()!!.single().name
        assertTrue(name, Regex("[0-9a-f]{64}\\.json").matches(name))
    }

    @Test
    fun `lyrics are kept for 30 days`() {
        cache.write("yt:abc", found)
        now += LyricsCache.FOUND_TTL_MS
        assertTrue(cache.read("yt:abc") is LyricsCache.Entry.Found)
        now += 1
        assertNull(cache.read("yt:abc"))
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun `a song no source had is remembered for 3 days`() {
        cache.write("yt:abc", LyricsResult.NotFound(listOf(LyricsSource.YOUTUBE_MUSIC, LyricsSource.LRCLIB)))
        val read = cache.read("yt:abc") as LyricsCache.Entry.NotFound
        assertEquals(listOf(LyricsSource.YOUTUBE_MUSIC, LyricsSource.LRCLIB), read.tried)
        now += LyricsCache.NOT_FOUND_TTL_MS + 1
        assertNull(cache.read("yt:abc"))
    }

    @Test
    fun `offline and failed answers are never kept`() {
        cache.write("yt:abc", LyricsResult.Offline)
        cache.write("yt:def", LyricsResult.Error)
        assertNull(cache.read("yt:abc"))
        assertNull(cache.read("yt:def"))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a file that does not parse or is from another schema reads as absent`() {
        cache.write("yt:abc", found)
        val file = dir.listFiles()!!.single()
        file.writeText("{not json")
        assertNull(cache.read("yt:abc"))
        cache.write("yt:abc", found)
        val stored = dir.listFiles()!!.single()
        stored.writeText(stored.readText().replace("\"schemaVersion\":1", "\"schemaVersion\":99"))
        assertNull(cache.read("yt:abc"))
    }

    @Test
    fun `search again forgets the song`() {
        cache.write("yt:abc", found)
        cache.remove("yt:abc")
        assertNull(cache.read("yt:abc"))
    }

    @Test
    fun `the trim drops the least recently read songs past the cap`() {
        cache.write("yt:old", found)
        val oldFile = dir.listFiles()!!.single()
        cache.write("yt:new", found)
        val newFile = dir.listFiles()!!.single { it != oldFile }
        oldFile.setLastModified(1_000_000L)
        newFile.setLastModified(5_000_000L)
        File(dir, "leftover.json.tmp").writeText("partial")

        // Room for one: the one read last stays.
        LyricsCache(dir, clock = { now }, maxBytes = newFile.length()).trim()
        assertTrue(cache.read("yt:new") is LyricsCache.Entry.Found)
        assertNull(cache.read("yt:old"))
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
}
