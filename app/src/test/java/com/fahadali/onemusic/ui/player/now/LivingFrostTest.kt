package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The living frost's blobs: colours from the cover's palette that the page's text still reads on, and slow closed paths of 20 to
 * 40 seconds that stay on the page, never jump and never move in step.
 */
class LivingFrostTest {

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun cover(a: Int, b: Int) = IntArray(24 * 24) { i -> ArtworkTint.blend(a, b, (i % 24 + i / 24) / 46f) }

    private val covers = listOf(
        cover(argb(224, 16, 30), argb(255, 120, 150)), cover(argb(30, 90, 220), argb(140, 200, 255)),
        cover(argb(40, 170, 90), argb(220, 250, 120)), cover(argb(250, 220, 40), argb(255, 255, 220)),
        cover(argb(12, 12, 16), argb(40, 30, 60)), cover(argb(240, 236, 230), argb(255, 255, 255)),
    )

    @Test
    fun theColoursComeFromTheCoverAndTheTextReadsOnThem() {
        for (night in listOf(true, false)) for (px in covers) {
            val frost = Frost.fromCover(px, 24, 24, night)
            val colors = LivingFrost.colors(frost)
            assertNotNull(colors)
            assertEquals(LivingFrost.COUNT, colors!!.size)
            val text = Frost.textOn(frost.dark)
            for (c in colors) {
                assertEquals("opaque", 0xFF, c ushr 24)
                assertTrue("text on ${Integer.toHexString(c)}", ArtworkTint.contrast(text, c) >= ArtworkTint.TEXT_CONTRAST)
            }
        }
    }

    @Test
    fun aRedCoverGivesRedBlobsAndABlueOneBlue() {
        fun hue(c: Int) = ArtworkTint.toHsl(c)[0]
        val red = LivingFrost.colors(Frost.fromCover(covers[0], 24, 24, true))!!
        val blue = LivingFrost.colors(Frost.fromCover(covers[1], 24, 24, true))!!
        // The cover's own colour leads; the muted one keeps its hue.
        assertTrue("red: ${hue(red[0])}", hue(red[0]) < 20f || hue(red[0]) > 330f)
        assertTrue("blue: ${hue(blue[0])}", hue(blue[0]) in 200f..240f)
        assertTrue("muted is quieter", ArtworkTint.toHsl(red[2])[1] < ArtworkTint.toHsl(red[0])[1])
    }

    @Test
    fun noCoverNoBlobs() {
        assertNull(LivingFrost.colors(Frost.neutral(argb(20, 20, 20), true)))
    }

    @Test
    fun eachPathIsAClosedLoopOf12To18Seconds() {
        val a = FloatArray(2)
        val b = FloatArray(2)
        for (i in 0 until LivingFrost.COUNT) {
            val loop = LivingFrost.LOOPS_S[i]
            assertTrue("loop $loop", loop in 12f..18f)
            for (t in listOf(0.0, 3.3, 11.0, 27.5)) {
                LivingFrost.place(i, t, a)
                LivingFrost.place(i, t + loop, b)
                assertEquals(a[0], b[0], 1e-4f)
                assertEquals(a[1], b[1], 1e-4f)
            }
        }
    }

    @Test
    fun theBlobsStayOnThePageAndDriftGently() {
        val at = FloatArray(2)
        val before = FloatArray(2)
        for (i in 0 until LivingFrost.COUNT) {
            LivingFrost.place(i, 0.0, before)
            var longest = 0.0
            // Two minutes at 120 frames a second.
            for (frame in 1..14_400) {
                LivingFrost.place(i, frame / 120.0, at)
                assertTrue(at[0] in 0f..1f && at[1] in 0f..1f)
                longest = maxOf(longest, hypot((at[0] - before[0]).toDouble(), (at[1] - before[1]).toDouble()))
                before[0] = at[0]
                before[1] = at[1]
            }
            // Never more than a 400th of the page in one frame: no jump, even where a loop closes.
            assertTrue("blob $i moved $longest in a frame", longest < 0.0025)
        }
    }

    @Test
    fun theBlobsNeverMoveInStep() {
        val a = FloatArray(2)
        val b = FloatArray(2)
        for (i in 0 until LivingFrost.COUNT) for (j in i + 1 until LivingFrost.COUNT) {
            var apart = 0f
            for (s in 0 until 60) {
                LivingFrost.place(i, s.toDouble(), a)
                LivingFrost.place(j, s.toDouble(), b)
                apart = maxOf(apart, abs(a[0] - b[0]) + abs(a[1] - b[1]))
            }
            assertTrue("blobs $i and $j", apart > 0.2f)
        }
    }
}
