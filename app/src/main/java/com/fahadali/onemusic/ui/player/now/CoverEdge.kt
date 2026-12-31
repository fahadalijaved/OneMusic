package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import com.fahadali.onemusic.ui.common.CanvasBlur

/**
 * The line round Now Playing's cover, so a white one has an edge on a white page: one pixel, black at 10 % on a light phone and white at
 * 17 % on a dark one. The cover is drawn at many sizes; [shape] keeps the line and its corners what they are at each.
 */
class CoverEdge(context: Context) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = if (CanvasBlur.night(context)) ON_DARK else ON_LIGHT
    }
    private val opacity = paint.alpha
    private var radius = 0f

    /** The corners' [radius] in the cover box's own measure, and the [scale] the box is drawn at. */
    fun shape(radius: Float, scale: Float) {
        val width = 1f / scale.coerceAtLeast(LEAST)
        if (this.radius == radius && paint.strokeWidth == width) return
        this.radius = radius
        paint.strokeWidth = width
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val half = paint.strokeWidth / 2f
        canvas.drawRoundRect(b.left + half, b.top + half, b.right - half, b.bottom - half, radius - half, radius - half, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = opacity * alpha / 255
        shown = alpha
        invalidateSelf()
    }

    private var shown = 255
    override fun getAlpha() = shown

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val ON_LIGHT = 0x1A000000
        const val ON_DARK = 0x2BFFFFFF
        const val LEAST = 0.01f
    }
}
