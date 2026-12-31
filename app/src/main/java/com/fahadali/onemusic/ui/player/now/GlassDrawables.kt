package com.fahadali.onemusic.ui.player.now

import android.graphics.drawable.GradientDrawable

/** Small drawables of the frosted page. */
object GlassDrawables {

    /** A solid circle: the seek bar's thumb, in one colour with no ring. */
    fun dot(color: Int, sizePx: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setSize(sizePx, sizePx)
    }
}
