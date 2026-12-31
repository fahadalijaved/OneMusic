package com.fahadali.onemusic.ui.library.list

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.queue.PlayingDotsDrawable

/**
 * The song playing now, on its row's cover: One UI 9.5's columns of dots, which climb and fall while it plays and lie in a line while
 * it is paused, white over the cover made darker ([dim]), or in the title's colour in a track number's place.
 */
class PlayingMark(context: Context, private val dim: Boolean) : Drawable(), Drawable.Callback {

    private val size = context.resources.getDimensionPixelSize(R.dimen.row_icon)
    private val shade = context.getColor(R.color.cover_dim)
    private val dots = PlayingDotsDrawable(size, if (dim) Color.WHITE else ThemeColors.textPrimary(context)).also { it.callback = this }

    fun setPlaying(playing: Boolean) = dots.setPlaying(playing)

    override fun onBoundsChange(bounds: Rect) {
        val left = bounds.centerX() - size / 2
        val top = bounds.centerY() - size / 2
        dots.setBounds(left, top, left + size, top + size)
    }

    override fun draw(canvas: Canvas) {
        // The cover's box is cut to its round corners, and this with it.
        if (dim) canvas.drawColor(shade)
        dots.draw(canvas)
    }

    /** Off screen the dots stand still, as nothing runs for a row nobody sees; back on it they go on. */
    override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
        dots.setVisible(visible, restart)
        return super.setVisible(visible, restart)
    }

    override fun invalidateDrawable(who: Drawable) = invalidateSelf()
    override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) = scheduleSelf(what, `when`)
    override fun unscheduleDrawable(who: Drawable, what: Runnable) = unscheduleSelf(what)
    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
