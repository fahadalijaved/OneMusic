package com.fahadali.onemusic.ui.player

import com.fahadali.onemusic.ui.player.now.ArtworkTint
import com.fahadali.onemusic.ui.player.now.Frost

/**
 * The floating mini player's song colour, from the same palette as Now Playing's frost ([Frost.Result]): the cover's own colour
 * ([Frost.Result.seed]) as a deep, dimmed tone in dark mode and a pale one in light mode, and the cover's most colourful tone
 * ([Frost.Result.vibrant]) for the progress line and the play glyph, as the player's seek bar takes it.
 *
 * Text (the artist has the title's colour), icons and the accent are kept readable on the fill as the frost keeps them on its page: text
 * at 4.5:1, the accent (a control) at 3:1, moved toward black or white only when the colour alone falls short.
 *
 * Over Samsung's blur the fill is laid on the glass at [GLASS_ALPHA_DARK] or [GLASS_ALPHA_LIGHT], so the frosted page shows through.
 * Without the blur (Reduce transparency, a theme, another phone) it is the whole, solid colour.
 *
 * Pure (colours are ARGB Ints), so it runs in plain JVM tests.
 */
object BarTint {

    /** The bar's colours on one song: [fill] (opaque), its [text] and [icon] colours, and the [accent]. */
    data class Palette(val fill: Int, val text: Int, val icon: Int, val accent: Int)

    /**
     * The bar's palette on [frost] in dark ([night]) or light mode, its text and icon colours starting from the theme's ([text], [icon];
     * translucent ones count as laid on the fill). Null without a cover: the bar keeps its neutral glass.
     */
    fun of(frost: Frost.Result, night: Boolean, text: Int, icon: Int): Palette? {
        val seed = frost.seed ?: return null
        val fill = fill(seed, night)
        val accentSeed = frost.vibrant ?: seed
        return Palette(
            fill = fill,
            text = ArtworkTint.readable(over(text, fill), fill, ArtworkTint.TEXT_CONTRAST),
            icon = ArtworkTint.readable(over(icon, fill), fill, ArtworkTint.CONTROL_CONTRAST),
            accent = ArtworkTint.readable(
                ArtworkTint.tone(accentSeed, if (night) ACCENT_ON_DARK else ACCENT_ON_LIGHT),
                fill,
                ArtworkTint.CONTROL_CONTRAST,
            ),
        )
    }

    /** The cover colour [seed] as the bar's fill: its hue, a held saturation, deep in dark mode and pale in light mode. */
    fun fill(seed: Int, night: Boolean): Int {
        val hsl = ArtworkTint.toHsl(seed)
        val saturation = if (hsl[1] < GREY) hsl[1] else hsl[1].coerceIn(MIN_SATURATION, if (night) MAX_SATURATION_DARK else MAX_SATURATION_LIGHT)
        return ArtworkTint.fromHsl(hsl[0], saturation, if (night) DARK_LIGHTNESS else LIGHT_LIGHTNESS)
    }

    /** What the bar draws over its pill for [fill]: all of it without the blur ([glass] false), most of it over the blur. */
    fun layer(fill: Int, glass: Boolean, night: Boolean): Int {
        if (!glass) return fill or OPAQUE
        val alpha = ((if (night) GLASS_ALPHA_DARK else GLASS_ALPHA_LIGHT) * 255 + 0.5f).toInt()
        return (fill and 0x00FFFFFF) or (alpha shl 24)
    }

    /** [color] laid on the opaque [base] (its own alpha counted). */
    fun over(color: Int, base: Int): Int = ArtworkTint.blend(base or OPAQUE, color or OPAQUE, (color ushr 24) / 255f) or OPAQUE

    /** The fill's share over the blur: enough that the song's colour leads, little enough that the page still shows through. */
    const val GLASS_ALPHA_DARK = 0.55f
    const val GLASS_ALPHA_LIGHT = 0.5f

    /** How long the bar takes to follow a new song's colour. */
    const val CROSSFADE_MS = 300L

    private const val DARK_LIGHTNESS = 0.19f
    private const val LIGHT_LIGHTNESS = 0.9f
    private const val MIN_SATURATION = 0.22f
    private const val MAX_SATURATION_DARK = 0.6f
    private const val MAX_SATURATION_LIGHT = 0.55f
    private const val GREY = 0.06f

    /** The cover's colourful tone on the bar: light on the deep fill, deep on the pale one (the player's seek bar's tones). */
    private const val ACCENT_ON_DARK = 0.7f
    private const val ACCENT_ON_LIGHT = 0.4f

    private const val OPAQUE = 0xFF000000.toInt()
}
