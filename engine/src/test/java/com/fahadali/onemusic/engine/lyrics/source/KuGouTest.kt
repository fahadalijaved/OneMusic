package com.fahadali.onemusic.engine.lyrics.source

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [KuGouSource]'s header and credit stripping. The fixture has the shape KuGou's download serves (an unstamped `[id:]`/`[ti:]`/
 * `[ar:]`/`[al:]`/`[by:]` preamble, then the title restated and two credit lines, stamped, before the first sung word), with a
 * made-up song in it.
 */
class KuGouTest {

    private val fixture = """
        [id:${'$'}00000000]
        [ti:Paper Lanterns]
        [ar:The Made Up Band]
        [al:Paper Lanterns]
        [by:]
        [00:00.00]Paper Lanterns - THE MADE UP BAND
        [00:04.12]Lyrics by：Anna Example/Ben Sample
        [00:08.24]Composed by：Anna Example/Ben Sample/Cleo Placeholder
        [00:12.36]Ooh
        [00:15.90]Paper lanterns over the water
        [00:19.73]Drifting slowly out of sight
        [03:04.12]'Cause I keep on folding more of them
        [03:07.90]Ooh ooh ooh-ooh
    """.trimIndent()

    private fun strip(text: String): String = KuGouSource.stripCredits(text)

    @Test
    fun `drops the unstamped header tags entirely`() {
        val stripped = strip(fixture)
        assertFalse(stripped.contains("[id:"))
        assertFalse(stripped.contains("[ti:"))
        assertFalse(stripped.contains("[by:]"))
    }

    @Test
    fun `cuts everything through the last credit line, title restated and all`() {
        val stripped = strip(fixture)
        assertFalse("title-as-lyric line", stripped.contains("THE MADE UP BAND"))
        assertFalse("Lyrics by credit", stripped.contains("Lyrics by"))
        assertFalse("Composed by credit", stripped.contains("Composed by"))
        assertTrue("first real line survives", stripped.startsWith("[00:12.36]Ooh"))
    }

    @Test
    fun `real sung lines after the header survive untouched`() {
        val stripped = strip(fixture)
        assertTrue(stripped.contains("[00:15.90]Paper lanterns over the water"))
        assertTrue(stripped.contains("[00:19.73]Drifting slowly out of sight"))
    }

    @Test
    fun `the outro is not mistaken for a credit and cut`() {
        assertTrue(strip(fixture).contains("[03:07.90]Ooh ooh ooh-ooh"))
    }

    @Test
    fun `a lyric with no credit block anywhere is left whole`() {
        val clean = "[00:01.00]first line\n[00:05.00]second line"
        assertEquals(clean, strip(clean))
    }

    @Test
    fun `empty input yields empty output`() {
        assertEquals("", strip(""))
    }

    private fun instrumental(text: String): Boolean = KuGouSource.isInstrumentalNotice(text)

    @Test
    fun `the pure-music notice is recognised as no lyrics`() {
        assertTrue(instrumental("[00:00.00]纯音乐，请欣赏"))
        assertTrue(instrumental("[00:00.00]纯音乐,请欣赏"))
        assertTrue(instrumental("[00:00.00]此歌曲为没有填词的纯音乐，请您欣赏"))
    }

    @Test
    fun `real lyrics are not mistaken for the notice`() {
        assertFalse(instrumental(strip(fixture)))
        assertFalse(instrumental("[00:00.00]纯音乐，请欣赏\n[00:05.00]first sung line"))
        assertFalse(instrumental(""))
    }

    @Test
    fun `the notice stamped a character at a time is no lyrics either`() {
        val notice = "此歌曲为没有填词的纯音乐，请您欣赏"
        val words = notice.mapIndexed { i, c -> LyricWord(i * 300L, i * 300L + 300, c.toString()) }
        val lines = listOf(LyricLine(0, notice, words = words))
        assertTrue(KuGouSource.isInstrumentalNotice(lines))
        assertFalse(KuGouSource.isInstrumentalNotice(lines + LyricLine(6000, "first sung line")))
        assertFalse(KuGouSource.isInstrumentalNotice(emptyList()))
    }
}
