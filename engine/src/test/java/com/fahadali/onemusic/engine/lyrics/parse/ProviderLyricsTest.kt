package com.fahadali.onemusic.engine.lyrics.parse

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricSyllable
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sources OneMusic asks, and lyrics text in the shapes they and tagged files hand it over in. Made-up words throughout. */
class ProviderLyricsTest {

    @Test
    fun `five network sources are offered and the file's own lyrics are not among them`() {
        assertEquals(
            listOf(LyricsSource.YOUTUBE_MUSIC, LyricsSource.LRCLIB, LyricsSource.LRC_RED, LyricsSource.KUGOU, LyricsSource.NETEASE),
            LyricsSource.offered,
        )
        assertTrue(LyricsSource.EMBEDDED !in LyricsSource.offered)
        assertEquals(listOf("youtube_music", "lrclib"), LyricsSource.DEFAULT_WORDS)
    }

    @Test
    fun `each source keeps its stable word`() {
        assertEquals(
            listOf("embedded", "youtube_music", "lrclib", "lrc_red", "kugou", "netease"),
            LyricsSource.entries.map { it.word },
        )
        LyricsSource.entries.forEach { assertEquals(it, LyricsSource.of(it.word)) }
        assertNull(LyricsSource.of("a_source_from_the_future"))
    }

    @Test
    fun `the setting turns sources on in its order and ignores what it does not know`() {
        assertEquals(
            listOf(LyricsSource.LRCLIB, LyricsSource.YOUTUBE_MUSIC),
            LyricsSource.enabled(listOf("lrclib", "gone_source", "youtube_music", "lrclib", "embedded")),
        )
        assertEquals(emptyList<LyricsSource>(), LyricsSource.enabled(emptyList()))
    }

    @Test
    fun `the settings list puts the sources turned on first and the rest after them`() {
        assertEquals(
            listOf(LyricsSource.KUGOU, LyricsSource.YOUTUBE_MUSIC, LyricsSource.LRCLIB, LyricsSource.LRC_RED, LyricsSource.NETEASE),
            LyricsSource.ordered(listOf("kugou", "youtube_music")),
        )
    }

    @Test
    fun `json wrapped TTML keeps its word timing`() {
        val raw = """{"content":"<tt><body><div><p begin=\"1.0\" end=\"2.0\"><span begin=\"1.0\" end=\"1.4\">sing </span><span begin=\"1.4\" end=\"2.0\">along</span></p></div></body></tt>"}"""
        val line = ProviderText.parse(raw)!!.single { !it.isGap }
        assertEquals("sing along", line.text)
        assertEquals(2, line.words.size)
        assertEquals(2_000L, line.words.last().endMs)
    }

    @Test
    fun `escaped TTML is unescaped before it is read`() {
        val raw = "&lt;tt&gt;&lt;body&gt;&lt;div&gt;&lt;p begin=&quot;1.0&quot;&gt;a quiet line&lt;/p&gt;&lt;/div&gt;&lt;/body&gt;&lt;/tt&gt;"
        assertEquals("a quiet line", ProviderText.parse(raw)!!.single { !it.isGap }.text)
    }

    @Test
    fun `lrc inside a json envelope is read as lrc`() {
        val raw = """{"data":{"syncedLyrics":"[00:01.00]first made-up line\n[00:03.00]second made-up line"}}"""
        assertEquals(listOf("first made-up line", "second made-up line"), ProviderText.parse(raw)!!.map { it.text })
    }

    @Test
    fun `plain words are lines with no time, minus header tags`() {
        val lines = ProviderText.parse("[ar:Somebody]\nfirst line\n\nsecond line")!!
        assertEquals(listOf("first line", "second line"), lines.map { it.text })
        assertTrue(lines.all { it.timeMs == 0L })
    }

    @Test
    fun `an error envelope or a not-found notice is no lyrics`() {
        assertNull(ProviderText.parse("""{"error":"not found"}"""))
        assertNull(ProviderText.parse("Lyrics not found"))
        assertNull(ProviderText.parse("   "))
        assertNull(ProviderText.parse("<html><body>blocked</body></html>"))
    }

    @Test
    fun `YouTube nested text objects are traversed without crashing`() {
        assertEquals(listOf("Lyrics"), Json.parseToJsonElement("""{"text":{"runs":[{"text":"Lyrics"}]}}""").youtubeStrings())
        assertEquals(listOf("a", "b"), Json.parseToJsonElement("""{"runs":[{"text":"a"},{"text":"b"}]}""").youtubeStrings())
    }

    // ---- Syllables through a file and back -------------------------------------

    private val harborSyllables = listOf(LyricSyllable(31_839, 31_996, 0, 1), LyricSyllable(31_996, 32_529, 1, 6))

    @Test
    fun `enhanced lrc with no spaces anywhere keeps a word per stamp`() {
        val line = EnhancedLrc.parse("[00:01.00]<00:01.00>we<00:01.20>walk<00:01.50>on<00:02.00>").single { !it.isGap }
        assertEquals(listOf("we", "walk", "on"), line.words.map { it.text })
        assertEquals("we walk on", line.text)
    }

    @Test
    fun `downloaded lyrics keep their syllables`() {
        val lines = listOf(
            LyricLine(
                timeMs = 31_498,
                text = "grey harbor",
                words = listOf(LyricWord(31_498, 31_839, "grey"), LyricWord(31_839, 32_529, "harbor", harborSyllables)),
            ),
            LyricLine(
                timeMs = 40_000,
                text = "harbor",
                words = listOf(
                    LyricWord(40_000, 40_690, "harbor", harborSyllables.map { it.copy(startMs = it.startMs + 8_161, endMs = it.endMs + 8_161) }),
                ),
            ),
        )
        val back = Lrc.parse(lines.toEnhancedLrc()).filterNot { it.isGap }
        assertEquals(listOf("grey harbor", "harbor"), back.map { it.text })
        assertEquals(listOf("grey", "harbor"), back[0].words.map { it.text })
        // Stamps are written in centiseconds, so times come back to the 10 ms.
        assertEquals(listOf(LyricSyllable(31_830, 31_990, 0, 1), LyricSyllable(31_990, 32_520, 1, 6)), back[0].words[1].syllables)
        // One split word alone on its line still comes back as one word.
        assertEquals(listOf("harbor"), back[1].words.map { it.text })
        assertEquals(2, back[1].words[0].syllables.size)
    }

    @Test
    fun `a line sung from the other side keeps its side through a file`() {
        val lines = listOf(
            LyricLine(
                timeMs = 1_000,
                text = "your turn",
                words = listOf(LyricWord(1_000, 1_400, "your"), LyricWord(1_400, 2_000, "turn")),
                alignment = com.fahadali.onemusic.engine.lyrics.LyricAlignment.End,
            ),
        )
        val back = Lrc.parse(lines.toEnhancedLrc()).single { !it.isGap }
        assertEquals(com.fahadali.onemusic.engine.lyrics.LyricAlignment.End, back.alignment)
        assertEquals("your turn", back.text)
    }

    @Test
    fun `the word lyrics field keeps its name`() {
        assertEquals("ONEMUSIC_LYRICS", WORD_LYRICS_FIELD)
    }
}
