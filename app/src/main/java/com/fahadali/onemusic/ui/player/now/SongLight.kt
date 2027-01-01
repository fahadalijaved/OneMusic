package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.view.animation.PathInterpolatorCompat
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * A song change as One UI 9.5 can light it (Settings > Player > Light on song change): the new cover opens up over the last one through
 * three soft circles while it settles to its size, and a light in the cover's own colours passes over it and around it, and is gone.
 *
 * The last cover is drawn over the new one in [box] (whose corners cut it), with the circles taken out; the light is drawn over
 * [page], where the covers stand, and follows the cover.
 */
class SongLight(private val page: ViewGroup, private val box: ViewGroup, private val art: ImageView) {

    private val before = Before()
    private val light = Light()
    private var running: ValueAnimator? = null

    /** The light's three colours; they may come a moment after the cover. */
    var colors: IntArray = IntArray(0)
        set(value) {
            if (field.contentEquals(value)) return
            field = value
            light.turnTo(value.map(::glow), now = !isRunning)
        }

    val isRunning: Boolean get() = running != null

    /** The cover in [art] has just taken [last]'s place. [swiped]: it was brought in by hand, and is only lit. */
    fun show(last: Drawable?, swiped: Boolean, random: Random = Random.Default) {
        end()
        val picture = if (swiped) null else (last as? BitmapDrawable)?.bitmap?.takeIf { !it.isRecycled }
        before.picture = picture
        for (i in STARTS.indices) before.at[i] = STARTS[i] + (random.nextFloat() * 2f - 1f) * SHIFT
        light.turn = random.nextFloat() * 2f * PI.toFloat()
        if (picture != null) {
            box.overlay.add(before)
        }
        page.overlay.add(light)
        running = ValueAnimator.ofFloat(0f, TOTAL_MS).apply {
            duration = TOTAL_MS.toLong()
            interpolator = null
            addUpdateListener { frame(it.animatedValue as Float, picture != null) }
            doOnEnd { if (running === it) clear() }
            start()
        }
        frame(0f, picture != null)
    }

    private fun frame(ms: Float, opens: Boolean) {
        if (opens) {
            before.time = ms / OPEN_MS
            before.setBounds(0, 0, box.width, box.height)
            before.invalidateSelf()
            val scale = 1f + (FROM_SCALE - 1f) * (1f - SETTLE.getInterpolation((ms / SETTLE_MS).coerceAtMost(1f)))
            art.scaleX = scale
            art.scaleY = scale
        }
        light.strength = strengthAt(ms) * box.alpha
        light.seconds = ms / 1000f
        val half = box.width * box.scaleX / 2f
        light.put(box.left + box.width / 2f + box.translationX, box.top + box.height / 2f + box.translationY, half)
        light.invalidateSelf()
    }

    /** At once as it is without the light: the page goes, or the cover has to be somewhere else. */
    fun end() {
        running?.let {
            running = null
            it.cancel()
        }
        clear()
    }

    /** Away in a moment, without a jump: something else has the cover's place now. */
    fun leave() {
        val was = running ?: return
        if (leaving) return
        running = null
        was.cancel()
        leaving = true
        val scale = art.scaleX
        val strength = light.strength
        val time = before.time
        running = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = LEAVE_MS
            addUpdateListener {
                val left = it.animatedValue as Float
                art.scaleX = 1f + (scale - 1f) * left
                art.scaleY = art.scaleX
                before.time = 1f - (1f - time) * left
                before.invalidateSelf()
                light.strength = strength * left
                light.invalidateSelf()
            }
            doOnEnd { if (running === it) clear() }
            start()
        }
    }

    private var leaving = false

    private fun clear() {
        running = null
        leaving = false
        box.overlay.remove(before)
        page.overlay.remove(light)
        before.picture = null
        art.scaleX = 1f
        art.scaleY = 1f
    }

    /** The last cover, filling the box as the picture does, less the circles the new one is seen through. */
    private class Before : Plain() {
        var picture: Bitmap? = null
        var time = 0f
        val at = FloatArray(STARTS.size)
        private val matrix = Matrix()
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val hole = Paint().apply {
            shader = RadialGradient(0f, 0f, 1f, intArrayOf(-1, -1, 0x80FFFFFF.toInt(), 0x00FFFFFF), floatArrayOf(0f, 0.35f, 0.68f, 1f), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        }

        override fun draw(canvas: Canvas) {
            val bitmap = picture ?: return
            if (time >= 1f) return
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            val scale = max(w / bitmap.width, h / bitmap.height)
            matrix.setScale(scale, scale)
            matrix.postTranslate((w - bitmap.width * scale) / 2f, (h - bitmap.height * scale) / 2f)
            paint.alpha = ((1f - time) * 255).toInt()
            canvas.saveLayer(0f, 0f, w, h, null)
            canvas.drawBitmap(bitmap, matrix, paint)
            for (i in 0 until at.size / 2) {
                val share = EASE.getInterpolation(((time - DELAY[i]) / LASTS[i]).coerceIn(0f, 1f))
                // From nothing; the edge is soft for half the cover's side further out.
                val r = (RADIUS[i] + SOFT) * share * w
                if (r <= 0f) continue
                canvas.save()
                canvas.translate(at[i * 2] * w, at[i * 2 + 1] * h)
                canvas.scale(r, r)
                canvas.drawCircle(0f, 0f, 1f, hole)
                canvas.restore()
            }
            canvas.restore()
        }
    }

    /** Soft round lights in the three colours, drifting over the cover and a little past its edges. */
    private class Light : Plain() {
        private var shaders: List<Shader> = emptyList()
        private var last: List<Shader> = emptyList()
        private var turned = 0L

        /** The new song's colours; [now], or out of the last ones in a moment. */
        fun turnTo(next: List<Shader>, now: Boolean) {
            last = if (now) emptyList() else shaders
            shaders = next
            turned = if (now) 0L else SystemClock.uptimeMillis()
        }

        var strength = 0f
        var seconds = 0f
        var turn = 0f
        private var x = 0f
        private var y = 0f
        private var half = 0f
        // Light adds to what it falls on, and never veils it.
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }

        fun put(x: Float, y: Float, half: Float) {
            this.x = x
            this.y = y
            this.half = half
            val reach = half * 2f
            setBounds((x - reach).toInt(), (y - reach).toInt(), (x + reach).toInt(), (y + reach).toInt())
        }

        override fun draw(canvas: Canvas) {
            if (strength <= 0f || half <= 0f) return
            val share = ((SystemClock.uptimeMillis() - turned) / TURN_MS).coerceIn(0f, 1f)
            if (share < 1f) lights(canvas, last, 1f - share)
            lights(canvas, shaders, share)
        }

        private fun lights(canvas: Canvas, shaders: List<Shader>, share: Float) {
            if (shaders.isEmpty()) return
            for (i in 0 until LIGHTS) {
                paint.shader = shaders[i % shaders.size]
                paint.alpha = (strength * share * 255).toInt()
                val angle = turn + i * GOLDEN + seconds * (if (i % 2 == 0) 0.5f else -0.4f)
                val out = half * (0.35f + 0.5f * ((i * 0.618f) % 1f))
                val r = half * (0.6f + 0.35f * ((i * 0.381f) % 1f))
                canvas.save()
                canvas.translate(x + cos(angle) * out, y + sin(angle) * out)
                canvas.scale(r, r)
                canvas.drawCircle(0f, 0f, 1f, paint)
                canvas.restore()
            }
        }
    }

    private abstract class Plain : Drawable() {
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /** One UI's: the last cover is gone in [OPEN_MS], the new one is at its size in [SETTLE_MS], coming from [FROM_SCALE]. */
        const val OPEN_MS = 600f
        const val SETTLE_MS = 1200f
        const val FROM_SCALE = 1.3f
        const val TOTAL_MS = 2800f
        private const val LEAVE_MS = 120L
        private const val TURN_MS = 200f

        /** The light at its strongest, and the spring it goes away on (its stiffness is 10). */
        const val STRONGEST = 0.4f
        private const val SPRING = 3.162f
        private const val UP_MS = 350f

        /** Where the circles begin (shares of the side), moved by up to [SHIFT] each time. */
        private val STARTS = floatArrayOf(0.2f, 0.3f, 0.8f, 0.2f, 0.5f, 0.9f)
        private const val SHIFT = 0.3f
        private val RADIUS = floatArrayOf(0.5f, 0.5f, 1.5f)
        private val DELAY = floatArrayOf(0f, 2.6f / 12.4f, 2.4f / 12.4f)
        private val LASTS = floatArrayOf(8.6f / 12.4f, 9f / 12.4f, 10f / 12.4f)
        private const val SOFT = 0.5f

        private const val LIGHTS = 6
        private const val GOLDEN = 2.4f

        private val SETTLE = PathInterpolatorCompat.create(0.17f, 0.17f, 0f, 1f)
        private val EASE = PathInterpolatorCompat.create(0f, 0f, 0.58f, 1f)

        /** How strong the light is [ms] after the change. */
        fun strengthAt(ms: Float): Float {
            val up = (ms / UP_MS).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
            val gone = max(0f, (ms - OPEN_MS) / 1000f) * SPRING
            return if (ms >= TOTAL_MS) 0f else STRONGEST * up * (1 + gone) * exp(-gone)
        }

        /** The light's colours for a cover's [frost]: its own, its most colourful one and a neighbour of that, all bright; none without a cover. */
        fun colorsOf(frost: Frost.Result): IntArray {
            val own = frost.seed ?: return IntArray(0)
            val vivid = ArtworkTint.toHsl(frost.vibrant ?: own)
            val beside = ArtworkTint.fromHsl((vivid[0] + 340f) % 360f, vivid[1], vivid[2])
            return intArrayOf(own, frost.vibrant ?: own, beside).map { c ->
                ArtworkTint.toHsl(c).let { ArtworkTint.fromHsl(it[0], it[1].coerceAtMost(0.85f), it[2].coerceIn(0.66f, 0.8f)) }
            }.toIntArray()
        }

        private fun glow(color: Int): Shader = RadialGradient(
            0f, 0f, 1f,
            FADE.map { ColorUtils.setAlphaComponent(color, (it * 255).toInt()) }.toIntArray(), null, Shader.TileMode.CLAMP,
        )

        /** From the middle outwards, in even steps: soft all the way. */
        private val FADE = floatArrayOf(1f, 0.93f, 0.76f, 0.54f, 0.32f, 0.15f, 0.045f, 0f)
    }
}
