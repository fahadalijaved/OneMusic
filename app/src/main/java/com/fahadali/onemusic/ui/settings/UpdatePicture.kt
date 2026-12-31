package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.ThemeColors
import kotlin.math.max

/** The picture over a newer version's words: rings of light around one another, as a record's grooves catch it. Drawn for any size. */
class UpdatePicture(context: Context) : Drawable() {

    private val night = CanvasBlur.night(context)
    private val ground = Paint().apply { isDither = true }
    private val rings = List(RINGS.size) { Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true } }

    override fun onBoundsChange(bounds: Rect) {
        if (bounds.isEmpty) return
        val left = bounds.left.toFloat()
        val top = bounds.top.toFloat()
        val bottom = bounds.bottom.toFloat()
        ground.shader = LinearGradient(left, bottom, bounds.right.toFloat(), top, if (night) GROUND_NIGHT else GROUND, null, Shader.TileMode.CLAMP)
        val side = side(bounds)
        rings.forEachIndexed { i, paint ->
            val r = RINGS[i] * side
            // Bright at its rim, gone further in; blue below, rose above.
            val light = RadialGradient(x(bounds), y(bounds), r, FALL, FALL_AT, Shader.TileMode.CLAMP)
            val colours = LinearGradient(0f, y(bounds), 0f, y(bounds) - r, COLOURS, COLOURS_AT, Shader.TileMode.CLAMP)
            paint.shader = ComposeShader(colours, light, PorterDuff.Mode.DST_IN)
            paint.alpha = if (night) BY_NIGHT else 255
        }
    }

    override fun draw(canvas: Canvas) {
        val at = bounds
        val saved = canvas.save()
        canvas.clipRect(at)
        canvas.drawRect(at, ground)
        rings.forEachIndexed { i, paint -> canvas.drawCircle(x(at), y(at), RINGS[i] * side(at), paint) }
        canvas.restoreToCount(saved)
    }

    private fun side(at: Rect) = max(at.width() / 1.6f, at.height().toFloat())
    private fun x(at: Rect) = at.left + at.width() * 0.86f
    private fun y(at: Rect) = at.bottom + side(at) * 0.06f

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

    private companion object {
        /** From the largest to the smallest, of the picture's side. */
        val RINGS = floatArrayOf(1.06f, 0.78f, 0.52f, 0.28f)
        val COLOURS = intArrayOf(0xFF5FE3E0.toInt(), 0xFF6E9BFA.toInt(), 0xFF8D86EC.toInt(), 0xFFD873B4.toInt(), 0xFFFB6C93.toInt())
        val COLOURS_AT = floatArrayOf(0.02f, 0.28f, 0.48f, 0.76f, 1f)
        val FALL = floatArrayOf(0f, 0.02f, 0.12f, 0.36f, 0.72f, 0.96f).map { Color.argb((it * 255).toInt(), 0, 0, 0) }.toIntArray()
        val FALL_AT = floatArrayOf(0.5f, 0.6f, 0.72f, 0.84f, 0.95f, 1f)
        val GROUND = intArrayOf(0xFFD3E0F3.toInt(), 0xFFE9E2F1.toInt(), 0xFFF4E8EE.toInt())
        val GROUND_NIGHT = intArrayOf(0xFF0C1322.toInt(), 0xFF150F22.toInt(), 0xFF1C1019.toInt())
        const val BY_NIGHT = 190
    }
}

/** The page's ground with [picture] at its top, [high] pixels of it, that goes up with what is scrolled ([up]) under the bar. */
class PictureGround(context: Context, private val picture: Drawable) : Drawable() {

    private val page = ThemeColors.page(context)

    var high = 0
        set(value) {
            field = value
            picture.setBounds(bounds.left, bounds.top, bounds.right, bounds.top + value)
            invalidateSelf()
        }
    var up = 0
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    override fun onBoundsChange(bounds: Rect) {
        high = high
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(page)
        if (high <= up) return
        canvas.translate(0f, -up.toFloat())
        picture.draw(canvas)
        canvas.translate(0f, up.toFloat())
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
