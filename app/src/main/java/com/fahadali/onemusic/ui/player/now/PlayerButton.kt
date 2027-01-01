package com.fahadali.onemusic.ui.player.now

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.util.FloatProperty
import android.view.View
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.withStyledAttributes
import androidx.core.graphics.withSave
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.player.motion.Ease

/**
 * A button of the full player: as large to touch as its place in the row, its glyph drawn in the middle at the size it is given
 * (the attribute glyphbox), whatever the drawing's own. Pressed it gives way to three quarters of its size and shows a round shade (the layout's
 * animator and ripple).
 */
class PlayerButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatImageButton(context, attrs) {

    private var glyphSize = 0f

    /** The glyph alone, smaller for a moment ([dip]). */
    private var glyphScale = 1f
        set(value) {
            field = value
            invalidate()
        }
    private var dipping: Animator? = null

    init {
        context.withStyledAttributes(attrs, intArrayOf(R.attr.glyphbox)) { glyphSize = getDimension(0, 0f) }
        scaleType = ScaleType.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        val glyph = drawable ?: return
        val own = maxOf(glyph.intrinsicWidth, glyph.intrinsicHeight).toFloat()
        if (own <= 0f) return
        val scale = (if (glyphSize > 0f) glyphSize / own else 1f) * glyphScale
        // The button's own size: inside, width and height would be the canvas's.
        val left = (width - glyph.intrinsicWidth * scale) / 2f
        val top = (height - glyph.intrinsicHeight * scale) / 2f
        canvas.withSave {
            translate(left, top)
            scale(scale, scale)
            glyph.draw(this)
        }
    }

    /** The glyph gives way and comes back, as the heart does; [fades]: a new drawing comes in meanwhile. */
    fun dip(fades: Boolean) {
        dipping?.cancel()
        glyphScale = 1f
        imageAlpha = OPAQUE
        if (!isShown || !ValueAnimator.areAnimatorsEnabled()) return
        val scale = AnimatorSet().apply {
            playSequentially(
                ObjectAnimator.ofFloat(this@PlayerButton, GLYPH, 1f, DIP).setDuration(DIP_MS),
                ObjectAnimator.ofFloat(this@PlayerButton, GLYPH, DIP, 1f).setDuration(DIP_BACK_MS),
            )
            interpolator = Ease.SOFT
        }
        dipping = if (!fades) scale else AnimatorSet().apply {
            playTogether(scale, ObjectAnimator.ofInt(this@PlayerButton, "imageAlpha", 0, OPAQUE).setDuration(FADE_MS))
        }
        dipping?.start()
    }

    companion object {
        private val GLYPH = object : FloatProperty<PlayerButton>("glyphScale") {
            override fun get(button: PlayerButton) = button.glyphScale
            override fun setValue(button: PlayerButton, value: Float) {
                button.glyphScale = value
            }
        }
        private const val DIP = 0.75f
        private const val DIP_MS = 150L
        private const val DIP_BACK_MS = 250L
        private const val FADE_MS = 200L
        private const val OPAQUE = 255

        /** The pressed shade of a player's button on a [dark] or a light page. */
        fun shade(button: View, dark: Boolean) {
            val ripple = button.background as? RippleDrawable ?: return
            val shade = if (dark) ON_DARK else ON_LIGHT
            ripple.setColor(ColorStateList.valueOf(shade))
            (ripple.findDrawableByLayerId(R.id.player_transport_disc) as? GradientDrawable)?.setColor(shade)
        }

        /** 12 % of white or black. */
        private const val ON_DARK = 0x1FFFFFFF
        private const val ON_LIGHT = 0x1F000000
    }
}
