package com.fahadali.onemusic.ui.player.motion

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.R as OneUiR

/**
 * One UI's play and pause glyphs, one turning into the other ([PlayPauseMorph]) in [TURN_MS], as in One UI 9.5's full player; the mini
 * player asks for no animation and has them swapped. At rest it draws the icon pack's own vectors exactly; only between them does it draw
 * the morph, filled in the same tint.
 *
 * [setPlaying] says what to show and whether to animate; the view that holds it decides that (on screen, animations on).
 */
class PlayPauseDrawable(context: Context) : Drawable() {

    private val play: Drawable = AppCompatResources.getDrawable(context, OneUiR.drawable.ic_oui_control_play)!!.mutate()
    private val pause: Drawable = AppCompatResources.getDrawable(context, OneUiR.drawable.ic_oui_control_pause)!!.mutate()
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var tint: ColorStateList? = null

    /** The fill while nothing tints the glyph: the theme's text colour. */
    private val untinted = ThemeColors.textPrimary(context)

    /** 0 = the play triangle, 1 = the pause bars. */
    private var morph = 0f
    private var turn: ValueAnimator? = null

    /** What the glyph shows, or is turning into: pause bars while playing. */
    var playing = false
        private set

    /** Whether it is on its way from one to the other. */
    val turning: Boolean get() = turn != null

    init {
        updatePaint()
    }

    /** Shows [playing]; with [animate] a change turns the glyph from wherever it is, otherwise it jumps (and a turn under way stops). */
    fun setPlaying(playing: Boolean, animate: Boolean) {
        if (playing == this.playing && (animate || turn == null)) return
        this.playing = playing
        turn?.cancel()
        turn = null
        val target = if (playing) 1f else 0f
        if (!animate) {
            morph = target
            invalidateSelf()
            return
        }
        turn = ValueAnimator.ofFloat(morph, target).apply {
            duration = TURN_MS
            interpolator = Ease.EVEN
            addUpdateListener { a ->
                morph = a.animatedValue as Float
                if (a.animatedFraction >= 1f && turn === a) turn = null
                invalidateSelf()
            }
            start()
        }
    }

    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        // Off screen nothing is left half way: back on screen it shows the state at rest.
        if (!visible && turn != null) setPlaying(playing, animate = false)
        return super.setVisible(visible, restart)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        when (morph) {
            0f -> play.draw(canvas)
            1f -> pause.draw(canvas)
            else -> {
                val save = canvas.save()
                PlayPauseMorph.shapeAt(morph, path)
                canvas.translate(b.left.toFloat(), b.top.toFloat())
                canvas.scale(b.width() / PlayPauseMorph.VIEWPORT, b.height() / PlayPauseMorph.VIEWPORT)
                canvas.drawPath(path, paint)
                canvas.restoreToCount(save)
            }
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        play.bounds = bounds
        pause.bounds = bounds
    }

    override fun getIntrinsicWidth() = play.intrinsicWidth

    override fun getIntrinsicHeight() = play.intrinsicHeight

    override fun setTintList(tint: ColorStateList?) {
        this.tint = tint
        play.setTintList(tint)
        pause.setTintList(tint)
        updatePaint()
        invalidateSelf()
    }

    override fun setTintMode(tintMode: PorterDuff.Mode?) {
        play.setTintMode(tintMode)
        pause.setTintMode(tintMode)
    }

    override fun isStateful() = tint?.isStateful == true

    override fun onStateChange(state: IntArray): Boolean {
        play.state = state
        pause.state = state
        return updatePaint()
    }

    private fun updatePaint(): Boolean {
        val color = tint?.getColorForState(state, tint!!.defaultColor) ?: untinted
        if (paint.color == color) return false
        paint.color = color
        return true
    }

    override fun setAlpha(alpha: Int) {
        play.alpha = alpha
        pause.alpha = alpha
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        play.colorFilter = colorFilter
        pause.colorFilter = colorFilter
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** One UI 9.5: twelve frames at sixty a second, slow at both ends. */
        const val TURN_MS = 200L
    }
}
