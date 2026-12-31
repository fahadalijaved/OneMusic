package com.fahadali.onemusic.ui.player.now

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Now Playing's frosted glass: the cover itself, heavily blurred, so its shapes and light still show as soft blobs of colour behind
 * the page (as on One UI's lock screen). A medium copy of the cover is blurred (three box passes, close to a Gaussian about a twentieth
 * of the cover wide), its colours lifted a little with luminance held, then evened out with a scrim (black over a dark frost, white
 * over a light one) only as strong as the text on it needs: the scrim is measured against the blurred cover itself. Worked out once
 * per cover, off the main thread, on a few thousand pixels; the page draws the result scaled up with bilinear filtering, so a frame
 * costs one bitmap draw and no live blur.
 *
 * Pure (ARGB Ints), so it runs in plain JVM tests.
 */
object Frost {

    /** The side of the square the frost is computed at, and drawn from: a medium copy, enough for the blobs to keep their shape. */
    const val SIZE = 128

    /** The frost and what goes on it. */
    class Result(
        /** [SIZE] x [SIZE] opaque pixels, scrim included. */
        val pixels: IntArray,
        /** A dark frost (white text) or a light one (near-black text). */
        val dark: Boolean,
        /** The frost's average colour along its top, middle and bottom (the system bars' icons follow top and bottom). */
        val top: Int,
        val mid: Int,
        val bottom: Int,
        /** The cover's most colourful tone, if it has one, before any scrim. */
        val vibrant: Int?,
        /** The cover's own colour ([ArtworkTint.seed]: its colourful pixels count most), before any blur or scrim; null without a cover. */
        val seed: Int? = null,
    )

    /** The frost of a cover from its [pixels] ([width] x [height], any small size). [systemDark]: the phone is in dark mode. */
    fun fromCover(pixels: IntArray, width: Int, height: Int, systemDark: Boolean): Result {
        val px = resample(pixels, width, height, SIZE)
        blur(px, SIZE, SIZE, BLUR_RADIUS)
        // After the blur, which greys colours out where they mix: the blobs keep their colour.
        saturate(px, SATURATION)
        return finish(px, systemDark, ArtworkTint.vibrant(pixels), ArtworkTint.seed(pixels))
    }

    /** No cover: a quiet frost made from the page colour [background], a little lighter at the top and deeper at the bottom. */
    fun neutral(background: Int, systemDark: Boolean): Result {
        val px = IntArray(SIZE * SIZE)
        val dark = ArtworkTint.luminance(background) < 0.5
        val topTone = ArtworkTint.blend(background, if (dark) WHITE else BLACK, if (dark) 0.07f else 0.02f)
        val bottomTone = ArtworkTint.blend(background, if (dark) BLACK else WHITE, if (dark) 0.25f else 0.5f)
        for (y in 0 until SIZE) {
            val c = ArtworkTint.blend(topTone, bottomTone, y / (SIZE - 1f))
            for (x in 0 until SIZE) px[y * SIZE + x] = c
        }
        return finish(px, systemDark || dark, null, null)
    }

    private fun finish(px: IntArray, systemDark: Boolean, vibrant: Int?, seed: Int?): Result {
        val mean = meanLuminance(px)
        val dark = systemDark || mean < LIGHT_FROST_LUMINANCE
        val scrim = scrimFor(px, dark, if (dark && systemDark) DARK_MODE_MIN_SCRIM else MIN_SCRIM)
        val over = if (dark) BLACK else WHITE
        for (i in px.indices) px[i] = ArtworkTint.blend(px[i], over, scrim) or OPAQUE
        val band = SIZE / 8
        return Result(px, dark, average(px, 0, band), average(px, SIZE / 2 - band / 2, SIZE / 2 + band / 2), average(px, SIZE - band, SIZE), vibrant, seed)
    }

    /** The text colour on a [dark] or light frost. */
    fun textOn(dark: Boolean): Int = if (dark) TEXT_LIGHT else TEXT_DARK

    /**
     * The least scrim (0..1, at least [floor]) under which the text colour reads at 4.5:1, and the 70% secondary text at 3:1, over
     * nearly all of [px]: the brightest (dark frost) or darkest (light frost) twentieth is let off, since a blur leaves no small
     * hot spot under any one glyph.
     */
    fun scrimFor(px: IntArray, dark: Boolean, floor: Float): Float {
        val lum = DoubleArray(px.size) { ArtworkTint.luminance(px[it]) }
        lum.sort()
        val worstIndex = if (dark) ((lum.size - 1) * 0.95).toInt() else ((lum.size - 1) * 0.05).toInt()
        val worst = px.minByOrNull { kotlin.math.abs(ArtworkTint.luminance(it) - lum[worstIndex]) } ?: return floor
        val text = textOn(dark)
        val over = if (dark) BLACK else WHITE
        var a = floor
        while (a < MAX_SCRIM) {
            val bg = ArtworkTint.blend(worst, over, a) or OPAQUE
            val secondary = ArtworkTint.blend(bg, text, SECONDARY_ALPHA)
            if (ArtworkTint.contrast(text, bg) >= ArtworkTint.TEXT_CONTRAST && ArtworkTint.contrast(secondary, bg) >= ArtworkTint.CONTROL_CONTRAST) return a
            a += SCRIM_STEP
        }
        return MAX_SCRIM
    }

    /** [px] ([w] x [h]) as a square of [size], each output pixel the average of the source area it covers (or the nearest one). */
    fun resample(px: IntArray, w: Int, h: Int, size: Int): IntArray {
        val out = IntArray(size * size)
        if (w <= 0 || h <= 0 || px.isEmpty()) return out
        // Centre crop to a square first.
        val side = min(w, h)
        val ox = (w - side) / 2
        val oy = (h - side) / 2
        for (y in 0 until size) {
            for (x in 0 until size) {
                // Bilinear sample at the pixel's centre.
                val fx = ((x + 0.5f) * side / size - 0.5f).coerceIn(0f, side - 1f)
                val fy = ((y + 0.5f) * side / size - 0.5f).coerceIn(0f, side - 1f)
                val x0 = fx.toInt()
                val y0 = fy.toInt()
                val x1 = min(x0 + 1, side - 1)
                val y1 = min(y0 + 1, side - 1)
                val tx = fx - x0
                val ty = fy - y0
                val a = px[(oy + y0) * w + ox + x0]
                val b = px[(oy + y0) * w + ox + x1]
                val c = px[(oy + y1) * w + ox + x0]
                val d = px[(oy + y1) * w + ox + x1]
                out[y * size + x] = ArtworkTint.blend(ArtworkTint.blend(a, b, tx), ArtworkTint.blend(c, d, tx), ty) or OPAQUE
            }
        }
        return out
    }

    /** Pushes each pixel's colour away from its own grey by [amount] (1 = unchanged). */
    fun saturate(px: IntArray, amount: Float) {
        for (i in px.indices) {
            val p = px[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            fun ch(v: Int) = (l + (v - l) * amount).roundToInt().coerceIn(0, 255)
            px[i] = OPAQUE or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
        }
    }

    /** Three box passes of [radius] each way: close to a Gaussian, edges held. */
    fun blur(px: IntArray, w: Int, h: Int, radius: Int) {
        if (radius <= 0) return
        val tmp = IntArray(px.size)
        repeat(BLUR_PASSES) {
            boxPass(px, tmp, w, h, radius, horizontal = true)
            boxPass(tmp, px, w, h, radius, horizontal = false)
        }
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val span = 2 * r + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int {
                val k = i.coerceIn(0, len - 1)
                return if (horizontal) src[line * w + k] else src[k * w + line]
            }
            var sr = 0
            var sg = 0
            var sb = 0
            for (i in -r..r) {
                val p = at(i)
                sr += (p shr 16) and 0xFF
                sg += (p shr 8) and 0xFF
                sb += p and 0xFF
            }
            for (i in 0 until len) {
                val o = OPAQUE or ((sr / span) shl 16) or ((sg / span) shl 8) or (sb / span)
                if (horizontal) dst[line * w + i] = o else dst[i * w + line] = o
                val out = at(i - r)
                val inn = at(i + r + 1)
                sr += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                sg += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                sb += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun meanLuminance(px: IntArray): Double {
        var sum = 0.0
        for (p in px) sum += ArtworkTint.luminance(p)
        return sum / max(1, px.size)
    }

    /** The average colour of rows [from] until [to]. */
    private fun average(px: IntArray, from: Int, to: Int): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (y in from until to) for (x in 0 until SIZE) {
            val p = px[y * SIZE + x]
            r += (p shr 16) and 0xFF
            g += (p shr 8) and 0xFF
            b += p and 0xFF
            n++
        }
        if (n == 0) return OPAQUE
        return OPAQUE or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** The secondary text's share of the text colour over the frost. */
    const val SECONDARY_ALPHA = 0.7f

    /** The page's secondary text as drawn: a little stronger than [scrimFor] allows for, more so on a dark frost, whose text glows less. */
    fun secondaryAlpha(dark: Boolean): Float = if (dark) 0.86f else 0.78f

    /** The text on a dark frost and on a light one: One UI 9.5's own on its player. */
    const val TEXT_LIGHT = 0xFFFAFAFF.toInt()
    const val TEXT_DARK = 0xFF252528.toInt()

    /**
     * The blur: three box passes of this radius each way at [SIZE], close to a Gaussian of sigma 6.5 px, about a twentieth of the
     * cover. Drawn over a phone's page (the square fills its height) that is a blur of roughly 50dp: the cover's shapes are gone, its
     * light and colour are not.
     */
    const val BLUR_RADIUS = 6
    private const val BLUR_PASSES = 3
    private const val SATURATION = 1.35f

    /** A frost lighter than this (mean luminance) takes the light scheme in light mode. */
    private const val LIGHT_FROST_LUMINANCE = 0.4

    /** The least scrim: none on a light frost, a little in dark mode (the page should sit a touch below the phone's other pages). */
    private const val MIN_SCRIM = 0f
    private const val DARK_MODE_MIN_SCRIM = 0.18f
    private const val MAX_SCRIM = 0.92f
    private const val SCRIM_STEP = 0.02f

    private const val OPAQUE = 0xFF000000.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
}
