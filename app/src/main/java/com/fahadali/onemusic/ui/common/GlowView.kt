package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A soft light behind a few large words, as One UI 9.5 has on its quiet pages: a leaning oval that melts away to all sides, pink at the
 * upper right and violet blue at the lower left, the same by day and by night. Drawn here, [WIDTH] by [HEIGHT] dp, smaller where there is
 * less room.
 */
class GlowView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val paint = Paint().apply { isDither = true }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        setMeasuredDimension(
            resolveSize((WIDTH * density).roundToInt(), widthMeasureSpec),
            resolveSize((HEIGHT * density).roundToInt(), heightMeasureSpec),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = light(w, h)

    private fun light(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        val unit = min(w / WIDTH, h / HEIGHT)
        val x = w / 2f
        val y = h / 2f
        // The colours run across it, from the lower left to the upper right.
        val colours = LinearGradient(
            x + ACROSS_X * FROM * unit, y + ACROSS_Y * FROM * unit, x + ACROSS_X * TO * unit, y + ACROSS_Y * TO * unit,
            COLOURS, null, Shader.TileMode.CLAMP,
        )
        // How much of them is seen: a circle of light, made an oval and leaned.
        val light = RadialGradient(0f, 0f, 1f, LIGHT, null, Shader.TileMode.CLAMP)
        light.setLocalMatrix(
            Matrix().apply {
                setScale(HALF_LONG * unit, HALF_SHORT * unit)
                postRotate(LEAN)
                postTranslate(x, y)
            },
        )
        paint.shader = ComposeShader(colours, light, PorterDuff.Mode.DST_IN)
    }

    override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)

    private companion object {
        const val WIDTH = 320f
        const val HEIGHT = 380f

        /** From its middle to where nothing is left of it, along and across, and how far it leans. */
        const val HALF_LONG = 200f
        const val HALF_SHORT = 171f
        const val LEAN = 73.5f

        /** The way the colours go, and between which distances from the middle. */
        const val ACROSS_X = 0.643f
        const val ACROSS_Y = -0.766f
        const val FROM = -140f
        const val TO = 100f

        /** Every 40 of them. */
        val COLOURS = intArrayOf(0xFF433FE7.toInt(), 0xFF5046E3.toInt(), 0xFF7050D4.toInt(), 0xFF9E5EC0.toInt(), 0xFFC96BAE.toInt(), 0xFFE273A2.toInt(), 0xFFEB759E.toInt())

        /** Its strength from the middle outwards, in even steps. */
        val LIGHT = floatArrayOf(0.348f, 0.345f, 0.336f, 0.316f, 0.284f, 0.240f, 0.187f, 0.131f, 0.081f, 0.044f, 0.019f, 0.006f, 0f)
            .map { Color.argb((it * 255).roundToInt(), 0, 0, 0) }.toIntArray()
    }
}
