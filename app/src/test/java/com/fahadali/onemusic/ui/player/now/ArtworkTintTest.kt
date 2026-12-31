package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page tint from a cover: its colour, a calm backdrop for each theme, and text that stays readable on it. */
class ArtworkTintTest {

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun theColourfulPixelsDecideNotTheGreyBorder() {
        val red = argb(200, 40, 40)
        val grey = argb(128, 128, 128)
        val pixels = IntArray(100) { if (it < 20) red else grey }
        val seed = ArtworkTint.seed(pixels)!!
        val hsl = ArtworkTint.toHsl(seed)
        assertTrue("hue ${hsl[0]} is red", hsl[0] < 10f || hsl[0] > 350f)
    }

    @Test
    fun aGreyCoverStaysGreyAndAnEmptyOneHasNoColour() {
        val seed = ArtworkTint.seed(IntArray(16) { argb(90, 90, 90) })!!
        assertEquals(0f, ArtworkTint.toHsl(seed)[1], 0.01f)
        assertNull(ArtworkTint.seed(IntArray(0)))
        assertNull(ArtworkTint.seed(IntArray(4) { 0 }))
    }

    @Test
    fun theBackdropIsAPaleWashInLightModeAndDeepInDark() {
        val seed = argb(30, 90, 220)
        val light = ArtworkTint.backdrop(seed, dark = false)
        val dark = ArtworkTint.backdrop(seed, dark = true)
        assertTrue(ArtworkTint.luminance(light) > 0.6)
        assertTrue(ArtworkTint.luminance(dark) < 0.05)
        // Same hue, never loud.
        val h = ArtworkTint.toHsl(light)
        assertEquals(ArtworkTint.toHsl(seed)[0], h[0], 3f)
        assertTrue(h[1] <= 0.43f)
        assertTrue(ArtworkTint.luminance(ArtworkTint.backdropEnd(seed, dark = true)) < ArtworkTint.luminance(dark))
    }

    @Test
    fun readableReachesTheContrastItIsAskedFor() {
        val surface = ArtworkTint.backdrop(argb(250, 220, 40), dark = false)
        val paleAccent = argb(120, 170, 255)
        val text = ArtworkTint.readable(paleAccent, surface)
        assertTrue(ArtworkTint.contrast(text, surface) >= 4.5)
        val control = ArtworkTint.readable(paleAccent, surface, ArtworkTint.CONTROL_CONTRAST)
        assertTrue(ArtworkTint.contrast(control, surface) >= 3.0)
        val black = argb(0, 0, 0)
        assertEquals("already readable: unchanged", black, ArtworkTint.readable(black, surface))
    }

    @Test
    fun hslRoundTrips() {
        for (c in listOf(argb(200, 40, 40), argb(30, 90, 220), argb(10, 200, 120), argb(255, 255, 255), argb(0, 0, 0))) {
            val hsl = ArtworkTint.toHsl(c)
            val back = ArtworkTint.fromHsl(hsl[0], hsl[1], hsl[2])
            for (shift in listOf(16, 8, 0)) assertEquals(((c shr shift) and 0xFF).toFloat(), ((back shr shift) and 0xFF).toFloat(), 1.01f)
        }
        assertEquals(21.0, ArtworkTint.contrast(argb(0, 0, 0), argb(255, 255, 255)), 0.01)
    }
}
