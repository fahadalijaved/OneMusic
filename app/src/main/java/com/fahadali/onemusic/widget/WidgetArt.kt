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
import kotlin.math.roundToInt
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
    class Art(val bitmap: Bitmap, val colour: Int?, val strip: Strip? = null)

    /** The frosted foot of a cover that fills its widget: its colour on the whole, and white or near-black for what is written on it. */
    class Strip(val colour: Int, val ink: Int)

    /** The colour of the last cover shown: a widget keeps it while the next one loads, rather than going grey between two songs. */
    @Volatile
    var lastColour: Int? = null
        private set

    /** A few recent covers, so progress updates and resizes reuse the picture instead of loading it again. */
    private val cache = object : LruCache<String, Art>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Art) = value.bitmap.allocationByteCount
    }

    /** Keeps [art] as [url]'s cover at its size (tests and previews that have the picture already). */
    fun keep(url: String, art: Art, corner: Float = 0f, strip: Float = 0f) {
        cache.put(key(url, art.bitmap.width, art.bitmap.height, corner, strip), art)
    }

    /** The cover of [url] at [widthPx] × [heightPx] if it is already loaded; never loads. */
    fun cached(url: String?, widthPx: Int, heightPx: Int, corner: Float = 0f, strip: Float = 0f): Art? = url?.let { cache.get(key(it, widthPx, heightPx, corner, strip)) }

    /**
     * The cover of [url] cropped to [widthPx] × [heightPx] (scaled down to [MAX_PX]), its corners rounded by [corner] of its short
     * side and its lowest [strip] frosted; null without one, or after [timeoutMs]. [keepColour]: it is the song playing, whose colour the music widget keeps ([lastColour]).
     */
    suspend fun load(context: Context, url: String?, widthPx: Int, heightPx: Int, corner: Float = 0f, timeoutMs: Long = LOAD_TIMEOUT_MS, keepColour: Boolean = true, strip: Float = 0f): Art? {
        if (url.isNullOrBlank() || widthPx <= 0 || heightPx <= 0) return null
        val (w, h) = capped(widthPx, heightPx, strip)
        val key = key(url, w, h, corner, strip)
        cache.get(key)?.let { return it.also { art -> if (keepColour) lastColour = art.colour } }
        val request = ImageRequest.Builder(context.applicationContext)
            .data(url)
            .size(maxOf(w, h))
            .allowHardware(false)
            .build()
        val result = withTimeoutOrNull(timeoutMs) { SingletonImageLoader.get(context.applicationContext).execute(request) }
        val source = (result as? SuccessResult)?.image?.toBitmap() ?: return null
        val art = withContext(Dispatchers.Default) { fromBitmap(source, w, h, corner, strip) }
        cache.put(key, art)
        if (keepColour) lastColour = art.colour
        return art
    }

    /**
     * [source] centre-cropped into a [width] × [height] picture (scaled down to [MAX_PX]) with corners of [corner] of its short side,
     * and its colour. The lowest [strip] of its height is frosted, for a title and buttons to stand on ([Strip]).
     */
    fun fromBitmap(source: Bitmap, width: Int, height: Int, corner: Float = 0f, strip: Float = 0f): Art {
        val (w, h) = capped(width, height, strip)
        val scale = maxOf(w.toFloat() / source.width, h.toFloat() / source.height)
        val cropW = (w / scale).toInt().coerceIn(1, source.width)
        val cropH = (h / scale).toInt().coerceIn(1, source.height)
        val left = (source.width - cropW) / 2
        val top = (source.height - cropH) / 2
        var picture = source
        var from = Rect(left, top, left + cropW, top + cropH)
        var foot: Strip? = null
        if (strip > 0f) {
            picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture)
            canvas.drawColor(EMPTY)
            canvas.drawBitmap(source, from, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            foot = frost(picture, (h * (1f - strip)).roundToInt().coerceIn(0, h - 1), white = ArtworkTint.luminance(footOf(source)) < WHITE_BELOW)
            picture.setHasAlpha(false)
            from = Rect(0, 0, w, h)
        }
        val opaque = !picture.hasAlpha() && corner <= 0f
        val out = Bitmap.createBitmap(w, h, if (opaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        if (corner > 0f) {
            // The picture through a rounded mask: drawn into the rounded shape, then the shape filled with it.
            val layer = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
            val r = corner * minOf(w, h)
            canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(picture, from, Rect(0, 0, w, h), paint)
            paint.xfermode = null
            canvas.restoreToCount(layer)
        } else {
            canvas.drawBitmap(picture, from, Rect(0, 0, w, h), paint)
        }
        if (picture !== source) picture.recycle()
        val small = Bitmap.createScaledBitmap(source, TINT_PX, TINT_PX, true)
        val pixels = IntArray(TINT_PX * TINT_PX)
        small.getPixels(pixels, 0, TINT_PX, 0, 0, TINT_PX, TINT_PX)
        if (small !== source) small.recycle()
        return Art(out, mean(pixels), foot)
    }

    /** The colour of the lower part of the whole [cover], however a widget crops it: what is written there is white on all of them or on none. */
    private fun footOf(cover: Bitmap): Int {
        val small = Bitmap.createScaledBitmap(cover, TINT_PX, TINT_PX, true)
        val from = TINT_PX * 55 / 100
        val pixels = IntArray(TINT_PX * (TINT_PX - from))
        small.getPixels(pixels, 0, TINT_PX, 0, from, TINT_PX, TINT_PX - from)
        if (small !== cover) small.recycle()
        return mean(pixels) ?: EMPTY
    }

    /** Blurs [picture] from [top] down and lays the blur's own colour over it, as much of it as the ink needs to read everywhere on it. */
    private fun frost(picture: Bitmap, top: Int, white: Boolean): Strip {
        val w = picture.width
        val h = picture.height - top
        // Halved until it is small, so that every pixel counts; then blurred.
        var small = Bitmap.createBitmap(picture, 0, top, w, h)
        while (small.width > 2 * FROST_PX) small = Bitmap.createScaledBitmap(small, small.width / 2, (small.height / 2).coerceAtLeast(1), true)
        val sw = small.width
        val sh = small.height
        var pixels = IntArray(sw * sh).also { small.getPixels(it, 0, sw, 0, 0, sw, sh) }
        repeat(3) { pixels = blurred(blurred(pixels, sw, sh), sh, sw) }
        val own = mean(pixels) ?: EMPTY
        val (colour, ink, share) = strip(pixels, own, white)
        for (i in pixels.indices) pixels[i] = ArtworkTint.blend(pixels[i], colour, share) or OPAQUE
        val frosted = Bitmap.createBitmap(pixels, sw, sh, Bitmap.Config.ARGB_8888)
        Canvas(picture).drawBitmap(frosted, null, Rect(0, top, w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        return Strip(mean(pixels) ?: colour, ink)
    }

    /** The colour over [pixels], which are [own] on the whole, the ink on it, and how much of the colour there is: enough for 4.5:1 on every one. */
    internal fun strip(pixels: IntArray, own: Int, white: Boolean): Triple<Int, Int, Float> {
        val ink = if (white) WidgetColours.WHITE else WidgetColours.INK
        val away = if (white) OPAQUE else 0xFFFFFFFF.toInt()
        var colour = ArtworkTint.blend(own, away, 0.1f) or OPAQUE
        var share = FROST_LEAST
        while (share < FROST_MOST && pixels.any { ArtworkTint.contrast(ink, ArtworkTint.blend(it, colour, share) or OPAQUE) < ArtworkTint.TEXT_CONTRAST }) {
            share += 0.02f
            colour = ArtworkTint.blend(colour, away, 0.06f) or OPAQUE
        }
        return Triple(colour, ink, share)
    }

    /** Each row of [pixels] ([w] × [h]) averaged over its neighbours, and the picture turned on its side: twice is both ways. */
    private fun blurred(pixels: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(pixels.size)
        for (y in 0 until h) for (x in 0 until w) {
            var r = 0
            var g = 0
            var b = 0
            for (d in -FROST_REACH..FROST_REACH) {
                val p = pixels[y * w + (x + d).coerceIn(0, w - 1)]
                r += p shr 16 and 0xFF
                g += p shr 8 and 0xFF
                b += p and 0xFF
            }
            val n = 2 * FROST_REACH + 1
            out[x * h + y] = OPAQUE or (r / n shl 16) or (g / n shl 8) or b / n
        }
        return out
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

    /** [w] × [h] scaled down so the long side is at most [MAX_PX]; one that fills its widget ([strip]) may be larger, so its edge stays sharp. */
    fun capped(w: Int, h: Int, strip: Float = 0f): Pair<Int, Int> {
        val long = maxOf(w, h)
        val most = if (strip > 0f) MAX_FULL_PX else MAX_PX
        if (long <= most) return w to h
        val f = most.toFloat() / long
        return (w * f).toInt().coerceAtLeast(1) to (h * f).toInt().coerceAtLeast(1)
    }

    private fun key(url: String, w: Int, h: Int, corner: Float, strip: Float): String {
        val (cw, ch) = capped(w, h, strip)
        return "$cw×$ch r$corner s$strip $url"
    }

    private const val OPAQUE = 0xFF000000.toInt()

    /** Under a cover with holes in it. */
    private const val EMPTY = 0xFF2A2A2E.toInt()

    /** The frosted foot: how wide it is blurred at (up to twice this), how far, and how much of its colour lies over the blur. */
    private const val FROST_PX = 36
    private const val FROST_REACH = 4
    private const val FROST_LEAST = 0.45f
    private const val FROST_MOST = 0.9f

    /** White goes on a foot darker than this, near-black on the rest. */
    private const val WHITE_BELOW = 0.3f
    const val MAX_PX = 512
    private const val MAX_FULL_PX = 720
    private const val TINT_PX = 48
    private const val MAX_CACHE_BYTES = 8 * 1024 * 1024
    const val LOAD_TIMEOUT_MS = 4_000L
}
