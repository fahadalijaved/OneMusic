package com.fahadali.onemusic.widget

import com.fahadali.onemusic.ui.player.now.ArtworkTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widgets' card, its faint frosted root and the text colours for each look, on a song with and without a cover colour. */
class WidgetColoursTest {

    private val red = 0xFFC0392B.toInt()
    private val blue = 0xFF2E86DE.toInt()

    private fun alpha(c: Int) = c ushr 24

    /** White (true) or near-black by day and by night alike; null: it follows the phone. */
    private fun white(c: WidgetColours): Boolean? = if (c.text.light != c.text.dark) null else ArtworkTint.luminance(c.text.light) > 0.5

    @Test
    fun followingThePhoneGivesOneUisLightAndDarkCardWithTextReadableOnEach() {
        val c = WidgetColours.of(WidgetLook(colourful = false), cover = null)
        assertEquals(WidgetColours.SURFACE_LIGHT, c.surface.light)
        assertEquals(WidgetColours.SURFACE_DARK, c.surface.dark)
        // The root's faint colour is the card's tone too.
        assertEquals(WidgetColours.SURFACE_LIGHT and 0xFFFFFF, c.tint.light and 0xFFFFFF)
        assertEquals(WidgetColours.SURFACE_DARK and 0xFFFFFF, c.tint.dark and 0xFFFFFF)
        assertTrue(ArtworkTint.contrast(c.text.light, c.surface.light) >= ArtworkTint.TEXT_CONTRAST)
        assertTrue(ArtworkTint.contrast(c.text.dark, c.surface.dark) >= ArtworkTint.TEXT_CONTRAST)
        assertTrue(ArtworkTint.contrast(c.secondary.light, c.surface.light) >= ArtworkTint.TEXT_CONTRAST)
        assertTrue(ArtworkTint.contrast(c.onIcon.dark, c.icon.dark) >= ArtworkTint.CONTROL_CONTRAST)
    }

    @Test
    fun aForcedThemeIsTheSameOnALightAndADarkHomeScreen() {
        val dark = WidgetColours.of(WidgetLook(theme = WidgetLook.Theme.DARK), red)
        assertEquals(dark.surface.dark, dark.surface.light)
        assertEquals(dark.tint.dark, dark.tint.light)
        assertEquals(dark.text.dark, dark.text.light)
        val light = WidgetColours.of(WidgetLook(theme = WidgetLook.Theme.LIGHT), red)
        assertEquals(light.surface.light, light.surface.dark)
        assertNotEquals(light.surface.light, dark.surface.light)
    }

    @Test
    fun colourfulTakesTheCoversOwnColourAndOffKeepsTheCardNeutral() {
        val deep = 0xFF5A2D6E.toInt()
        val tinted = WidgetColours.of(WidgetLook(), deep)
        assertEquals("the colour itself by day", Integer.toHexString(deep), Integer.toHexString(tinted.surface.light))
        assertEquals("a tenth darker at night", ArtworkTint.blend(deep, 0xFF000000.toInt(), 0.1f) or 0xFF000000.toInt(), tinted.surface.dark)
        val plain = WidgetColours.of(WidgetLook(colourful = false), deep)
        assertEquals(WidgetColours.of(WidgetLook(colourful = false), null), plain)
        // The song's tint on the root is fainter than One UI's, so the blur stays clean.
        assertTrue(alpha(tinted.tint.light) < alpha(plain.tint.light))
    }

    private val covers = listOf(0xFF000000, 0xFF101820, 0xFF5A2D6E, 0xFFB5525C, 0xFFC0392B, 0xFF2E86DE, 0xFF7F8C8D, 0xFF9AA5A0, 0xFFE8C547, 0xFFF4B6C2, 0xFFFFFFFF).map { it.toInt() }
    private val wallpapers = listOf(null, 0xFF000000.toInt(), 0xFF2A1838.toInt(), 0xFF7F7F7F.toInt(), 0xFFD8D8D8.toInt(), 0xFFFFFFFF.toInt())

    @Test
    fun theSongReadsOnEveryCoversColourOverEveryWallpaper() {
        for (cover in covers) for (wallpaper in wallpapers) {
            val c = WidgetColours.of(WidgetLook(), cover, wallpaper)
            val what = "${Integer.toHexString(cover)} on ${wallpaper?.let(Integer::toHexString)}"
            assertEquals(what, c.text.light, c.text.dark)
            for (night in listOf(false, true)) {
                val seen = ArtworkTint.blend(wallpaper ?: 0xFF7F7F7F.toInt(), c.surface.pick(night), 0.65f) or 0xFF000000.toInt()
                assertTrue("$what $night ${ArtworkTint.contrast(c.text.pick(night), seen)}", ArtworkTint.contrast(c.text.pick(night), seen) >= 4.4)
                assertTrue("$what $night ${ArtworkTint.contrast(c.secondary.pick(night), seen)}", ArtworkTint.contrast(c.secondary.pick(night), seen) >= 3.5)
                assertTrue(ArtworkTint.contrast(c.onIcon.pick(night), c.icon.pick(night)) >= ArtworkTint.CONTROL_CONTRAST)
            }
        }
        // The cover's own lightness decides, whatever the wallpaper: white on a middling red, black on a pale one.
        val rose = 0xFFB5525C.toInt()
        assertEquals(WidgetColours.WHITE, WidgetColours.of(WidgetLook(), rose, 0xFF2A1838.toInt()).text.light)
        assertEquals("the colour itself", rose, WidgetColours.of(WidgetLook(), rose, 0xFF2A1838.toInt()).surface.light)
        assertEquals(WidgetColours.WHITE, WidgetColours.of(WidgetLook(), rose, 0xFFFFFFFF.toInt()).text.light)
        assertEquals(WidgetColours.INK, WidgetColours.of(WidgetLook(), 0xFFF4B6C2.toInt(), 0xFF2A1838.toInt()).text.light)
    }

    @Test
    fun withLittleOfTheCardThereTheWallpaperDecidesTheInkUnlessAThemeIsChosen() {
        val dark = 0xFF2A1838.toInt()
        val light = 0xFFE8E8F0.toInt()
        for (look in listOf(WidgetLook(opacity = 30, colourful = false), WidgetLook(opacity = 1), WidgetLook(background = false), WidgetLook(background = false, colourful = false))) {
            assertEquals("$look", true, white(WidgetColours.of(look, red, dark)))
            assertEquals("$look", false, white(WidgetColours.of(look, red, light)))
            assertEquals("$look: not told, as the phone", null, white(WidgetColours.of(look, red)))
            assertEquals("$look: chosen", true, white(WidgetColours.of(look.copy(theme = WidgetLook.Theme.DARK), red, light)))
        }
        // A neutral card that is mostly there is One UI's own, by the phone.
        assertEquals(null, white(WidgetColours.of(WidgetLook(colourful = false), red, dark)))
    }

    @Test
    fun theFaintRootAndTheCardTogetherMakeTheChosenOpacity() {
        for (opacity in WidgetLook.STOPS) for (colourful in listOf(true, false)) {
            val c = WidgetColours.of(WidgetLook(opacity = opacity, colourful = colourful), red)
            val tint = alpha(c.tint.light) / 255f
            val together = tint + (1 - tint) * c.surfaceAlpha / 255f
            assertEquals("$opacity $colourful", opacity / 100f, together, 0.01f)
        }
        // At 65 % One UI's tint is 15 % of the card: the root 38 of 255, the card the rest.
        val usual = WidgetColours.of(WidgetLook(opacity = 65, colourful = false), null)
        assertEquals(38, alpha(usual.tint.light))
        assertEquals(150, usual.surfaceAlpha)
        // Opaque: the card alone. No card: nothing at all.
        val opaque = WidgetColours.of(WidgetLook(opacity = 100), null)
        assertEquals(0, alpha(opaque.tint.dark))
        assertEquals(255, opaque.surfaceAlpha)
        val none = WidgetColours.of(WidgetLook(background = false), red)
        assertEquals(0, alpha(none.tint.dark))
        assertEquals(0, none.surfaceAlpha)
        // Before Android 12 (no blur behind the root) the card alone makes the opacity.
        val old = WidgetColours.of(WidgetLook(opacity = 65), null, frosted = false)
        assertEquals(0, alpha(old.tint.light))
        assertEquals(166, old.surfaceAlpha)
    }

    @Test
    fun opacityHasOneUisFourStopsAndOldTransparenciesMoveToThem() {
        // A new widget is frosted (65 %), colourful and follows the phone.
        assertEquals(WidgetLook(WidgetLook.Theme.SYSTEM, background = true, opacity = 65, colourful = true, showCover = true), WidgetLook())
        assertEquals(listOf(1, 1, 30, 65, 100, 100), listOf(0, 10, 40, 65, 90, 130).map(WidgetLook::snap))
        // What was left alone stays so; the rest takes the nearest stop, and only 100 % was no card.
        assertEquals(WidgetLook(), WidgetLook.ofTransparency(40, usual = 40))
        assertEquals(WidgetLook(), WidgetLook.ofTransparency(25, usual = 25))
        assertEquals(WidgetLook(opacity = 100), WidgetLook.ofTransparency(0, usual = 40))
        assertEquals(WidgetLook(opacity = 65), WidgetLook.ofTransparency(20, usual = 40))
        assertEquals(WidgetLook(opacity = 30), WidgetLook.ofTransparency(60, usual = 40))
        assertEquals(WidgetLook(opacity = 1), WidgetLook.ofTransparency(90, usual = 25))
        assertEquals(WidgetLook(background = false), WidgetLook.ofTransparency(100, usual = 40))
    }
}
