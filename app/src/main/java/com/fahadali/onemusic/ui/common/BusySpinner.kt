package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AnimatedVectorDrawable
import android.util.AttributeSet
import androidx.appcompat.widget.SeslProgressBar

/**
 * One UI's circular spinner (SESL's indeterminate progress bar). SESL stops its animation before it lets go of the loop callback,
 * and stopping calls that callback, which could post a restart while the spinner is hidden: the callback is removed first.
 */
class BusySpinner @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : SeslProgressBar(context, attrs) {

    /**
     * One colour for every dot (SESL's dots are drawn in fixed theme colours, which ignore the tint list): for a spinner on a
     * coloured surface, such as the player's frost. The drawable is mutated, so the other spinners keep their colours.
     */
    fun tint(color: Int) {
        indeterminateDrawable?.mutate()?.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        if (!isVisible) clearLoopCallback()
        super.onVisibilityAggregated(isVisible)
    }

    override fun onDetachedFromWindow() {
        clearLoopCallback()
        super.onDetachedFromWindow()
    }

    private fun clearLoopCallback() {
        (indeterminateDrawable as? AnimatedVectorDrawable)?.clearAnimationCallbacks()
    }
}
