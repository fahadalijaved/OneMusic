package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.lyrics.parse.EnhancedLrc
import com.fahadali.onemusic.engine.lyrics.parse.Ttml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Word and syllable timing, as each format states it, and the sweep's arithmetic over it. Made-up words throughout. */
class WordSyncTest {

    private fun List<LyricLine>.sung() = filterNot { it.isGap }

    // ---- TTML, word timed ----------------------------------------------------

    private val ttml = """
        <tt xmlns="http://www.w3.org/ns/ttml" itunes:timing="Word" xml:lang="en">
          <body dur="3:21.570">
            <div begin="27.395" end="32.529" itunes:songPart="Verse">
              <p begin="27.395" end="28.960" itunes:key="L1" ttm:agent="v1">
                <span begin="27.395" end="27.549">we</span> <span begin="27.549" end="27.740">walk</span> <span begin="27.740" end="28.077">the</span> <span begin="28.077" end="28.960">pier</span>
              </p>
              <p begin="30.189" end="32.529" itunes:key="L2" ttm:agent="v1">
                <span begin="30.189" end="30.396">grey</span> <span begin="31.839" end="31.996">h</span><span begin="31.996" end="32.529">arbor</span>
              </p>
            </div>
          </body>
        </tt>
    """.trimIndent()

    @Test
    fun `reads word timings out of ttml`() {
        val lines = Ttml.parse(ttml).sung()
        assertEquals(2, lines.size)
        assertEquals("we walk the pier", lines[0].text)
        assertEquals(27_395L, lines[0].timeMs)
        assertTrue(lines[0].isWordSynced)
        assertEquals(listOf("we", "walk", "the", "pier"), lines[0].words.map { it.text })
        assertEquals(27_549L, lines[0].words[0].endMs)
        assertEquals(28_960L, lines[0].endMs)
    }

    @Test
    fun `merges adjacent spans with no space between them into one word`() {
        val line = Ttml.parse(ttml).sung()[1]
        assertEquals("grey harbor", line.text)
        assertEquals(listOf("grey", "harbor"), line.words.map { it.text })
        val harbor = line.words[1]
        assertEquals(31_839L, harbor.startMs)
        assertEquals(32_529L, harbor.endMs)
    }

    @Test
    fun `skips translations and hangs background vocals under the lead`() {
        val line = Ttml.parse(
            """
            <tt><body><div>
              <p begin="1.0" end="2.0">
                <span begin="1.0" end="2.0">hello</span>
                <span ttm:role="x-bg" begin="1.5" end="2.4"><span begin="1.5" end="2.4">(ooh)</span></span>
                <span ttm:role="x-translation" xml:lang="es">hola</span>
              </p>
            </div></body></tt>
            """.trimIndent(),
        ).sung().single()
        assertEquals("hello", line.text)
        assertEquals("(ooh)", line.background?.text)
        assertEquals(1_500L, line.background?.timeMs)
        assertTrue(line.background!!.isWordSynced)
        assertEquals(2_400L, line.endMs)
    }

    @Test
    fun `reads a background vocal that is one timed span`() {
        val line = Ttml.parse(
            """
            <tt><body><div>
              <p begin="1.0" end="2.0">
                <span begin="1.0" end="2.0">hello</span>
                <span ttm:role="x-bg" begin="1.5" end="2.0">(ooh)</span>
              </p>
            </div></body></tt>
            """.trimIndent(),
        ).sung().single()
        assertEquals("hello", line.text)
        assertEquals("(ooh)", line.background?.text)
    }

    @Test
    fun `falls back to plain text for line-synced ttml`() {
        val line = Ttml.parse("""<tt><body><div><p begin="00:12.50">just a line</p></div></body></tt>""").sung().single()
        assertEquals("just a line", line.text)
        assertEquals(12_500L, line.timeMs)
        assertTrue(line.words.isEmpty())
    }

    private val duet = """
        <tt xmlns="http://www.w3.org/ns/ttml">
          <head><metadata>
            <ttm:agent type="person" xml:id="v1"/>
            <ttm:agent type="person" xml:id="v2"/>
            <ttm:agent type="group" xml:id="v1000"/>
          </metadata></head>
          <body><div>
            <p begin="1.0" end="2.0" ttm:agent="v1">mine</p>
            <p begin="2.0" end="3.0" ttm:agent="v2">yours</p>
            <p begin="3.0" end="4.0" ttm:agent="v2">still yours</p>
            <p begin="4.0" end="5.0" ttm:agent="v1">mine again</p>
            <p begin="5.0" end="6.0" ttm:agent="v1000">both of us</p>
          </div></body>
        </tt>
    """.trimIndent()

    @Test
    fun `lays a duet out on alternating sides`() {
        assertEquals(
            listOf(LyricAlignment.Start, LyricAlignment.End, LyricAlignment.End, LyricAlignment.Start, LyricAlignment.Start),
            Ttml.parse(duet).sung().map { it.alignment },
        )
    }

    @Test
    fun `a song with one voice is all on one side`() {
        assertEquals(listOf(LyricAlignment.Start, LyricAlignment.Start), Ttml.parse(ttml).sung().map { it.alignment })
    }

    @Test
    fun `a song that would land entirely on the right is flipped back`() {
        val sides = Ttml.parse(
            """
            <tt><head><metadata><ttm:agent type="other" xml:id="v2"/></metadata></head>
            <body><div>
              <p begin="1.0" end="2.0" ttm:agent="v2">one</p>
              <p begin="2.0" end="3.0" ttm:agent="v2">two</p>
            </div></body></tt>
            """.trimIndent(),
        ).sung().map { it.alignment }
        assertEquals(listOf(LyricAlignment.Start, LyricAlignment.Start), sides)
    }

    @Test
    fun `a voice declared as a group stays left and does not start the alternation`() {
        val sides = lineAlignments(listOf("v1", "v2", "v1"), mapOf("v1" to "group", "v2" to "person"))
        assertEquals(listOf(LyricAlignment.Start, LyricAlignment.Start, LyricAlignment.Start), sides)
    }

    @Test
    fun `lines naming no voice stay on one side`() {
        assertEquals(listOf(LyricAlignment.Start, LyricAlignment.Start), lineAlignments(listOf(null, null), emptyMap()))
    }

    @Test
    fun `parses every ttml clock shape`() {
        assertEquals(27_395L, Ttml.time("27.395"))
        assertEquals(65_200L, Ttml.time("1:05.20"))
        assertEquals(3_723_400L, Ttml.time("1:02:03.4"))
        assertEquals(1_500L, Ttml.time("1.5s"))
        assertEquals(250L, Ttml.time("250ms"))
        assertNull(Ttml.time(""))
        assertNull(Ttml.time(null))
    }

    @Test
    fun `bad xml yields nothing rather than throwing`() {
        assertEquals(emptyList<LyricLine>(), Ttml.parse("<tt><body><p begin="))
    }

    @Test
    fun `a document that asks for an outside entity is not resolved`() {
        val hostile = """<?xml version="1.0"?><!DOCTYPE tt [<!ENTITY x SYSTEM "file:///etc/passwd">]>""" +
            """<tt><body><div><p begin="1.0">&x;</p></div></body></tt>"""
        assertTrue(Ttml.parse(hostile).none { "root" in it.text })
    }

    // ---- Enhanced LRC --------------------------------------------------------

    @Test
    fun `reads word timings out of enhanced lrc`() {
        val lines = EnhancedLrc.parse(
            """
            [00:27.39]<00:27.39>we <00:27.54>walk <00:27.74>the <00:28.07>pier
            [00:30.18]<00:30.18>on <00:30.39>our <00:30.64>own
            """.trimIndent(),
        ).sung()
        assertEquals(2, lines.size)
        assertEquals("we walk the pier", lines[0].text)
        assertEquals(listOf("we", "walk", "the", "pier"), lines[0].words.map { it.text })
        // Only starts are written down, so a word ends where the next begins...
        assertEquals(27_540L, lines[0].words[0].endMs)
        // ...and the last word of a line ends where the next line starts.
        assertEquals(30_180L, lines[0].words.last().endMs)
    }

    @Test
    fun `plain lrc is left for the line-synced parser`() {
        assertEquals(
            emptyList<LyricLine>(),
            EnhancedLrc.parse("[00:12.00] no word stamps here\n[00:15.00] none here either"),
        )
    }

    @Test
    fun `decodes html entities`() {
        val line = EnhancedLrc.parse("[00:01.00]<00:01.00>don&#x27;t <00:01.50>wait").sung().single()
        assertEquals("don't wait", line.text)
    }

    @Test
    fun `does not double-decode an escaped ampersand`() {
        assertEquals("&#x27;", EnhancedLrc.decodeEntities("&amp;#x27;"))
    }

    // ---- Instrumental breaks -------------------------------------------------

    /** Line-synced lines, each with the end its source stated (or none). */
    private fun lineSynced(vararg rows: Triple<Long, Long?, String>): List<LyricLine> =
        rows.map { (time, duration, text) -> LyricLine(time, text, sungUntilMs = duration?.let { time + it }) }
            .withInstrumentalGaps()

    /** Ten seconds between stamps is one line sung over ten seconds, not a ten-second break: only the intro is marked. */
    @Test
    fun `a slowly sung line-synced song gets no break between its lines`() {
        val lines = lineSynced(
            Triple(19_740L, 10_020L, "a long first line drawn out slowly"),
            Triple(29_760L, 9_910L, "a second line just as slow"),
            Triple(39_670L, 10_000L, "and a third to close it"),
        )
        assertEquals(1, lines.count { it.isGap })
        assertTrue(lines.first().isGap)
        assertEquals(3, lines.sung().size)
    }

    /** A break stamped at the same millisecond as a line would shadow it forever: the cursor takes the last line whose stamp passed. */
    @Test
    fun `no break ever shares a stamp with the line it follows`() {
        val lines = lineSynced(
            Triple(19_740L, 10_020L, "one"),
            Triple(29_760L, 9_910L, "two"),
            Triple(39_670L, 10_000L, "three"),
        )
        val sungStamps = lines.sung().map { it.timeMs }.toSet()
        assertEquals(emptyList<LyricLine>(), lines.filter { it.isGap && it.timeMs in sungStamps })
    }

    @Test
    fun `a line-synced source with no durations gets no synthesised breaks`() {
        val lines = lineSynced(Triple(1_000L, null, "one"), Triple(20_000L, null, "two"))
        assertEquals(0, lines.count { it.isGap })
    }

    @Test
    fun `a stated line end short of the next stamp is marked as a break`() {
        val lines = lineSynced(Triple(1_000L, 2_000L, "before the solo"), Triple(30_000L, 2_000L, "after the solo"))
        assertEquals(3_000L, lines.single { it.isGap && it.timeMs > 0 }.timeMs)
    }

    @Test
    fun `line-synced ttml takes its break from the paragraph end`() {
        val lines = Ttml.parse(
            """
            <tt><body><div>
              <p begin="1.0" end="3.0">before the solo</p>
              <p begin="30.0" end="32.0">after the solo</p>
            </div></body></tt>
            """.trimIndent(),
        )
        assertEquals(2, lines.sung().size)
        assertEquals(3_000L, lines.single { it.isGap && it.timeMs > 0 }.timeMs)
    }

    // ---- The sweep's own arithmetic -----------------------------------------

    private val line = LyricLine(
        timeMs = 1_000,
        text = "one two",
        words = listOf(LyricWord(1_000, 1_500, "one"), LyricWord(2_000, 2_400, "two")),
    )

    @Test
    fun `reveal runs across a word over that word's own span`() {
        assertEquals(0f, line.revealedChars(500), 0.01f)
        assertEquals(0f, line.revealedChars(1_000), 0.01f)
        assertEquals(1.5f, line.revealedChars(1_250), 0.01f)
        assertEquals(3f, line.revealedChars(1_500), 0.01f)
    }

    @Test
    fun `the pause between words fills the space between them`() {
        assertEquals(3.5f, line.revealedChars(1_750), 0.01f)
        assertEquals(4f, line.revealedChars(2_000), 0.01f)
    }

    @Test
    fun `reveal covers the whole line once the last word is done`() {
        assertEquals(7f, line.revealedChars(2_400), 0.01f)
        assertEquals(7f, line.revealedChars(99_000), 0.01f)
    }

    @Test
    fun `a repeated word lines up with its own occurrence`() {
        val repeated = LyricLine(
            timeMs = 0,
            text = "go go go",
            words = listOf(LyricWord(0, 100, "go"), LyricWord(1_000, 1_100, "go"), LyricWord(2_000, 2_100, "go")),
        )
        assertEquals(6f, repeated.revealedChars(2_000), 0.01f)
    }

    @Test
    fun `a translation sweeps in proportion to the line it stands for`() {
        val translated = LyricLine(timeMs = 1_000, text = "uno dos", timingSource = line)
        assertEquals(0f, translated.revealedChars(900), 0.01f)
        assertEquals(7f * 3f / 7f, translated.revealedChars(1_500), 0.01f)
        assertEquals(7f, translated.revealedChars(3_000), 0.01f)
    }

    // ---- Words held long enough to animate letter by letter -----------------

    private fun held(text: String, heldMs: Long) = LyricLine(timeMs = 0, text = text, words = listOf(LyricWord(0, heldMs, text)))

    private fun GrowingWord.at(charIndex: Int, positionMs: Long) = CharGrowth().also { sampleInto(charIndex, positionMs, it) }

    @Test
    fun `a note carried earns the letter-by-letter treatment and patter does not`() {
        assertEquals(1, held("hold", 1_500).growingWords.size)
        assertTrue(held("hold", 300).growingWords.isEmpty())
    }

    @Test
    fun `how long a word must be held depends on how long it is`() {
        assertTrue(held("ah", 1_500).growingWords.isNotEmpty())
        assertTrue(held("holding", 900).growingWords.isEmpty())
        assertTrue(held("holding", 1_500).growingWords.isNotEmpty())
        assertTrue(held("standing", 4_000).growingWords.isEmpty())
    }

    @Test
    fun `words that do not come apart into letters are left alone`() {
        assertTrue(held("一二三", 2_000).growingWords.isEmpty())
        assertTrue(held("re-do", 2_000).growingWords.isEmpty())
    }

    @Test
    fun `the swell travels along the word rather than pulsing at once`() {
        val word = held("silver", 2_000).growingWords.single()
        assertTrue(word.at(0, 500).scale > word.at(5, 500).scale)
        assertEquals(1f, word.at(5, 500).scale, 0.001f)
        assertTrue(word.at(5, 2_600).scale > word.at(0, 2_600).scale)
    }

    @Test
    fun `every letter comes to rest at the lift an ordinary sung word carries`() {
        val word = held("silver", 2_000).growingWords.single()
        val settled = word.at(0, word.restsAtMs)
        assertEquals(1f, settled.scale, 0.001f)
        assertEquals(0f, settled.shift, 0.001f)
        assertEquals(1f, settled.rise, 0.001f)
        assertEquals(0f, settled.bloom, 0.001f)
    }

    @Test
    fun `the bloom peaks partway up and is gone before the letter settles`() {
        val word = held("silver", 2_000).growingWords.single()
        assertEquals(0f, word.at(0, 0).bloom, 0.001f)
        assertTrue(word.at(0, 800).bloom > 0.3f)
        assertEquals(0f, word.at(0, 2_400).bloom, 0.001f)
    }

    @Test
    fun `letters lean away from the middle of the word as it swells`() {
        val word = held("silver", 2_000).growingWords.single()
        assertTrue(word.at(0, 800).shift < 0f)
        assertTrue(word.at(5, 2_300).shift > 0f)
    }

    @Test
    fun `a line of ordinary syllables has nothing to animate`() {
        val patter = LyricLine(
            timeMs = 0,
            text = "one two three",
            words = listOf(LyricWord(0, 200, "one"), LyricWord(200, 400, "two"), LyricWord(400, 700, "three")),
        )
        assertTrue(patter.growingWords.isEmpty())
        assertFalse(patter.isGrowing(300))
    }

    @Test
    fun `a line with no word timings has nothing to animate`() {
        assertTrue(LyricLine(0, "no timings here").growingWords.isEmpty())
        assertFalse(LyricLine(0, "no timings here").isGrowing(500))
    }

    @Test
    fun `a line with no word timings reveals whole`() {
        val plain = LyricLine(1_000, "no timings here")
        assertEquals(0f, plain.revealedChars(999), 0.01f)
        assertEquals(15f, plain.revealedChars(1_000), 0.01f)
    }

    // ---- Syllables and the lift -----------------------------------------------

    @Test
    fun `ttml keeps each syllable's own timing on the word`() {
        val words = Ttml.parse(ttml).sung()[1].words
        assertEquals(listOf(LyricSyllable(31_839, 31_996, 0, 1), LyricSyllable(31_996, 32_529, 1, 6)), words[1].syllables)
        assertTrue(words[0].syllables.isEmpty())
    }

    @Test
    fun `the sweep follows syllables rather than spreading over the word`() {
        val line = Ttml.parse(ttml).sung()[1]
        // "grey harbor": the word starts at character 5. Halfway through the 157 ms "h" is half a letter in.
        assertEquals(5.5f, line.revealedChars(31_917), 0.05f)
        assertEquals(8.5f, line.revealedChars(32_262), 0.05f)
        assertEquals(listOf(0..3, 5..5, 6..10), line.sweepSpans)
    }

    @Test
    fun `enhanced lrc glues syllables written without a space into one word`() {
        val line = EnhancedLrc.parse("[00:30.18]<00:30.189>grey <00:31.839>h<00:31.996>arbor<00:32.529>").sung().single()
        assertEquals("grey harbor", line.text)
        assertEquals(listOf(LyricSyllable(31_839, 31_996, 0, 1), LyricSyllable(31_996, 32_529, 1, 6)), line.words[1].syllables)
    }

    @Test
    fun `a pause between two syllables rests on the boundary`() {
        val word = LyricWord(1_000, 2_000, "hello", listOf(LyricSyllable(1_000, 1_200, 0, 3), LyricSyllable(1_600, 2_000, 3, 5)))
        assertEquals(3f, word.charsSungAt(1_400), 0.01f)
        assertEquals(4f, word.charsSungAt(1_800), 0.01f)
    }

    @Test
    fun `stripping brackets moves the syllables with the letters`() {
        val word = LyricWord(0, 600, "(harbor)", listOf(LyricSyllable(0, 100, 0, 2), LyricSyllable(100, 600, 2, 8)))
        val stripped = word.withoutChars { it == '(' || it == ')' }!!
        assertEquals("harbor", stripped.text)
        assertEquals(listOf(LyricSyllable(0, 100, 0, 1), LyricSyllable(100, 600, 1, 6)), stripped.syllables)
        assertNull(LyricWord(0, 1, "()").withoutChars { it == '(' || it == ')' })
    }

    @Test
    fun `a quick word barely lifts and a held one goes all the way up`() {
        val line = LyricLine(
            timeMs = 1_000,
            text = "a hold",
            words = listOf(LyricWord(1_000, 1_100, "a"), LyricWord(2_000, 3_200, "hold")),
        )
        val quickPeak = (1_000L..2_000L step 10).maxOf { line.wordLift(0, it) }
        val heldPeak = (2_000L..4_000L step 10).maxOf { line.wordLift(1, it) }
        assertTrue("quick word rose to $quickPeak", quickPeak < 0.3f)
        assertEquals(1f, heldPeak, 0.01f)
        assertEquals(line.wordFall(1, 3_400), line.wordLift(1, 3_400), 0.001f)
    }

    @Test
    fun `words with no spacing anywhere keep a word per run`() {
        val words = wordsFromRuns(
            listOf(TimedRun(1_000, 1_200, "we"), TimedRun(1_200, 1_500, "walk"), TimedRun(1_500, 2_000, "on")),
        )
        assertEquals(listOf("we", "walk", "on"), words.map { it.text })
    }

    @Test
    fun `a script written without spaces keeps a word per run`() {
        val words = wordsFromRuns(
            listOf(TimedRun(1_000, 1_300, "我"), TimedRun(1_300, 1_600, "们 "), TimedRun(1_600, 1_900, "走")),
        )
        assertEquals(3, words.size)
        assertTrue(words.all { it.syllables.isEmpty() })
    }
}
