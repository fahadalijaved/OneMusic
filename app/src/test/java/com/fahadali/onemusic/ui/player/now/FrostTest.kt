package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The frost from a cover: the cover itself blurred (its shapes stay as soft blobs, never a flat wash), its scheme follows the cover and
 * the phone's mode, the text on it always reads, and the scrim is no stronger than that needs.
 */
class FrostTest {

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** A 32 x 32 cover: a diagonal from [a] to [b] with a blob of [b]. */
    private fun cover(a: Int, b: Int): IntArray = IntArray(32 * 32) { i ->
        val x = i % 32
        val y = i / 32
        val dx = x - 22
        val dy = y - 12
        if (dx * dx + dy * dy < 36) b else ArtworkTint.blend(a, b, (x + y) / 62f)
    }

    private val veryLight = cover(argb(247, 243, 234), argb(228, 224, 216))
    private val veryDark = cover(argb(11, 14, 20), argb(28, 34, 48))
    private val red = cover(argb(224, 16, 30), argb(255, 90, 122))
    private val deepRed = cover(argb(92, 8, 16), argb(150, 18, 36))

    /** The text colour reads at 4.5:1 over 95% of the frost, and the secondary text at 3:1. */
    private fun assertReadable(f: Frost.Result) {
        val text = Frost.textOn(f.dark)
        val ok = f.pixels.count { ArtworkTint.contrast(text, it) >= ArtworkTint.TEXT_CONTRAST }
        assertTrue("text reads over $ok of ${f.pixels.size}", ok >= f.pixels.size * 0.95)
        for (c in listOf(f.top, f.mid, f.bottom)) {
            val secondary = ArtworkTint.blend(c, text, Frost.SECONDARY_ALPHA)
            assertTrue(ArtworkTint.contrast(secondary, c) >= ArtworkTint.CONTROL_CONTRAST)
        }
    }

    @Test
    fun aLightCoverGivesALightFrostWithDarkText() {
        val f = Frost.fromCover(veryLight, 32, 32, systemDark = false)
        assertFalse(f.dark)
        assertEquals(Frost.SIZE * Frost.SIZE, f.pixels.size)
        assertReadable(f)
    }

    @Test
    fun aDarkCoverGivesADarkFrost() {
        val f = Frost.fromCover(veryDark, 32, 32, systemDark = false)
        assertTrue(f.dark)
        assertReadable(f)
    }

    @Test
    fun darkModeAlwaysGetsADarkFrost() {
        val f = Frost.fromCover(veryLight, 32, 32, systemDark = true)
        assertTrue(f.dark)
        assertReadable(f)
        assertTrue("dimmed well below the cover", ArtworkTint.luminance(f.mid) < 0.2)
    }

    @Test
    fun aSaturatedRedCoverKeepsItsColourAndStaysReadable() {
        for (dark in listOf(false, true)) {
            val f = Frost.fromCover(red, 32, 32, systemDark = dark)
            assertReadable(f)
            val hue = ArtworkTint.toHsl(f.mid)[0]
            assertTrue("hue $hue still red", hue < 20f || hue > 330f)
            assertNotNull(f.vibrant)
            val h = ArtworkTint.toHsl(f.vibrant!!)[0]
            assertTrue("vibrant $h is red", h < 20f || h > 330f)
        }
    }

    /** A 96 x 96 cover: a dark field with a bright warm blob at the top left and a bright cool one at the bottom right. */
    private val blobs = IntArray(96 * 96) { i ->
        val x = i % 96
        val y = i / 96
        fun near(cx: Int, cy: Int) = (x - cx) * (x - cx) + (y - cy) * (y - cy) < 14 * 14
        when {
            near(26, 30) -> argb(250, 196, 120)
            near(70, 66) -> argb(120, 200, 250)
            else -> argb(30, 32, 40)
        }
    }

    private fun at(f: Frost.Result, fx: Float, fy: Float): Int = f.pixels[(fy * Frost.SIZE).toInt() * Frost.SIZE + (fx * Frost.SIZE).toInt()]

    @Test
    fun theCoversShapesSurviveAsSoftBlobs() {
        val f = Frost.fromCover(blobs, 96, 96, systemDark = false)
        assertTrue(f.dark)
        assertReadable(f)
        val warm = at(f, 26 / 96f, 30 / 96f)
        val cool = at(f, 70 / 96f, 66 / 96f)
        val field = at(f, 80 / 96f, 16 / 96f)
        // The blobs are still clearly lighter than the field around them, and keep their own colour.
        assertTrue("warm blob ${ArtworkTint.luminance(warm)} over field ${ArtworkTint.luminance(field)}",
            ArtworkTint.luminance(warm) > ArtworkTint.luminance(field) * 2.5)
        assertTrue("cool blob ${ArtworkTint.luminance(cool)} over field ${ArtworkTint.luminance(field)}",
            ArtworkTint.luminance(cool) > ArtworkTint.luminance(field) * 2.5)
        val warmHue = ArtworkTint.toHsl(warm)[0]
        val coolHue = ArtworkTint.toHsl(cool)[0]
        assertTrue("warm blob hue $warmHue", warmHue in 15f..60f)
        assertTrue("cool blob hue $coolHue", coolHue in 180f..230f)
        // Soft: no hard edge left between two neighbouring pixels.
        var steepest = 0.0
        for (y in 0 until Frost.SIZE) for (x in 1 until Frost.SIZE) {
            val d = kotlin.math.abs(ArtworkTint.luminance(f.pixels[y * Frost.SIZE + x]) - ArtworkTint.luminance(f.pixels[y * Frost.SIZE + x - 1]))
            if (d > steepest) steepest = d
        }
        assertTrue("steepest step $steepest", steepest < 0.03)
    }

    @Test
    fun theScrimIsOnlyWhatTheTextNeeds() {
        // A mid-dark cover already reads with white text: in light mode it gets no scrim at all.
        val calm = IntArray(32 * 32) { argb(52, 70, 96) }
        val f = Frost.fromCover(calm, 32, 32, systemDark = false)
        assertTrue(f.dark)
        assertReadable(f)
        assertTrue("barely dimmed: ${ArtworkTint.luminance(f.mid)}", ArtworkTint.luminance(f.mid) > ArtworkTint.luminance(argb(52, 70, 96)) * 0.85)
        // A light cover in dark mode needs a scrim, and gets just about enough: the 95th percentile sits near the 4.5:1 limit.
        val dimmed = Frost.fromCover(veryLight, 32, 32, systemDark = true)
        assertReadable(dimmed)
        val lums = dimmed.pixels.map { ArtworkTint.luminance(it) }.sorted()
        val worst = lums[(lums.size * 0.95).toInt()]
        assertTrue("not over-dimmed: 95th percentile $worst", worst > 0.12)
    }

    @Test
    fun noCoverGivesAQuietFrostFromThePage() {
        val light = Frost.neutral(argb(246, 246, 246), systemDark = false)
        assertFalse(light.dark)
        assertReadable(light)
        val dark = Frost.neutral(argb(1, 1, 1), systemDark = true)
        assertTrue(dark.dark)
        assertReadable(dark)
    }

    @Test
    fun thePagesColoursComeFromTheCoverNeverTheThemesBlue() {
        val f = Frost.fromCover(red, 32, 32, systemDark = false)
        val c = NowPlayingPage.PageColors.frosted(f, f.vibrant)
        for (bg in listOf(f.top, f.mid, f.bottom)) assertTrue(ArtworkTint.contrast(c.accent, bg) >= ArtworkTint.CONTROL_CONTRAST)
        assertEquals("the cover's tone would not read on so bright a page: the text colour", c.title, c.accent)
        val deep = Frost.fromCover(deepRed, 32, 32, systemDark = false)
        val onDeep = NowPlayingPage.PageColors.frosted(deep, deep.vibrant)
        assertNotEquals("on a deeper one it reads", onDeep.title, onDeep.accent)
        val hue = ArtworkTint.toHsl(onDeep.accent)[0]
        assertTrue("accent $hue", hue < 20f || hue > 330f)
        for (bg in listOf(deep.top, deep.mid, deep.bottom)) assertTrue(ArtworkTint.contrast(onDeep.accent, bg) >= ArtworkTint.CONTROL_CONTRAST)
        for (bg in listOf(f.mid, f.bottom)) assertTrue("the seek bar, where it stands", ArtworkTint.contrast(c.seek, bg) >= ArtworkTint.CONTROL_CONTRAST)
        assertTrue("in the cover's colour", ArtworkTint.toHsl(c.seek)[0].let { it < 20f || it > 330f })
        val plain = NowPlayingPage.PageColors.frosted(Frost.fromCover(veryDark, 32, 32, false), null)
        assertEquals("no colourful tone: the text colour", plain.title, plain.accent)
    }
}
