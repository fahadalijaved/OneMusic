package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type

/**
 * Round a page and what stands beside it: nothing inside is told of the gesture bar, so all of it has the whole height, and what must
 * keep clear of the bar asks here how high it is ([gestureBar]). It tells the floating glass over the page what in it is drawn anew
 * ([GlassGround]).
 */
class WholeHeightLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs), GlassGround {

    override val watch = GlassGround.Watch()

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        if (isAttachedToWindow) watch.redrawn(target)
    }

    /** The gesture (or navigation) bar's height, in pixels. */
    var gestureBar = 0
        private set

    override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val all = WindowInsetsCompat.toWindowInsetsCompat(insets, this)
        gestureBar = all.getInsets(Type.navigationBars()).bottom
        val told = WindowInsetsCompat.Builder(all).apply {
            for (type in intArrayOf(Type.statusBars(), Type.navigationBars(), Type.captionBar(), Type.systemOverlays())) {
                setInsets(type, all.getInsets(type).let { Insets.of(it.left, it.top, it.right, 0) })
            }
        }.build()
        return super.dispatchApplyWindowInsets(told.toWindowInsets() ?: insets)
    }
}
