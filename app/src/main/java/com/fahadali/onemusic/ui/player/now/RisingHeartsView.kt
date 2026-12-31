package com.fahadali.onemusic.ui.player.now

import android.animation.TimeAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import com.fahadali.onemusic.ui.player.motion.Ease
import dev.oneuiproject.oneui.R as OneUiR
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The hearts that rise from the heart button as a song becomes a favourite: ten of them, one after the other, fanned out from the middle
 * of this view's lower edge, each growing and fading in and out on its own way. The numbers are One UI 9.5's; the heart is the icon pack's.
 */
class RisingHeartsView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** One heart: when it sets off and for how long it goes, how far and which way (degrees, up is -90), and how large it is at both ends. */
    private class Heart(val from: Long, val takes: Float, val far: Float, val way: Float, val small: Float, val large: Float)

    private val density = resources.displayMetrics.density
    private val drawing = AppCompatResources.getDrawable(context, OneUiR.drawable.ic_oui_heart)!!.mutate()
    private val hearts = ArrayList<Heart>()
    private var now = 0L
    private val clock = TimeAnimator().apply {
        setTimeListener { animator, total, _ ->
            now = total
            hearts.removeAll { now >= it.from + it.takes }
            if (hearts.isEmpty()) animator.end()
            invalidate()
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
    }

    fun setColor(color: Int) = drawing.setTint(color)

    fun rise() {
        if (!isShown || !ValueAnimator.areAnimatorsEnabled()) return
        val start = if (clock.isStarted) now else 0L
        repeat(COUNT) { i ->
            hearts += Heart(
                from = start + i * EVERY_MS, takes = between(800f, 2_000f), far = between(50f, 200f) * density, way = UP + between(-FAN, FAN),
                small = between(0.1f, 0.5f), large = between(0.6f, 1f),
            )
        }
        if (!clock.isStarted) clock.start()
    }

    private fun between(least: Float, most: Float) = least + Random.nextFloat() * (most - least)

    override fun onDraw(canvas: Canvas) {
        for (heart in hearts) {
            if (now < heart.from) continue
            val t = WAY.getInterpolation((now - heart.from) / heart.takes)
            // It leans back to straight up as it goes.
            val way = Math.toRadians((heart.way + (if (heart.way > UP) -LEANS else LEANS) * t).toDouble())
            val x = width / 2f + (cos(way) * heart.far * t).toFloat()
            val y = height + (sin(way) * heart.far * t).toFloat()
            val size = SIZE_DP * density * PlayerSheetPose.lerp(heart.small, heart.large, t)
            drawing.setBounds((x - size / 2f).toInt(), (y - size).toInt(), (x + size / 2f).toInt(), y.toInt())
            drawing.alpha = (opacity(t) * 255).toInt()
            drawing.draw(canvas)
        }
    }

    override fun onDetachedFromWindow() {
        clock.end()
        hearts.clear()
        super.onDetachedFromWindow()
    }

    companion object {
        const val COUNT = 10
        private const val EVERY_MS = 50L
        private const val SIZE_DP = 64f
        private const val UP = -90f

        /** They set off at most this far to either side, and lean this much back. */
        private const val FAN = 40f
        private const val LEANS = 20f
        private val WAY = Ease(0.07f, 0.42f, 0.4f, 1f)

        /** Not there for the first fifth of its way, at its clearest at two fifths, and gone at the end. */
        fun opacity(t: Float): Float = when {
            t < 0.2f -> 0f
            t < 0.4f -> 0.6f * (t - 0.2f) / 0.2f
            else -> 0.6f * (1f - (t - 0.4f) / 0.6f)
        }.coerceIn(0f, 0.6f)
    }
}
