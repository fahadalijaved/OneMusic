package com.fahadali.onemusic.ui.listening

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.fahadali.onemusic.ui.common.CanvasBlur
import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The ground of Your listening: large soft lights on a light grey, or on black by night, in the colours of the time of day. It is
 * painted once, small and blurred, and stands still: the page costs nothing while it is read.
 */
class BriefLight(context: Context, now: LocalDateTime = LocalDateTime.now()) : Drawable() {

    private val night = CanvasBlur.night(context)
    private val ground = if (night) GROUND_NIGHT else GROUND
    private val picture = BriefHour.of(now).let { paint(it.lights(night), it.blur(night)) }
    private val brush = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        isDither = true
        shader = android.graphics.BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    /** The picture is square and as large as the page's longer side, its middle in the page's. */
    override fun onBoundsChange(bounds: Rect) {
        val side = max(bounds.width(), bounds.height()).toFloat()
        brush.shader.setLocalMatrix(
            Matrix().apply {
                setScale(side / PIXELS, side / PIXELS)
                postTranslate(bounds.exactCenterX() - side / 2, bounds.exactCenterY() - side / 2)
            },
        )
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) = canvas.drawRect(bounds, brush)

    private fun paint(lights: List<BriefGlow>, blur: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(PIXELS, PIXELS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ground)
        canvas.scale(PIXELS / FIELD, PIXELS / FIELD)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
        for (light in lights) {
            canvas.save()
            canvas.translate(light.x, light.y)
            canvas.rotate(light.turn)
            canvas.scale(light.wide, light.high)
            paint.color = light.colours.first()
            paint.shader = light.flow?.let { LinearGradient(it[0], it[1], it[2], it[3], light.colours, light.stops, Shader.TileMode.CLAMP) }
            paint.alpha = (light.strength * 255).roundToInt()
            canvas.drawCircle(0f, 0f, 1f, paint)
            canvas.restore()
        }
        val pixels = IntArray(PIXELS * PIXELS)
        bitmap.getPixels(pixels, 0, PIXELS, 0, 0, PIXELS, PIXELS)
        SoftBlur.blur(pixels, PIXELS, (blur * PIXELS / FIELD).roundToInt())
        bitmap.setPixels(pixels, 0, PIXELS, 0, 0, PIXELS, PIXELS)
        return bitmap
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE

    private companion object {
        val GROUND = Color.rgb(0xE6, 0xE6, 0xE6)
        val GROUND_NIGHT = Color.rgb(1, 1, 2)

        /** The lights' places are given on a field this wide and high. */
        const val FIELD = 900f
        const val PIXELS = 180
    }
}

/** One light: its middle and half its width and height on a field of 900, turned by [turn] degrees; one colour, or several along [flow]. */
internal class BriefGlow(
    val x: Float,
    val y: Float,
    val wide: Float,
    val high: Float,
    val turn: Float,
    val strength: Float,
    val colours: IntArray,
    val flow: FloatArray? = null,
    val stops: FloatArray? = null,
)

/** The time of day a brief is read at: its lights are of other colours each time. */
internal enum class BriefHour {
    MORNING, WEEKEND, AFTERNOON, EVENING;

    /** One of its [lights] for all of them, where there is room for one colour only; deep enough for white words on it. */
    val lead: Int
        get() = when (this) {
            MORNING -> 0xFF0077B8.toInt()
            WEEKEND -> 0xFF793E71.toInt()
            AFTERNOON -> 0xFF1B835B.toInt()
            EVENING -> 0xFF6800B8.toInt()
        }

    fun lights(night: Boolean): List<BriefGlow> = when (this) {
        MORNING -> if (night) BriefGlows.MORNING_NIGHT else BriefGlows.MORNING
        WEEKEND -> if (night) BriefGlows.MORNING_NIGHT else BriefGlows.WEEKEND
        AFTERNOON -> if (night) BriefGlows.AFTERNOON_NIGHT else BriefGlows.AFTERNOON
        EVENING -> if (night) BriefGlows.EVENING_NIGHT else BriefGlows.EVENING
    }

    /** How far each of the blur's three passes reaches on the field. */
    fun blur(night: Boolean): Float = when (this) {
        MORNING -> if (night) 58f else 56f
        WEEKEND -> if (night) 58f else 47f
        AFTERNOON, EVENING -> if (night) 46f else 43f
    }

    companion object {
        fun of(now: LocalDateTime): BriefHour = when (now.hour) {
            in 5..11 -> if (now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY) WEEKEND else MORNING
            in 12..16 -> AFTERNOON
            else -> EVENING
        }
    }
}

/** A blur for small pictures without see-through parts: three passes of a running mean along each row and column. */
internal object SoftBlur {
    fun blur(pixels: IntArray, side: Int, reach: Int) {
        if (reach < 1) return
        val from = FloatArray(side)
        val to = FloatArray(side)
        for (shift in intArrayOf(16, 8, 0)) {
            val plane = FloatArray(pixels.size) { (pixels[it] shr shift and 0xFF).toFloat() }
            repeat(3) {
                for (row in 0 until side) line(plane, row * side, 1, side, reach, from, to)
                for (column in 0 until side) line(plane, column, side, side, reach, from, to)
            }
            for (i in pixels.indices) pixels[i] = pixels[i] and (0xFF shl shift).inv() or (plane[i].roundToInt().coerceIn(0, 255) shl shift)
        }
        for (i in pixels.indices) pixels[i] = pixels[i] or (0xFF shl 24)
    }

    private fun line(plane: FloatArray, start: Int, step: Int, side: Int, reach: Int, from: FloatArray, to: FloatArray) {
        for (i in 0 until side) from[i] = plane[start + i * step]
        var sum = 0f
        for (i in -reach..reach) sum += from[i.coerceIn(0, side - 1)]
        val count = 2 * reach + 1
        for (i in 0 until side) {
            to[i] = sum / count
            sum += from[(i + reach + 1).coerceAtMost(side - 1)] - from[(i - reach).coerceAtLeast(0)]
        }
        for (i in 0 until side) plane[start + i * step] = to[i]
    }
}
