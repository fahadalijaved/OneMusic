package com.fahadali.onemusic.share

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.settings.LyricsCardStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The cards as pictures: their sizes, the Clear card's transparency, and the sweep drawing into one bitmap. Made-up lines. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LyricsShareCardRenderTest {

    @Test fun aCoverCardIs1080WideAndNeverTallerThanNineBySixteen() {
        for (translated in listOf(false, true)) {
            val card = LyricsShareCard.painter(ShareFakes.request(translated), LyricsCardStyles.COVER, true, ShareFakes.cover()).render(null)
            assertEquals(1080, card.width)
            assertTrue("height ${card.height}", card.height <= 1920)
            assertTrue("height ${card.height}", card.height >= 1080 / 2)
            assertEquals(255, Color.alpha(card.getPixel(4, 4)))
        }
    }

    @Test fun aStoryIs1080By1920() {
        val card = LyricsShareCard.painter(ShareFakes.request(), LyricsCardStyles.STORY, true, ShareFakes.cover()).render(null)
        assertEquals(1080, card.width)
        assertEquals(1920, card.height)
        assertEquals(255, Color.alpha(card.getPixel(card.width / 2, 8)))
    }

    @Test fun aStoryWithoutACoverStillHasABackground() {
        val card = LyricsShareCard.painter(ShareFakes.request(), LyricsCardStyles.STORY, false, null).render(null)
        assertEquals(255, Color.alpha(card.getPixel(8, 8)))
    }

    @Test fun aClearCardIsSeeThroughAroundTheWords() {
        val card = LyricsShareCard.painter(ShareFakes.request(), LyricsCardStyles.CLEAR, true, ShareFakes.cover()).render(null)
        assertEquals(0, Color.alpha(card.getPixel(1, 1)))
        var inked = 0
        for (y in 0 until card.height step 8) for (x in 0 until card.width step 8) if (Color.alpha(card.getPixel(x, y)) > 128) inked++
        assertTrue("the words are drawn ($inked)", inked > 50)
    }

    @Test fun theSweepRedrawsIntoTheSameBitmap() {
        val painter = LyricsShareCard.overlay(ShareFakes.request(), LyricsCardStyles.STORY, true, ShareFakes.cover())
        val first = painter.render(70_500L)
        val again = painter.render(74_500L, into = first)
        assertTrue(first === again)
        assertEquals(painter.width, again.width)
        assertEquals(painter.height, again.height)
    }

    @Test fun aSweptLineIsBrighterThanOneNotYetSung() {
        val painter = LyricsShareCard.painter(ShareFakes.request(), LyricsCardStyles.CLEAR, false, null)
        val early = painter.render(69_000L)
        val late = painter.render(90_000L)
        assertTrue(ink(late) > ink(early))
    }

    private fun ink(b: android.graphics.Bitmap): Long {
        var sum = 0L
        for (y in 0 until b.height step 6) for (x in 0 until b.width step 6) sum += Color.alpha(b.getPixel(x, y))
        return sum
    }
}
