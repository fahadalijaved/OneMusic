package com.fahadali.onemusic.ui.common

import android.annotation.SuppressLint
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R

/**
 * How a page's list ends in One UI 9.5: it dissolves under the status bar as it scrolls, and at the foot of the screen, there over a
 * longer way where a bar floats over it ([underBar]). The library's own, which its apps switch on for their pages too.
 */
@SuppressLint("RestrictedApi")
fun RecyclerView.dissolveAtEnds(underBar: Boolean) {
    seslSetFadingEdgeEnabled(true, underBar)
    // It hears from the window how high the status bar is: a list that comes later has missed that.
    if (isAttachedToWindow) ViewCompat.requestApplyInsets(this)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = ViewCompat.requestApplyInsets(v)
        override fun onViewDetachedFromWindow(v: View) = Unit
    })
}

/** The longer way at the foot is for a bar over it, and goes with the bar ([dissolveAtEnds]). */
@SuppressLint("RestrictedApi")
fun RecyclerView.dissolveUnder(bar: Boolean) {
    if (getTag(R.id.dissolves_under_bar) == bar) return
    setTag(R.id.dissolves_under_bar, bar)
    seslSetFadingEdgeEnabled(true, bar)
    if (isAttachedToWindow) ViewCompat.requestApplyInsets(this)
}

/** Whether what covers the list's foot, [px] high, is a floating bar and not the phone's gesture bar alone. */
fun RecyclerView.barFloats(px: Int): Boolean {
    val gestures = ViewCompat.getRootWindowInsets(this)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
    return px - gestures > ThemeColors.dp(context, LOWEST_BAR_DP)
}

private const val LOWEST_BAR_DP = 30f

/** Back to the top, the open tab tapped again: from further than a screen it first jumps to a screen below the top, and glides from there. */
fun RecyclerView.glideToTop() {
    val rows = layoutManager as? LinearLayoutManager
    if (rows == null || computeVerticalScrollOffset() <= height) return smoothScrollToPosition(0)
    stopScroll()
    rows.scrollToPositionWithOffset(0, -height)
    post { smoothScrollToPosition(0) }
}
