package com.fahadali.onemusic.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * The few drawing helpers a lyrics card needs, on a plain software [Canvas] (identical from Android 8 up, no hardware layers): the
 * system font at a weight, text cut to a width, the cover in a rounded square, OneMusic's note mark, and the blurred, dimmed cover the
 * card sits on (drawn once, from a small copy).
 */
object CardPaint {

    /** The system font (One UI's on a Galaxy) at [weight] (100..900), [size] px, in [color]. */
    fun text(size: Float, color: Int, weight: Int): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = size
        this.color = color
        typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, weight, false)
        } else {
            if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    /** [text] cut with "…" to fit [width] px in [paint]. */
    fun ellipsised(text: String, paint: TextPaint, width: Float): String =
        TextUtils.ellipsize(text, paint, width.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()

    /** The cover in a [size] px rounded square at ([x], [y]); a veil with the note mark when there is none. */
    fun drawArtwork(canvas: Canvas, cover: Bitmap?, x: Float, y: Float, size: Float, radius: Float) {
        val box = RectF(x, y, x + size, y + size)
        val clip = Path().apply { addRoundRect(box, radius, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        if (cover != null) {
            canvas.drawBitmap(cover, centreSquare(cover), box, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        } else {
            canvas.drawRect(box, Paint().apply { color = 0x33FFFFFF })
            val mark = size * 0.5f
            drawMark(canvas, x + (size - mark) / 2f, y + (size + mark) / 2f, mark, 0x99FFFFFF.toInt())
        }
        canvas.restore()
        // A hairline edge, so a dark cover still has one on a dark card.
        val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = 0x26FFFFFF
        }
        canvas.drawRoundRect(box, radius, radius, rim)
    }

    /** OneMusic's note mark, [height] px tall, its bottom on [baseline], from [x]. Returns its width. */
    fun drawMark(canvas: Canvas, x: Float, baseline: Float, height: Float, color: Int): Float {
        // The launcher's note on its 24-unit grid: a flag (11.5..17.5 x 4..17) and a head (centre 10,17, radius 3.5); 4..20.5 tall.
        val unit = height / 16.5f
        val top = baseline - height
        fun px(gx: Float) = x + (gx - 6.5f) * unit
        fun py(gy: Float) = top + (gy - 4f) * unit
        val path = Path().apply {
            moveTo(px(11.5f), py(4f))
            lineTo(px(17.5f), py(4f))
            lineTo(px(17.5f), py(7.5f))
            lineTo(px(13.5f), py(7.5f))
            lineTo(px(13.5f), py(17f))
            lineTo(px(11.5f), py(17f))
            close()
            addCircle(px(10f), py(17f), 3.5f * unit, Path.Direction.CW)
        }
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        return 11f * unit
    }

    /**
     * The card's backdrop, [width] x [height]: the cover blurred and dimmed to [dim] of its brightness, or a dark wash without one.
     * Blurred on a copy a few dozen pixels wide (three box passes, close to a Gaussian) and drawn back up smoothed, so a full-size
     * blur is never run.
     */
    fun backdrop(cover: Bitmap?, width: Int, height: Int, dim: Float = DIM): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawBackdrop(Canvas(out), cover, width, height, dim)
        return out
    }

    /** Draws [backdrop] onto [canvas]. */
    fun drawBackdrop(canvas: Canvas, cover: Bitmap?, width: Int, height: Int, dim: Float = DIM) {
        if (cover == null) {
            val wash = Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, height.toFloat(), 0xFF2B2D33.toInt(), 0xFF121316.toInt(), Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), wash)
            return
        }
        val smallW = SMALL_PX
        val smallH = (SMALL_PX * height / width.toFloat()).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        val crop = centreCrop(cover, smallW / smallH.toFloat())
        Canvas(small).drawBitmap(cover, crop, Rect(0, 0, smallW, smallH), Paint(Paint.FILTER_BITMAP_FLAG))
        blur(small, BLUR_RADIUS)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(small, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        canvas.drawColor(Color.argb(((1f - dim) * 255).roundToInt(), 0, 0, 0))
        small.recycle()
    }

    /** The cover for a card, decoded at most [sizePx] square, software (a software canvas cannot draw a hardware bitmap); null if none. */
    suspend fun loadCover(context: Context, url: String?, sizePx: Int = COVER_PX): Bitmap? {
        if (url.isNullOrBlank()) return null
        val request = ImageRequest.Builder(context.applicationContext).data(url).size(sizePx).allowHardware(false).build()
        val result = withTimeoutOrNull(COVER_TIMEOUT_MS) { SingletonImageLoader.get(context.applicationContext).execute(request) }
        return (result as? SuccessResult)?.image?.toBitmap()
    }

    /** Three box-blur passes of [radius] px over [bitmap], in place (rows, then columns). */
    fun blur(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        val scratch = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        repeat(3) {
            boxPass(pixels, scratch, w, h, radius, horizontal = true)
            boxPass(scratch, pixels, w, h, radius, horizontal = false)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val span = 2 * r + 1
        for (line in 0 until lines) {
            var a = 0
            var red = 0
            var green = 0
            var blue = 0
            fun at(i: Int): Int {
                val k = i.coerceIn(0, length - 1)
                return if (horizontal) src[line * w + k] else src[k * w + line]
            }
            for (i in -r..r) {
                val c = at(i)
                a += c ushr 24; red += (c shr 16) and 0xFF; green += (c shr 8) and 0xFF; blue += c and 0xFF
            }
            for (i in 0 until length) {
                val index = if (horizontal) line * w + i else i * w + line
                dst[index] = ((a / span) shl 24) or ((red / span) shl 16) or ((green / span) shl 8) or (blue / span)
                val out = at(i - r)
                val add = at(i + r + 1)
                a += (add ushr 24) - (out ushr 24)
                red += ((add shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                green += ((add shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                blue += (add and 0xFF) - (out and 0xFF)
            }
        }
    }

    private fun centreSquare(bitmap: Bitmap): Rect = centreCrop(bitmap, 1f)

    /** The middle of [bitmap] at [aspect] (width / height). */
    private fun centreCrop(bitmap: Bitmap, aspect: Float): Rect {
        val w = bitmap.width
        val h = bitmap.height
        return if (w / h.toFloat() > aspect) {
            val cw = (h * aspect).roundToInt().coerceIn(1, w)
            Rect((w - cw) / 2, 0, (w - cw) / 2 + cw, h)
        } else {
            val ch = (w / aspect).roundToInt().coerceIn(1, h)
            Rect(0, (h - ch) / 2, w, (h - ch) / 2 + ch)
        }
    }

    /** The cover at this share of its brightness behind the words (white type stays readable on a bright cover). */
    const val DIM = 0.6f

    /** The blur's small copy is this wide; the radius is in its pixels (about sigma 12 at a quarter of a 1080 card). */
    private const val SMALL_PX = 54
    private const val BLUR_RADIUS = 3

    private const val COVER_PX = 512
    private const val COVER_TIMEOUT_MS = 8_000L
}
