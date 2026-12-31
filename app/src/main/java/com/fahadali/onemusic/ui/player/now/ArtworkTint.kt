package com.fahadali.onemusic.ui.player.now

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The colour Now Playing takes from the cover: [seed] picks the cover's colour (the colourful pixels count most, so a grey border
 * does not wash a red cover out), [backdrop] turns it into a page colour for the theme (a pale wash of its hue in light mode, a deep
 * one in dark mode, never loud), and [readable] keeps text and controls on that page at the contrast they need.
 *
 * Pure (colours are ARGB Ints), so it runs in plain JVM tests.
 */
object ArtworkTint {

    /** The cover's colour from its [pixels] (any size; a small thumbnail is plenty), or null when there are none to read. */
    fun seed(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null
        var r = 0.0
        var g = 0.0
        var b = 0.0
        var weight = 0.0
        var plainR = 0.0
        var plainG = 0.0
        var plainB = 0.0
        var count = 0
        for (p in pixels) {
            if ((p ushr 24) < OPAQUE_ENOUGH) continue
            val pr = (p shr 16) and 0xFF
            val pg = (p shr 8) and 0xFF
            val pb = p and 0xFF
            count++
            plainR += pr
            plainG += pg
            plainB += pb
            // Chroma: how far from grey. Near-black and near-white pixels have little, whatever their tint.
            val chroma = (max(pr, max(pg, pb)) - min(pr, min(pg, pb))) / 255.0
            val w = chroma * chroma
            r += pr * w
            g += pg * w
            b += pb * w
            weight += w
        }
        if (count == 0) return null
        // A grey cover (little colour anywhere) is its plain average.
        return if (weight / count < GREY_COVER) rgb(plainR / count, plainG / count, plainB / count)
        else rgb(r / weight, g / weight, b / weight)
    }

    /**
     * The cover's most colourful tone, or null when it has none worth the name (a grey or near-monochrome cover): the hue of its
     * strongly coloured, mid-light pixels, weighted by how colourful each is, at their average saturation. A seek bar or an accent
     * takes it at the lightness it needs ([tone]).
     */
    fun vibrant(pixels: IntArray): Int? {
        var x = 0.0
        var y = 0.0
        var sat = 0.0
        var weight = 0.0
        for (p in pixels) {
            if ((p ushr 24) < OPAQUE_ENOUGH) continue
            val hsl = toHsl(p)
            if (hsl[1] < VIBRANT_SATURATION || hsl[2] < VIBRANT_MIN_LIGHTNESS || hsl[2] > VIBRANT_MAX_LIGHTNESS) continue
            val w = (hsl[1] * (1f - abs(2f * hsl[2] - 1f))).toDouble()
            val rad = Math.toRadians(hsl[0].toDouble())
            x += kotlin.math.cos(rad) * w
            y += kotlin.math.sin(rad) * w
            sat += hsl[1] * w
            weight += w
        }
        if (pixels.isEmpty() || weight / pixels.size < VIBRANT_SHARE) return null
        val hue = Math.toDegrees(kotlin.math.atan2(y, x)).let { if (it < 0) it + 360 else it }.toFloat()
        return fromHsl(hue, (sat / weight).toFloat().coerceIn(VIBRANT_SATURATION, 1f), 0.5f)
    }

    /** [color]'s hue and saturation at [lightness]. */
    fun tone(color: Int, lightness: Float): Int {
        val hsl = toHsl(color)
        return fromHsl(hsl[0], hsl[1], lightness)
    }

    /** The page colour for [seed]: its hue, a muted saturation, and the theme's lightness ([dark] or light). */
    fun backdrop(seed: Int, dark: Boolean): Int {
        val hsl = toHsl(seed)
        val saturation = if (hsl[1] < GREY_SATURATION) hsl[1] else hsl[1].coerceIn(MIN_SATURATION, MAX_SATURATION)
        return fromHsl(hsl[0], saturation, if (dark) DARK_LIGHTNESS else LIGHT_LIGHTNESS)
    }

    /** [backdrop]'s lower end: the same hue, a step further from the text colour, so the page has depth without a second colour. */
    fun backdropEnd(seed: Int, dark: Boolean): Int {
        val hsl = toHsl(backdrop(seed, dark))
        return fromHsl(hsl[0], hsl[1], if (dark) DARK_LIGHTNESS - DEPTH else (LIGHT_LIGHTNESS + DEPTH).coerceAtMost(0.98f))
    }

    /**
     * [color] moved toward black or white (whichever the [surface] is further from) until it has [minContrast] against it: text
     * needs 4.5:1, a control 3:1. Unchanged when it already has it.
     */
    fun readable(color: Int, surface: Int, minContrast: Double = TEXT_CONTRAST): Int {
        if (contrast(color, surface) >= minContrast) return color
        val towardsBlack = luminance(surface) > 0.5
        var step = 1
        var c = color
        while (step <= STEPS) {
            c = blend(color, if (towardsBlack) BLACK else WHITE, step / STEPS.toFloat())
            if (contrast(c, surface) >= minContrast) return c
            step++
        }
        return c
    }

    /** WCAG contrast of two opaque colours (1..21). */
    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** WCAG relative luminance (0 black .. 1 white). */
    fun luminance(color: Int): Double {
        fun channel(c: Int): Double {
            val s = c / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel((color shr 16) and 0xFF) + 0.7152 * channel((color shr 8) and 0xFF) + 0.0722 * channel(color and 0xFF)
    }

    /** [a] moved [t] (0..1) of the way to [b], alpha included. */
    fun blend(a: Int, b: Int, t: Float): Int {
        fun mix(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * t + 0.5f).toInt().coerceIn(0, 255)
        }
        return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    /** Hue (0..360), saturation and lightness (0..1). */
    fun toHsl(color: Int): FloatArray {
        val r = ((color shr 16) and 0xFF) / 255f
        val g = ((color shr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        val l = (mx + mn) / 2f
        val d = mx - mn
        if (d == 0f) return floatArrayOf(0f, 0f, l)
        val s = d / (1f - abs(2f * l - 1f))
        val h = when (mx) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }.let { if (it < 0f) it + 360f else it }
        return floatArrayOf(h, s.coerceIn(0f, 1f), l)
    }

    /** An opaque colour from hue (0..360), saturation and lightness (0..1). */
    fun fromHsl(h: Float, s: Float, l: Float): Int {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when ((h / 60f).toInt().coerceIn(0, 5)) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return rgb(((r + m) * 255).toDouble(), ((g + m) * 255).toDouble(), ((b + m) * 255).toDouble())
    }

    private fun rgb(r: Double, g: Double, b: Double): Int =
        (0xFF shl 24) or (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)

    const val TEXT_CONTRAST = 4.5
    const val CONTROL_CONTRAST = 3.0

    private const val OPAQUE_ENOUGH = 0x80
    private const val GREY_COVER = 0.01
    private const val GREY_SATURATION = 0.06f
    private const val MIN_SATURATION = 0.18f
    private const val MAX_SATURATION = 0.42f
    private const val LIGHT_LIGHTNESS = 0.90f
    private const val DARK_LIGHTNESS = 0.16f
    private const val DEPTH = 0.06f
    private const val STEPS = 20
    private const val VIBRANT_SATURATION = 0.35f
    private const val VIBRANT_MIN_LIGHTNESS = 0.2f
    private const val VIBRANT_MAX_LIGHTNESS = 0.85f
    private const val VIBRANT_SHARE = 0.05

    // Contrast extremes only (readable): never a colour the page shows as such.
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
}
