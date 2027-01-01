package com.fahadali.onemusic.ui.common

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.SweepGradient
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.min

/**
 * The light that can run round a card's edge in One UI 9.5: two tails opposite each other, coral into lilac and blue into mint, each
 * half the way round long, thinning out behind. Here it is a line just inside a pill's edge, with a soft glow from it inwards.
 *
 * It is one stroke, coloured by a sweep round the middle whose stops lie evenly along the edge.
 */
class RunningLight(density: Float, widthDp: Float = WIDTH_DP) {
    private val wide = widthDp * density
    private val path = Path()
    private val pill = Path()
    private val at = RectF()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { style = Paint.Style.STROKE }

    /** The sweep is made for a square and pressed into the pill's shape, so its ends get as many of the stops as they are long. */
    private val press = Matrix()
    private var ready = false

    /** Where each stop is: its turn round the middle (0..1, rising), and its share of the way along the edge. */
    private val turns = FloatArray(STOPS + 2)
    private val along = FloatArray(STOPS + 2)
    private val colours = IntArray(STOPS + 2)

    fun resize(width: Int, height: Int) {
        at.set(0f, 0f, width.toFloat(), height.toFloat())
        at.inset(wide / 2, wide / 2)
        path.reset()
        pill.reset()
        ready = at.width() > 0f && at.height() > 0f
        if (!ready) return
        val r = min(at.width(), at.height()) / 2
        path.addRoundRect(at, r, r, Path.Direction.CW)
        pill.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, Path.Direction.CW)
        press.setScale(1f, at.height() / at.width())
        press.postTranslate(at.centerX(), at.centerY())
        val measure = PathMeasure(path, true)
        val p = FloatArray(2)
        val stops = (0 until STOPS).map { i ->
            measure.getPosTan(measure.length * i / STOPS, p, null)
            val angle = atan2((p[1] - at.centerY()) / at.height(), (p[0] - at.centerX()) / at.width()) / (2 * PI.toFloat())
            (if (angle < 0f) angle + 1f else angle) to i.toFloat() / STOPS
        }.sortedBy { it.first }
        stops.forEachIndexed { i, (turn, share) ->
            turns[i + 1] = turn
            along[i + 1] = share
        }
        // The sweep's seam, at the right end: the same on both its sides.
        turns[0] = 0f
        turns[STOPS + 1] = 1f
        along[0] = along[1]
        along[STOPS + 1] = along[1]
    }

    /** Draws it [seconds] on its way, at [strength] (0..1). */
    fun draw(canvas: Canvas, seconds: Float, strength: Float) {
        if (!ready || strength <= 0f) return
        val head = seconds * SPEED
        for (i in colours.indices) colours[i] = colourAt(head - along[i])
        line.shader = SweepGradient(0f, 0f, colours, turns).apply { setLocalMatrix(press) }
        canvas.save()
        canvas.clipPath(pill)
        for (layer in 0..GLOW.size) {
            val glow = layer < GLOW.size
            line.alpha = (255 * strength * if (glow) GLOW[layer] else 1f).toInt()
            line.strokeWidth = if (glow) wide * GLOW_WIDTH[layer] else wide
            canvas.drawPath(path, line)
        }
        canvas.restore()
    }

    /** The light [back] ways round behind the first head; the second tail begins half way. */
    private fun colourAt(back: Float): Int {
        val whole = back.mod(1f)
        val tail = if (whole < TAIL) 0 else 1
        val behind = (whole - tail * TAIL) / TAIL
        // The head comes up over a tenth of it; behind, it thins out to nothing.
        val body = min(1f, behind / HEAD) * (1f - behind)
        return ColorUtils.setAlphaComponent(ColorUtils.blendARGB(COLOURS[tail * 2], COLOURS[tail * 2 + 1], behind), (255 * body).toInt())
    }

    companion object {
        const val WIDTH_DP = 2.5f
        private const val STOPS = 160

        /** Rounds a second, and how much of the way round each tail is. */
        const val SPEED = 0.4f
        private const val TAIL = 0.5f
        private const val HEAD = 0.1f

        /** The glow: wide and faint first, closer and stronger over it; how strong, and how many lines wide. */
        private val GLOW = floatArrayOf(0.07f, 0.09f, 0.12f)
        private val GLOW_WIDTH = floatArrayOf(4.2f, 3f, 2f)

        /** Each tail's colour at its head and at its end. */
        private val COLOURS = intArrayOf(0xFFFF8D7A.toInt(), 0xFFC2B2FF.toInt(), 0xFF8BBDFF.toInt(), 0xFF88E6E3.toInt())

        /** One way round. */
        const val ROUND_MS = (1000 / SPEED).toLong()
        const val FADE_MS = 300L
    }
}
