package com.fahadali.onemusic.engine.lyrics.translate

import org.junit.Assert.assertEquals
import org.junit.Test

/** The line markers a translated batch comes back with are cut out again, whichever way the answer closes them. Made-up words. */
class TranslationMarkerTest {
    @Test
    fun aChineseAnswerSplitsBackIntoItsLines() {
        // A zh-CN answer, in the shape it comes back in: each marker closes on U+E000.
        val body = "纸船在河上\n\uE0000001\uE000\n我们放它走\n\uE0000002\uE000\n[合唱]"
        assertEquals(listOf("纸船在河上", "我们放它走", "[合唱]"), LyricsTranslation.splitMarked(body))
    }

    @Test
    fun otherAnswersStillSplit() {
        val body = "Nous plions le papier\n\uE0000001\uE001\nNous le laissons partir"
        assertEquals(listOf("Nous plions le papier", "Nous le laissons partir"), LyricsTranslation.splitMarked(body))
    }
}
