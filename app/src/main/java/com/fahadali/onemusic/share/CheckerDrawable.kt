package com.fahadali.onemusic.share

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** A faint checkerboard in [ink] behind a transparent picture (the Clear card's preview), so its see-through parts read as such. */
class CheckerDrawable(ink: Int, private val cellPx: Int = 24) : Drawable() {
    private val paint = Paint().apply {
        val tile = Bitmap.createBitmap(cellPx * 2, cellPx * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val p = Paint().apply { color = ink }
        c.drawRect(0f, 0f, cellPx.toFloat(), cellPx.toFloat(), p)
        c.drawRect(cellPx.toFloat(), cellPx.toFloat(), cellPx * 2f, cellPx * 2f, p)
        shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    override fun draw(canvas: Canvas) = canvas.drawRect(bounds, paint)
    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }
    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
