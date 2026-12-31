package com.fahadali.onemusic.engine.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A crossfade's length, its start and its volumes. */
class CrossfadePlanTest {

    @Test
    fun theFadeIsAsLongAsSettingsSay() {
        assertEquals(5_000, CrossfadePlan.fadeMs(5, currentMs = 200_000, nextMs = 180_000))
        assertEquals(5_000, CrossfadePlan.fadeMs(5, currentMs = 200_000, nextMs = null))
        assertEquals(0, CrossfadePlan.fadeMs(0, currentMs = 200_000, nextMs = 180_000))
        assertEquals("the length of the song isn't known yet", 0, CrossfadePlan.fadeMs(5, currentMs = 0, nextMs = null))
    }

    @Test
    fun aShortSongKeepsTwoThirdsOfItself() {
        assertEquals(4_000, CrossfadePlan.fadeMs(12, currentMs = 12_000, nextMs = 180_000))
        assertEquals(3_000, CrossfadePlan.fadeMs(12, currentMs = 200_000, nextMs = 9_000))
        assertEquals("a jingle isn't blended", 0, CrossfadePlan.fadeMs(5, currentMs = 1_500, nextMs = 180_000))
    }

    @Test
    fun whatIsLeftIsListeningTime() {
        assertEquals(10_000, CrossfadePlan.leftMs(200_000, 190_000, speed = 1f))
        assertEquals(5_000, CrossfadePlan.leftMs(200_000, 190_000, speed = 2f))
        assertEquals(0, CrossfadePlan.leftMs(200_000, 201_000, speed = 1f))
    }

    @Test
    fun theFadeEndsWithTheSongEvenWhenThatEndsEarly() {
        assertEquals(0f, CrossfadePlan.progress(0, 4_000, 4_000), 0f)
        assertEquals(0.5f, CrossfadePlan.progress(2_000, 4_000, 2_000), 0.001f)
        assertEquals("the song is shorter than its header says", 0.75f, CrossfadePlan.progress(1_000, 4_000, 1_000), 0.001f)
        assertEquals("the leaving song is over", 1f, CrossfadePlan.progress(4_100, 4_000, null), 0f)
    }

    @Test
    fun theVolumesCrossWithoutAHoleOrAPeak() {
        assertEquals(0f, CrossfadePlan.coming(0f), 0.001f)
        assertEquals(1f, CrossfadePlan.coming(1f), 0.001f)
        assertEquals(1f, CrossfadePlan.leaving(0f), 0.001f)
        assertEquals(0f, CrossfadePlan.leaving(1f), 0.001f)
        var last = 0f
        for (step in 0..100) {
            val p = step / 100f
            val coming = CrossfadePlan.coming(p)
            val leaving = CrossfadePlan.leaving(p)
            assertTrue("the coming song only gets louder", coming >= last)
            last = coming
            assertEquals("the same curve both ways", coming, CrossfadePlan.leaving(1f - p), 0.001f)
            assertTrue("two loud songs add up to at most a fifth over at $p", coming + leaving < 1.2f)
            assertTrue("no hole in the middle at $p", coming * coming + leaving * leaving > 0.7f)
        }
    }
}
