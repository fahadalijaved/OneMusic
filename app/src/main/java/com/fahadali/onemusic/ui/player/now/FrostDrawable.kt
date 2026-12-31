package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.AnimationUtils
import android.view.animation.PathInterpolator
import androidx.annotation.VisibleForTesting
import kotlin.random.Random

/**
 * Draws a [Frost] behind Now Playing: the small frost bitmap stretched over the page (centre-cropped) with bilinear filtering, a
 * faint grain over it so the soft gradient never bands on an OLED panel, and a crossfade from the last frost when the song changes.
 * A frame is one or two bitmap draws and a tiled shader: no blur runs while the sheet moves. [setAlpha] is the page's own fade (the
 * sheet fades its colour in as it grows), applied to everything drawn here. [onChanged] hears each change of picture (a new frost,
 * each crossfade frame), so glass drawn over the page can sample it again.
 *
 * The living frost ([livingEnabled], [LivingFrost], drawn by [LivingLayer]): soft blobs of the cover's colours laid over the frost
 * and under the grain. They drift only while [setLiving] says the page is fully up and on screen, and the phone's animations are
 * on; otherwise they hold still where they are (a still picture with animations off). A new song's blobs cross with the frost.
 * The drift is driven by drawing: each frame drawn while it runs moves the paths on by the time since the last and asks for the
 * next, so nothing runs while the page is not drawn (and no frame callback keeps itself alive on its own).
 */
class FrostDrawable : Drawable() {

    private var current: Bitmap? = null
    private var previous: Bitmap? = null
    private var base = 0
    private var fade = 1f
    private var pageAlpha = 255
    private var animator: ValueAnimator? = null
    private var shown: Frost.Result? = null

    private val living = LivingLayer()
    private var livingWanted = false
    private var lastDrawMs = 0L

    /** The living frost is on (Settings): the cover's colours drift over the frost. Off: the frost alone, as before. */
    var livingEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            living.setColors(shown?.let(::blobsOf), shown?.dark ?: true, crossfade = false)
            invalidateSelf()
        }

    /** Whether the blobs are drifting now: the page is up and on screen, there are blobs, and the phone's animations are on. */
    val livingRunning: Boolean get() = livingWanted && living.hasBlobs && ValueAnimator.areAnimatorsEnabled()

    /** Whether there are blobs to draw (moving or still). */
    val livingShown: Boolean get() = living.hasBlobs

    /** The blobs' colours now (for tests). */
    val livingColors: IntArray? get() = living.colors

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val basePaint = Paint()
    private val grainPaint = Paint().apply { shader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    private val src = Rect()
    private val dst = RectF()

    /** Called after the picture changed (not for [setAlpha]): a new frost, or a step of the crossfade. */
    var onChanged: (() -> Unit)? = null

    /**
     * Shows [frost] (its pixels become a bitmap here, once). [animate]: crossfade from what is shown over [CROSSFADE_MS]; otherwise
     * it replaces it at once.
     */
    fun show(frost: Frost.Result, animate: Boolean) {
        val bitmap = Bitmap.createBitmap(frost.pixels, Frost.SIZE, Frost.SIZE, Bitmap.Config.ARGB_8888)
        animator?.cancel()
        previous = if (animate) current else null
        current = bitmap
        base = frost.mid
        shown = frost
        living.setColors(blobsOf(frost), frost.dark, crossfade = previous != null)
        updateSource()
        if (previous == null) {
            fade = 1f
            living.settle()
            invalidateSelf()
            onChanged?.invoke()
            return
        }
        fade = 0f
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CROSSFADE_MS
            interpolator = PathInterpolator(0.33f, 0f, 0.3f, 1f)
            addUpdateListener {
                fade = it.animatedValue as Float
                invalidateSelf()
                onChanged?.invoke()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    previous = null
                    living.settle()
                    fade = 1f
                    invalidateSelf()
                    onChanged?.invoke()
                }
            })
            start()
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        updateSource()
        living.resize(bounds.width(), bounds.height())
    }

    private fun blobsOf(frost: Frost.Result): IntArray? = if (livingEnabled) LivingFrost.colors(frost) else null

    /**
     * Whether the page is fully up and on screen ([on]): the blobs drift while it is (and the phone's animations are on, and there
     * are blobs), and hold still where they are otherwise.
     */
    fun setLiving(on: Boolean) {
        if (livingWanted == on) return
        livingWanted = on
        lastDrawMs = 0L
        if (livingRunning) invalidateSelf()
    }

    /** Moves the paths on by the time since the last frame drawn (a late frame moves at most [MAX_STEP_MS]) and asks for the next. */
    private fun drift() {
        if (!livingRunning) {
            lastDrawMs = 0L
            return
        }
        val now = AnimationUtils.currentAnimationTimeMillis()
        if (lastDrawMs != 0L) living.seconds += (now - lastDrawMs).coerceIn(0L, MAX_STEP_MS) / 1000.0
        lastDrawMs = now
        val view = callback as? View
        if (view != null) view.postInvalidateOnAnimation() else invalidateSelf()
    }

    /** Puts the blobs where they are [seconds] along their paths (a still picture at a known time, for screen renders). */
    @VisibleForTesting
    fun livingAt(seconds: Double) {
        living.seconds = seconds
        invalidateSelf()
    }

    /** The part of the square frost that covers the page's shape (a centre crop), worked out once per size. */
    private fun updateSource() {
        val b = bounds
        dst.set(b)
        if (b.isEmpty) return
        val side = Frost.SIZE
        if (b.width() >= b.height()) {
            val h = (side.toLong() * b.height() / b.width()).toInt().coerceIn(1, side)
            src.set(0, (side - h) / 2, side, (side - h) / 2 + h)
        } else {
            val w = (side.toLong() * b.width() / b.height()).toInt().coerceIn(1, side)
            src.set((side - w) / 2, 0, (side - w) / 2 + w, side)
        }
    }

    override fun draw(canvas: Canvas) {
        if (pageAlpha == 0) return
        val now = current
        if (now == null) {
            basePaint.color = base
            basePaint.alpha = pageAlpha * (base ushr 24) / 255
            canvas.drawRect(dst, basePaint)
            return
        }
        val old = previous
        if (old != null) {
            bitmapPaint.alpha = pageAlpha
            canvas.drawBitmap(old, src, dst, bitmapPaint)
        }
        bitmapPaint.alpha = (pageAlpha * (if (old != null) fade else 1f)).toInt()
        canvas.drawBitmap(now, src, dst, bitmapPaint)
        drift()
        living.draw(canvas, dst, pageAlpha, if (old != null) fade else 1f)
        grainPaint.alpha = pageAlpha
        canvas.drawRect(dst, grainPaint)
    }

    override fun setAlpha(alpha: Int) {
        if (pageAlpha == alpha) return
        pageAlpha = alpha
        invalidateSelf()
    }

    override fun getAlpha(): Int = pageAlpha

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    /** Stops a crossfade (the page is going). */
    fun stop() {
        animator?.cancel()
        animator = null
        setLiving(false)
    }

    companion object {
        const val CROSSFADE_MS = 400L

        /** The longest step one frame of drift may take. */
        private const val MAX_STEP_MS = 50L

        /** Grain: a 64-pixel tile of faint light and dark specks, the same every run. */
        private val grain: Bitmap by lazy {
            val side = 64
            val random = Random(7)
            val px = IntArray(side * side) {
                val v = random.nextInt(-GRAIN, GRAIN + 1)
                if (v >= 0) (v shl 24) or 0xFFFFFF else ((-v) shl 24)
            }
            Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888)
        }

        /** The specks' strongest alpha (of 255): enough to break up 8-bit steps, too faint to see as texture. */
        private const val GRAIN = 6
    }
}
