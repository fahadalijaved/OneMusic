package com.fahadali.onemusic.ui.player.now

import kotlin.math.PI
import kotlin.math.sin

/**
 * The living frost's blobs: a few large, soft patches of the cover's colours that drift slowly over Now Playing's frost, so the page
 * breathes without changing what it is. [colors] picks them from the frost's palette, [place] says where each one is at a time.
 *
 * Each blob runs its own closed Lissajous path (two slow sines, whole numbers of turns each way) of [LOOPS_S] seconds, so the picture
 * never jumps and comes back to where it was; the loops differ, so the blobs never move in step.
 *
 * Pure (ARGB Ints and floats), so it runs in plain JVM tests.
 */
object LivingFrost {

    /** How many blobs. */
    const val COUNT = 4

    /** Each blob's loop, in seconds (12 to 18): slow enough to stay calm, quick enough to see it drift. */
    val LOOPS_S = floatArrayOf(15f, 12f, 18f, 14f)

    /** Each blob's turns across and down per loop (gentle: one to three). */
    private val TURNS_X = intArrayOf(1, 2, 1, 2)
    private val TURNS_Y = intArrayOf(2, 1, 1, 3)

    /** Where each blob's path is centred, as a share of the page's width and height. */
    private val CENTRE_X = floatArrayOf(0.28f, 0.74f, 0.62f, 0.3f)
    private val CENTRE_Y = floatArrayOf(0.26f, 0.38f, 0.74f, 0.84f)

    /** How far each blob strays from its centre, as a share of the page's width and height. */
    private val REACH_X = floatArrayOf(0.22f, 0.2f, 0.26f, 0.18f)
    private val REACH_Y = floatArrayOf(0.16f, 0.2f, 0.14f, 0.1f)

    /** Where each path starts, as a share of a turn. */
    private val PHASE_X = floatArrayOf(0f, 0.25f, 0.6f, 0.4f)
    private val PHASE_Y = floatArrayOf(0.15f, 0.5f, 0f, 0.8f)

    /** Each blob's radius, as a share of the page's longer side. */
    val RADIUS = floatArrayOf(0.42f, 0.38f, 0.46f, 0.36f)

    /**
     * Where blob [i] is at [seconds], as shares of the page's width and height, into [out] (x at 0, y at 1). Always inside the page
     * (0..1 each way).
     */
    fun place(i: Int, seconds: Double, out: FloatArray) {
        val loop = LOOPS_S[i].toDouble()
        val turn = ((seconds % loop) + loop) % loop / loop
        out[0] = CENTRE_X[i] + REACH_X[i] * sin(2 * PI * (TURNS_X[i] * turn + PHASE_X[i])).toFloat()
        out[1] = CENTRE_Y[i] + REACH_Y[i] * sin(2 * PI * (TURNS_Y[i] * turn + PHASE_Y[i])).toFloat()
    }

    /**
     * The blobs' colours on [frost]: the cover's own colour, its most colourful tone, a muted one and a neighbour of the colourful
     * one, as light as a dark frost's glow or as pale as a light frost's, and never so far that the page's text ([Frost.textOn])
     * drops under 4.5:1 on them. Null for a frost without a cover (it stays still).
     */
    fun colors(frost: Frost.Result): IntArray? {
        val dominant = frost.seed ?: return null
        val vibrant = frost.vibrant ?: dominant
        val hsl = ArtworkTint.toHsl(dominant)
        val muted = ArtworkTint.fromHsl(hsl[0], hsl[1] * MUTED_SATURATION, hsl[2])
        val v = ArtworkTint.toHsl(vibrant)
        val neighbour = ArtworkTint.fromHsl((v[0] + NEIGHBOUR_HUE) % 360f, v[1], v[2])
        val text = Frost.textOn(frost.dark)
        val lightness = if (frost.dark) DARK_LIGHTNESS else LIGHT_LIGHTNESS
        return intArrayOf(dominant, vibrant, muted, neighbour).mapIndexed { i, c ->
            readableUnder(ArtworkTint.tone(c, lightness[i]).withSaturation(c, frost.dark), text)
        }.toIntArray()
    }

    /** [this] tone at [source]'s saturation, held to what reads as a glow behind the page (not a paint). */
    private fun Int.withSaturation(source: Int, dark: Boolean): Int {
        val hsl = ArtworkTint.toHsl(this)
        val s = ArtworkTint.toHsl(source)[1].coerceAtMost(if (dark) MAX_SATURATION_DARK else MAX_SATURATION_LIGHT)
        return ArtworkTint.fromHsl(hsl[0], s, hsl[2])
    }

    /** [color] moved away from [text] (toward black under white text, toward white under dark text) until the text reads on it. */
    fun readableUnder(color: Int, text: Int): Int {
        if (ArtworkTint.contrast(text, color) >= ArtworkTint.TEXT_CONTRAST) return color
        val toward = if (ArtworkTint.luminance(text) > 0.5) BLACK else WHITE
        var c = color
        for (step in 1..STEPS) {
            c = ArtworkTint.blend(color, toward, step / STEPS.toFloat()) or OPAQUE
            if (ArtworkTint.contrast(text, c) >= ArtworkTint.TEXT_CONTRAST) return c
        }
        return c
    }

    /** How strongly the blobs are laid on the frost (0..1): enough to see them move, little enough that the frost stays the frost. */
    const val STRENGTH_DARK = 0.55f
    const val STRENGTH_LIGHT = 0.5f

    private val DARK_LIGHTNESS = floatArrayOf(0.34f, 0.4f, 0.28f, 0.32f)
    private val LIGHT_LIGHTNESS = floatArrayOf(0.8f, 0.76f, 0.86f, 0.82f)
    private const val MAX_SATURATION_DARK = 0.7f
    private const val MAX_SATURATION_LIGHT = 0.6f
    private const val MUTED_SATURATION = 0.35f
    private const val NEIGHBOUR_HUE = 28f
    private const val STEPS = 20
    private const val OPAQUE = 0xFF000000.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
}
