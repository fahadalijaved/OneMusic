package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import androidx.appcompat.widget.SeslSeekBar
import com.fahadali.onemusic.ui.oneui95.Slider
import androidx.core.graphics.ColorUtils
import androidx.core.view.animation.PathInterpolatorCompat
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Now Playing's seek bar, as One UI 9.5's own media player has it: a straight bar with a ringed handle that glows, a small gap, and
 * the rest of the song as a plain line. While the song plays, waves in shades of the bar's colour stand on the part played and drift
 * toward the handle, each with a length and height of its own. They are flat at both ends, and lie down when the song pauses. What is
 * loaded ahead shows a little brighter.
 *
 * Touch, keys and TalkBack are the seek bar's own ([SeslSeekBar]); this only draws it.
 */
class WaveSeekBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : Slider(context, attrs) {

    /** The song plays and the page is up: the waves stand and drift. */
    var running = false
        set(value) {
            if (field == value) return
            field = value
            settle()
        }

    /** One wave: [length] in thirds of the bar, [height] of the tallest, where it starts ([turn]) and how it lies on the ones before. */
    private class Wave(val length: Float, val height: Float, val turn: Float, val lightens: Boolean) {
        var color = 0
    }

    private val deep = Wave(length = 1 / 2f, height = 0.4f, turn = 5.03f, lightens = true)
    private val warm = Wave(length = 1 / 1.7f, height = 0.55f, turn = 3.77f, lightens = true)
    private val soft = Wave(length = 1 / 1.3f, height = 0.7f, turn = 2.51f, lightens = false)
    private val haze = Wave(length = 1 / 0.9f, height = 0.85f, turn = 1.26f, lightens = false)
    private val main = Wave(length = 1 / 0.7f, height = 1f, turn = 0f, lightens = false)

    /** From the back to the front. */
    private val waves = listOf(main, soft, warm, deep, haze)

    private val density = resources.displayMetrics.density
    private val line = LINE_DP * density
    private val radius = HANDLE_DP / 2 * density
    private val glowRadius = GLOW_DP * density

    private val played = stroke(line, Paint.Cap.ROUND)
    private val rest = stroke(line, Paint.Cap.ROUND)
    private val loaded = stroke(line, Paint.Cap.ROUND)
    private val ring = stroke(RING_DP * density, Paint.Cap.BUTT).apply { color = Color.WHITE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val lighten = PorterDuffXfermode(PorterDuff.Mode.SCREEN)

    private var handle = 0

    /** How high the waves stand, 0 (flat) to 1. */
    private var standing = 0f
    private val spring = SpringAnimation(FloatValueHolder(0f)).apply {
        minimumVisibleChange = 0.01f
        spring = SpringForce(0f).setStiffness(SETTLE_STIFFNESS).setDampingRatio(SpringForce.DAMPING_RATIO_NO_BOUNCY)
        addUpdateListener { _, value, _ ->
            standing = value.coerceIn(0f, 1f)
            invalidate()
        }
    }

    /** How long the waves have drifted, in seconds, and when that was. */
    private var drifted = 0f
    private var drawnAt = 0L

    init {
        // The glow round the handle, and the tallest wave.
        minimumHeight = (2 * GLOW_DP * density).toInt()
        setColors(Color.BLACK, Color.BLACK)
    }

    private fun stroke(width: Float, cap: Paint.Cap) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = cap
    }

    /** The bar, the handle and the waves in [accent] and its shades; the line ahead is a wash of [text], brighter where it is loaded. */
    fun setColors(accent: Int, text: Int) {
        played.color = accent
        main.color = accent
        val hsv = FloatArray(3).also { Color.colorToHSV(accent, it) }
        /** [accent] turned by [degrees], with this much more or less colour and light. */
        fun shade(degrees: Float, colour: Float, light: Float) =
            Color.HSVToColor(floatArrayOf((hsv[0] + degrees) % 360f, (hsv[1] * colour).coerceAtMost(1f), (hsv[2] * light).coerceAtMost(1f)))
        // On a light page the bar is a deep colour: its shades stay deep, or they would sink into the page.
        val onLight = ColorUtils.calculateLuminance(accent) < DEEP
        when {
            hsv[1] < COLOURED -> {
                soft.color = ColorUtils.blendARGB(accent, Color.GRAY, 0.35f)
                warm.color = ColorUtils.blendARGB(accent, Color.GRAY, 0.5f)
                deep.color = ColorUtils.blendARGB(accent, Color.GRAY, 0.75f)
            }
            onLight -> {
                soft.color = shade(0f, 0.8f, 1.35f)
                warm.color = shade(WARM_DEGREES, 1f, 0.8f)
                deep.color = shade(0f, 1f, 0.4f)
            }
            else -> {
                soft.color = shade(0f, 0.58f, 1.4f)
                warm.color = shade(WARM_DEGREES, 1.2f, 1.06f)
                deep.color = shade(0f, 1f, 0.8f)
            }
        }
        haze.color = ColorUtils.setAlphaComponent(if (onLight) accent else ColorUtils.blendARGB(accent, Color.WHITE, 0.25f), HAZE_ALPHA)
        // The ring is white: a bar as light as that has a dark handle in it.
        handle = if (ColorUtils.calculateContrast(Color.WHITE, accent or OPAQUE) < RING_SHOWS) ColorUtils.blendARGB(accent, Color.BLACK, 0.72f) else accent
        glow.shader = RadialGradient(
            0f, 0f, glowRadius, intArrayOf(ColorUtils.setAlphaComponent(accent, GLOW_ALPHA), ColorUtils.setAlphaComponent(accent, 0)),
            floatArrayOf(HANDLE_DP / 2 / GLOW_DP, 1f), Shader.TileMode.CLAMP,
        )
        rest.color = ColorUtils.setAlphaComponent(text, REST_ALPHA)
        loaded.color = ColorUtils.setAlphaComponent(text, LOADED_ALPHA)
        invalidate()
    }

    private fun settle() {
        val to = if (running && ValueAnimator.areAnimatorsEnabled()) 1f else 0f
        if (!isAttachedToWindow || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
            spring.cancel()
            standing = to
            invalidate()
            return
        }
        spring.setStartValue(standing)
        spring.animateToFinalPosition(to)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        spring.cancel()
        standing = if (running && ValueAnimator.areAnimatorsEnabled()) 1f else 0f
    }

    @Synchronized
    override fun onDraw(canvas: Canvas) {
        val left = paddingLeft + line / 2
        val right = width - paddingRight - line / 2
        if (right <= left) return
        val y = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val save = canvas.save()
        if (layoutDirection == LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, width / 2f, 0f)
        val span = right - left
        val range = (max - min).coerceAtLeast(1).toFloat()
        // The handle stays whole at both ends.
        val from = left + radius - line / 2
        val to = right - radius + line / 2
        val at = from + (to - from) * ((progress - min) / range).coerceIn(0f, 1f)
        val ahead = left + span * ((secondaryProgress - min) / range).coerceIn(0f, 1f)
        if (isEnabled) {
            val next = at + radius + (RING_DP / 2 + GAP_DP) * density + line / 2
            if (next < right) canvas.drawLine(next, y, right, y, rest)
            if (next < ahead) canvas.drawLine(next, y, ahead, y, loaded)
            drawWaves(canvas, left, at, y - line / 2, span)
            canvas.drawLine(left, y, at, y, played)
            canvas.translate(at, y)
            canvas.drawCircle(0f, 0f, glowRadius, glow)
            fill.color = handle
            canvas.drawCircle(0f, 0f, radius - ring.strokeWidth / 2, fill)
            canvas.drawCircle(0f, 0f, radius, ring)
        } else {
            canvas.drawLine(left, y, right, y, rest)
        }
        canvas.restoreToCount(save)
        if (running && standing > 0f && ValueAnimator.areAnimatorsEnabled()) postInvalidateOnAnimation()
    }

    /** The waves on the bar's upper edge ([ground]) from [left] to the handle at [end]; [span] is the whole bar. */
    private fun drawWaves(canvas: Canvas, left: Float, end: Float, ground: Float, span: Float) {
        val now = drawingTime
        if (running && drawnAt != 0L) drifted += (now - drawnAt).coerceIn(0, MOST_FRAME_MS) / 1_000f
        drawnAt = now
        val long = end - left
        // Little of the song played: small waves, so they do not stand steep.
        val tall = TALL_DP * density * standing * (long / (span / 6)).coerceIn(0f, 1f)
        if (tall < 1f) return
        // On a layer of their own: they lighten each other, never the page behind them.
        val layer = canvas.saveLayer(left, ground - 2 * TALL_DP * density, end, ground + 1, null)
        for (wave in waves) {
            shape.rewind()
            shape.moveTo(left, ground + 1)
            val step = STEP_DP * density
            var x = left
            while (true) {
                shape.lineTo(x, ground - rise(wave, x - left, long, span) * tall)
                if (x >= end) break
                x = minOf(x + step, end)
            }
            shape.lineTo(end, ground + 1)
            shape.close()
            fill.color = wave.color
            fill.xfermode = if (wave.lightens) lighten else null
            canvas.drawPath(shape, fill)
        }
        fill.xfermode = null
        canvas.restoreToCount(layer)
    }

    /** How high [wave] stands [x] along the [long] played part, 0 to 2: the envelope takes it down to the bar at both ends. */
    private fun rise(wave: Wave, x: Float, long: Float, span: Float): Float {
        val fromEnd = (minOf(x, long - x) / (long / 2)).coerceIn(0f, 1f)
        val open = 2 * sqrt(fromEnd) - fromEnd
        val angle = 2 * PI * CYCLES * x / (span * wave.length) - DRIFT * drifted + wave.turn
        return wave.height * open * (1 - open * sin(angle).toFloat()) * ENDS.getInterpolation(fromEnd)
    }

    private companion object {
        const val LINE_DP = 5f
        const val HANDLE_DP = 14f
        const val RING_DP = 2f
        const val GLOW_DP = 14f
        const val GAP_DP = 3.5f

        /** Half of the tallest wave at its highest. */
        const val TALL_DP = 5f
        const val STEP_DP = 2f

        /** A wave of length 1 goes up and down this often along the whole bar. */
        const val CYCLES = 3

        /** Radians a second: every wave comes round in 1.4 s. */
        const val DRIFT = 4.5f
        const val SETTLE_STIFFNESS = 200f
        const val MOST_FRAME_MS = 64L
        /** The rest of the song: One UI's 40 %. What is loaded of it lies over that. */
        const val REST_ALPHA = 0x66
        const val LOADED_ALPHA = 0x38
        const val GLOW_ALPHA = 0x77
        const val HAZE_ALPHA = 0x40
        const val WARM_DEGREES = 8f
        const val COLOURED = 0.1f
        const val DEEP = 0.18
        const val RING_SHOWS = 1.35
        const val OPAQUE = 0xFF000000.toInt()
        val ENDS = PathInterpolatorCompat.create(0.22f, 0.25f, 0.63f, 1f)
    }
}
