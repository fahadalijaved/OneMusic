package com.fahadali.onemusic.ui.player

import com.fahadali.onemusic.ui.player.now.ArtworkTint
import com.fahadali.onemusic.ui.player.now.Frost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The mini player's song colour: deep in dark mode and pale in light mode, the cover's hue kept, text, icons and the accent readable
 * on it whatever the cover, solid without the blur and mostly opaque over it, and no colour without a cover.
 */
class BarTintTest {

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun cover(c: Int) = IntArray(16 * 16) { i -> if (i % 7 == 0) ArtworkTint.blend(c, WHITE, 0.4f) else c }

    // The theme's text, as the bar starts from it.
    private val darkText = 0xFFFAFAFA.toInt()
    private val lightText = 0xFF000000.toInt()

    private fun palette(c: Int, night: Boolean): BarTint.Palette =
        BarTint.of(
            Frost.fromCover(cover(c), 16, 16, night),
            night,
            if (night) darkText else lightText,
            if (night) darkText else lightText,
        )!!

    private val covers = listOf(
        argb(224, 16, 30), argb(30, 90, 220), argb(40, 170, 90), argb(250, 220, 40), argb(140, 40, 200), argb(255, 140, 0),
        argb(20, 200, 200), argb(120, 120, 120), argb(10, 10, 10), argb(250, 250, 250),
    )

    @Test
    fun darkIsADeepToneOfTheCoverAndLightAPaleOne() {
        val red = argb(224, 16, 30)
        val dark = palette(red, night = true)
        val light = palette(red, night = false)
        val hue = ArtworkTint.toHsl(ArtworkTint.seed(cover(red))!!)[0]
        for (p in listOf(dark, light)) assertEquals(hue, ArtworkTint.toHsl(p.fill)[0], 6f)
        assertTrue("deep: ${ArtworkTint.luminance(dark.fill)}", ArtworkTint.luminance(dark.fill) < 0.06)
        assertTrue("pale: ${ArtworkTint.luminance(light.fill)}", ArtworkTint.luminance(light.fill) > 0.65)
        assertTrue("still the song's colour", ArtworkTint.toHsl(dark.fill)[1] > 0.3f)
        assertNotEquals(palette(argb(30, 90, 220), night = true).fill, dark.fill)
    }

    @Test
    fun textIconsAndTheAccentReadOnEveryCover() {
        for (night in listOf(true, false)) for (c in covers) {
            val p = palette(c, night)
            assertTrue("text on ${Integer.toHexString(c)}", ArtworkTint.contrast(p.text, p.fill) >= ArtworkTint.TEXT_CONTRAST)
            assertTrue("icons on ${Integer.toHexString(c)}", ArtworkTint.contrast(p.icon, p.fill) >= ArtworkTint.CONTROL_CONTRAST)
            assertTrue("accent on ${Integer.toHexString(c)}", ArtworkTint.contrast(p.accent, p.fill) >= ArtworkTint.CONTROL_CONTRAST)
        }
    }

    @Test
    fun theAccentIsTheCoversColourfulToneAsTheSeekBarTakesIt() {
        val blue = argb(30, 90, 220)
        val frost = Frost.fromCover(cover(blue), 16, 16, true)
        val p = palette(blue, night = true)
        assertNotNull(frost.vibrant)
        assertEquals(ArtworkTint.toHsl(frost.vibrant!!)[0], ArtworkTint.toHsl(p.accent)[0], 6f)
    }

    @Test
    fun noCoverNoColour() {
        assertNull(BarTint.of(Frost.neutral(argb(20, 20, 20), true), true, darkText, darkText))
    }

    @Test
    fun solidWithoutTheBlurHalfSeeThroughOverIt() {
        val fill = palette(argb(224, 16, 30), night = true).fill
        assertEquals(fill, BarTint.layer(fill, glass = false, night = true))
        val over = BarTint.layer(fill, glass = true, night = true)
        assertEquals(fill and 0xFFFFFF, over and 0xFFFFFF)
        assertEquals((BarTint.GLASS_ALPHA_DARK * 255 + 0.5f).toInt(), over ushr 24)
        assertTrue((BarTint.layer(fill, glass = true, night = false) ushr 24) in 110..150)
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
