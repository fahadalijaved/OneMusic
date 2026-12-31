package com.fahadali.onemusic.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import androidx.appcompat.content.res.AppCompatResources
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.fahadali.onemusic.ui.player.now.ArtworkTint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The widgets' covers: loaded with the app's image loader at the size the widget shows them, cropped to the box's shape and kept
 * small, since every update carries its picture to the launcher (the widget's whole update must stay well under the system's limit,
 * about a quarter of the screen's bytes). At most [MAX_PX] on the long side. A cover in a box ([corner] above 0) has its rounded
 * corners cut into the picture, so it is rounded on every launcher and Android version; the small widget's full-bleed cover is left
 * square for the launcher to round with the widget, and kept RGB_565 when opaque (half the bytes).
 *
 * The cover's colour for the colourful glass (the plain mean of all of it, [mean]) is read from a small copy as it loads, and kept with
 * the picture.
 */
object WidgetArt {

    /** One cover at one size, and its colour. */
    class Art(val bitmap: Bitmap, val colour: Int?)

    /** The colour of the last cover shown: a widget keeps it while the next one loads, rather than going grey between two songs. */
    @Volatile
    var lastColour: Int? = null
        private set

    /** A few recent covers, so progress updates and resizes reuse the picture instead of loading it again. */
    private val cache = object : LruCache<String, Art>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Art) = value.bitmap.allocationByteCount
    }

    /** Keeps [art] as [url]'s cover at its size (tests and previews that have the picture already). */
    fun keep(url: String, art: Art, corner: Float = 0f) {
        cache.put(key(url, art.bitmap.width, art.bitmap.height, corner), art)
    }

    /** The cover of [url] at [widthPx] × [heightPx] if it is already loaded; never loads. */
    fun cached(url: String?, widthPx: Int, heightPx: Int, corner: Float = 0f): Art? = url?.let { cache.get(key(it, widthPx, heightPx, corner)) }

    /**
     * The cover of [url] cropped to [widthPx] × [heightPx] (scaled down to [MAX_PX]), its corners rounded by [corner] of its short
     * side; null without one, or after [timeoutMs]. [keepColour]: it is the song playing, whose colour the music widget keeps ([lastColour]).
     */
    suspend fun load(context: Context, url: String?, widthPx: Int, heightPx: Int, corner: Float = 0f, timeoutMs: Long = LOAD_TIMEOUT_MS, keepColour: Boolean = true): Art? {
        if (url.isNullOrBlank() || widthPx <= 0 || heightPx <= 0) return null
        val (w, h) = capped(widthPx, heightPx)
        val key = key(url, w, h, corner)
        cache.get(key)?.let { return it.also { art -> if (keepColour) lastColour = art.colour } }
        val request = ImageRequest.Builder(context.applicationContext)
            .data(url)
            .size(maxOf(w, h))
            .allowHardware(false)
            .build()
        val result = withTimeoutOrNull(timeoutMs) { SingletonImageLoader.get(context.applicationContext).execute(request) }
        val source = (result as? SuccessResult)?.image?.toBitmap() ?: return null
        val art = withContext(Dispatchers.Default) { fromBitmap(source, w, h, corner) }
        cache.put(key, art)
        if (keepColour) lastColour = art.colour
        return art
    }

    /**
     * [source] centre-cropped into a [width] × [height] picture (scaled down to [MAX_PX]) with corners of [corner] of its short side,
     * and its colour.
     */
    fun fromBitmap(source: Bitmap, width: Int, height: Int, corner: Float = 0f): Art {
        val (w, h) = capped(width, height)
        val opaque = !source.hasAlpha() && corner <= 0f
        val out = Bitmap.createBitmap(w, h, if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
        val scale = maxOf(w.toFloat() / source.width, h.toFloat() / source.height)
        val cropW = (w / scale).toInt().coerceIn(1, source.width)
        val cropH = (h / scale).toInt().coerceIn(1, source.height)
        val left = (source.width - cropW) / 2
        val top = (source.height - cropH) / 2
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        if (corner > 0f) {
            // The picture through a rounded mask: drawn into the rounded shape, then the shape filled with it.
            val layer = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
            val r = corner * minOf(w, h)
            canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(source, Rect(left, top, left + cropW, top + cropH), Rect(0, 0, w, h), paint)
            paint.xfermode = null
            canvas.restoreToCount(layer)
        } else {
            canvas.drawBitmap(source, Rect(left, top, left + cropW, top + cropH), Rect(0, 0, w, h), paint)
        }
        val small = Bitmap.createScaledBitmap(source, TINT_PX, TINT_PX, true)
        val pixels = IntArray(TINT_PX * TINT_PX)
        small.getPixels(pixels, 0, TINT_PX, 0, 0, TINT_PX, TINT_PX)
        if (small !== source) small.recycle()
        return Art(out, mean(pixels))
    }

    /** [res] in white on [colour], [side] square with corners of [corner] of it: for what has no picture. [shift]: that much up and to the left; [res] 0: only the square. */
    fun glyph(context: Context, res: Int, side: Int, corner: Float, colour: Int, shift: Float = 0f): Bitmap {
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawRoundRect(RectF(0f, 0f, side.toFloat(), side.toFloat()), corner * side, corner * side, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour })
        if (res != 0) AppCompatResources.getDrawable(context, res)?.mutate()?.apply {
            setTint(Color.WHITE)
            val at = (side * 0.29f).toInt()
            val by = (side * shift).toInt()
            setBounds(at - by, at - by, side - at - by, side - at - by)
            draw(canvas)
        }
        return out
    }

    /** The mean of [pixels]: what the whole picture looks like from far away. Null for a picture with nothing in it. */
    fun mean(pixels: IntArray): Int? {
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0L
        for (p in pixels) {
            val a = (p ushr 24).toLong()
            r += (p shr 16 and 0xFF) * a
            g += (p shr 8 and 0xFF) * a
            b += (p and 0xFF) * a
            n += a
        }
        if (n == 0L) return null
        return 0xFF000000.toInt() or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** [w] × [h] scaled down so the long side is at most [MAX_PX]. */
    fun capped(w: Int, h: Int): Pair<Int, Int> {
        val long = maxOf(w, h)
        if (long <= MAX_PX) return w to h
        val f = MAX_PX.toFloat() / long
        return (w * f).toInt().coerceAtLeast(1) to (h * f).toInt().coerceAtLeast(1)
    }

    private fun key(url: String, w: Int, h: Int, corner: Float): String {
        val (cw, ch) = capped(w, h)
        return "$cw×$ch r$corner $url"
    }

    const val MAX_PX = 512
    private const val TINT_PX = 48
    private const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    const val LOAD_TIMEOUT_MS = 4_000L
}
