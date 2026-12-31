package com.fahadali.onemusic.ui.listening

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * [bars] (0 to 1) as small round pillars from edge to edge, without words: how the days went, at a glance. The one that is still going on
 * ([now], today's) stands out; a day without music, and one still to come, is a dot.
 */
class BriefBars(private val bars: List<Float>, private val now: Int, colour: Int, private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val full = paint.alpha

    override fun draw(canvas: Canvas) {
        if (bars.isEmpty() || bounds.isEmpty) return
        val wide = minOf(bounds.width() / bars.size.toFloat() * SHARE, MOST_DP * density)
        val step = if (bars.size > 1) (bounds.width() - wide) / (bars.size - 1) else 0f
        bars.forEachIndexed { i, share ->
            val high = maxOf(bounds.height() * share, wide)
            val left = bounds.left + step * i
            paint.alpha = (full * if (i == now) 1f else if (share > 0f) BEFORE else FAINT).toInt()
            canvas.drawRoundRect(left, bounds.bottom - high, left + wide, bounds.bottom.toFloat(), wide / 2, wide / 2, paint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val SHARE = 0.56f
        const val MOST_DP = 8f
        const val BEFORE = 0.66f
        const val FAINT = 0.42f
    }
}
