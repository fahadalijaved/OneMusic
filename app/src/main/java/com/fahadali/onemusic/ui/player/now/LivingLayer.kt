package com.fahadali.onemusic.ui.player.now

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws the living frost's blobs ([LivingFrost]) for [FrostDrawable]: each blob is one soft round mask drawn in its colour into a small
 * picture of the page ([SMALL] pixels along its longer side), and that picture is drawn over the frost stretched to the page with
 * bilinear filtering. The blobs are far softer than a pixel of the small picture, so stretched they stay smooth; a frame costs a few
 * tiny draws on the CPU and one page-sized bitmap draw, whatever the blobs' size.
 *
 * Nothing is allocated per frame: the small picture is made once per page size, the mask once per process.
 */
internal class LivingLayer {

    private var small: Bitmap? = null
    private var smallCanvas: Canvas? = null
    private var smallW = 0
    private var smallH = 0
    private val blobPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val at = FloatArray(2)
    private val rect = RectF()

    /** The blobs' colours before a song change, and now (null: none). */
    private var previous: IntArray? = null
    private var current: IntArray? = null
    private var fadingIn = false
    private var dark = true
    private var drawnFade = -1f
    private var drawnSeconds = Double.NaN

    /** Where the blobs are along their paths. */
    var seconds: Double = 0.0

    /** Whether there are blobs to draw (now, or fading out). */
    val hasBlobs: Boolean get() = current != null || previous != null

    /** The blobs' colours now (for tests). */
    val colors: IntArray? get() = current

    /** New blobs' [colors] (null: none) on a [dark] frost; [crossfade]: the old ones fade into them as the frost does. */
    fun setColors(colors: IntArray?, dark: Boolean, crossfade: Boolean) {
        fadingIn = crossfade && current == null && colors != null
        previous = if (crossfade) current else null
        current = colors
        this.dark = dark
        drawnFade = -1f
    }

    /** The crossfade has ended: only the new blobs are left. */
    fun settle() {
        if (previous == null && !fadingIn) return
        previous = null
        fadingIn = false
        drawnFade = -1f
    }

    /** The page is [width] x [height]: the small picture follows its shape. */
    fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val w: Int
        val h: Int
        if (width >= height) {
            w = SMALL
            h = (SMALL.toLong() * height / width).toInt().coerceAtLeast(MIN_SIDE)
        } else {
            h = SMALL
            w = (SMALL.toLong() * width / height).toInt().coerceAtLeast(MIN_SIDE)
        }
        if (w == smallW && h == smallH) return
        small?.recycle()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        small = b
        smallCanvas = Canvas(b)
        smallW = w
        smallH = h
        drawnFade = -1f
    }

    /** Draws the blobs over [dst] at [alpha] (0..255, the page's own fade), [fade] of the way from the old colours to the new. */
    fun draw(canvas: Canvas, dst: RectF, alpha: Int, fade: Float) {
        val b = small ?: return
        if (!hasBlobs || alpha == 0) return
        if (fade != drawnFade || seconds != drawnSeconds) render(fade)
        drawPaint.alpha = (alpha * (if (dark) LivingFrost.STRENGTH_DARK else LivingFrost.STRENGTH_LIGHT)).roundToInt()
        canvas.drawBitmap(b, null, dst, drawPaint)
    }

    private fun render(fade: Float) {
        val b = small ?: return
        val c = smallCanvas ?: return
        drawnFade = fade
        drawnSeconds = seconds
        b.eraseColor(0)
        val old = previous
        val now = current
        val side = max(smallW, smallH).toFloat()
        for (i in 0 until LivingFrost.COUNT) {
            LivingFrost.place(i, seconds, at)
            val r = LivingFrost.RADIUS[i] * side
            val cx = at[0] * smallW
            val cy = at[1] * smallH
            rect.set(cx - r, cy - r, cx + r, cy + r)
            // Between two songs the colours cross; from or to no blobs, only their strength moves.
            val color: Int
            val strength: Float
            if (old != null && now != null) {
                color = ArtworkTint.blend(old[i], now[i], fade)
                strength = 1f
            } else if (now != null) {
                color = now[i]
                strength = if (fadingIn) fade else 1f
            } else if (old != null) {
                color = old[i]
                strength = 1f - fade
            } else {
                continue
            }
            blobPaint.color = color
            blobPaint.alpha = (BLOB_ALPHA[i] * strength * 255).roundToInt()
            c.drawBitmap(mask, null, rect, blobPaint)
        }
    }

    fun release() {
        small?.recycle()
        small = null
        smallCanvas = null
        smallW = 0
        smallH = 0
    }

    companion object {
        /** The small picture's longer side, in pixels. */
        const val SMALL = 64
        private const val MIN_SIDE = 8

        /** Each blob's own strength at its heart. */
        private val BLOB_ALPHA = floatArrayOf(0.9f, 0.85f, 0.7f, 0.75f)

        /** One soft round blob: full at the heart, fading as a Gaussian to nothing at its edge (an alpha mask). */
        private val mask: Bitmap by lazy {
            val side = 64
            val edge = exp(-FALLOFF)
            val px = IntArray(side * side) { k ->
                val x = (k % side + 0.5f) / side * 2f - 1f
                val y = (k / side + 0.5f) / side * 2f - 1f
                val d2 = x * x + y * y
                val a = if (d2 >= 1f) 0f else ((exp(-FALLOFF * d2) - edge) / (1f - edge))
                ((a * 255).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
            }
            val argb = Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888)
            argb.extractAlpha().also { argb.recycle() }
        }

        private const val FALLOFF = 3.2f
    }
}
