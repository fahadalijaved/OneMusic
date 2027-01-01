package com.fahadali.onemusic.ui.player

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.sin

/** Overlapping ribbons along the foot of the pill. Decorative motion needs no access to audio. */
class NowBarWave(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val density = resources.displayMetrics.density
    private var glow: Shader? = null
    private var phase = 0f
    private var lastFrame = 0L

    var accent: Int? = null
        set(value) {
            if (field == value) return
            field = value
            glow = null
            invalidate()
        }

    var running = false
        set(value) {
            if (field == value) return
            field = value
            lastFrame = 0
            invalidate()
        }

    // The controls determine the pill height. Only fill the final bounds on FrameLayout's exact pass.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(0, widthMeasureSpec), resolveSize(0, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val motion = running && isShown && windowVisibility == VISIBLE && ValueAnimator.areAnimatorsEnabled()
        if (motion) {
            val time = SystemClock.uptimeMillis()
            phase += (time - lastFrame).coerceAtMost(64L) * 0.0018f
            lastFrame = time
            postInvalidateDelayed(32L)
        }
        val base = accent ?: 0xFFFF448F.toInt()
        if (glow == null) {
            glow = RadialGradient(0f, 0f, 1f, ColorUtils.setAlphaComponent(base, 108),
                ColorUtils.setAlphaComponent(base, 0), Shader.TileMode.CLAMP)
        }
        val save = canvas.save()
        canvas.translate(width * 0.5f, height - density * 0.7f)
        canvas.scale(width * 0.405f, height * 0.71f)
        paint.shader = glow
        canvas.drawRect(-1f, -1f, 1f, 1f, paint)
        paint.shader = null
        canvas.restoreToCount(save)

        val pink = ColorUtils.blendARGB(base, 0xFFFF187A.toInt(), 0.80f)
        val a = sin(phase)
        val b = sin(phase * 1.47f + 1.2f)
        val c = sin(phase * 0.82f + 2.3f)
        ribbon(canvas, 0.42f + 0.09f * b, 0.38f, 5.4f + 1.9f * a, base, 215)
        ribbon(canvas, 0.58f - 0.11f * a, 0.28f, 6.4f + 1.9f * b, pink, 236)
        ribbon(canvas, 0.61f + 0.10f * c, 0.22f, 4.2f + 1.3f * c, ColorUtils.blendARGB(pink, Color.WHITE, 0.62f), 218)
        ribbon(canvas, 0.43f - 0.09f * a, 0.23f, 6.4f + 1.3f * c, Color.WHITE, 249)
    }

    private fun ribbon(canvas: Canvas, peak: Float, spread: Float, rise: Float, color: Int, alpha: Int) {
        val y = height - 0.45f * density
        val x = width * peak
        val top = y - rise * density
        val span = width * spread
        val start = (x - span).coerceAtLeast(width * 0.10f)
        val end = (x + span).coerceAtMost(width * 0.90f)
        path.rewind()
        path.moveTo(start, y)
        path.cubicTo(x - span * 0.46f, y, x - span * 0.39f, top, x, top)
        path.cubicTo(x + span * 0.39f, top, x + span * 0.40f, y, end, y)
        path.close()
        paint.color = color
        paint.alpha = alpha
        canvas.drawPath(path, paint)
    }
}
