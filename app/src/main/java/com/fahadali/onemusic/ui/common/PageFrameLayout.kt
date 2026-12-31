package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.core.view.WindowInsetsCompat
import dev.oneuiproject.oneui.layout.ToolbarLayout

/**
 * The library's page frame ([ToolbarLayout]: large title that collapses, toolbar, rounded content) with one change at the bottom edge.
 * One UI 9 pages scroll their content to the screen's edge, under the gesture bar, with no rounded edge there; the library frame pads
 * itself by the navigation bar, which stopped the content above it and clipped it with the bottom corners. Here the bottom is padded
 * for the keyboard only; top, left and right stay the library's (system bars, display cutout). The content keeps clear of the floating
 * mini player and the gesture bar with its own bottom padding (clipToPadding off). Used with `app:mainRoundedCorners="top"`.
 *
 * It also tells the floating glass over the page what in it is drawn anew ([GlassGround]).
 */
class PageFrameLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ToolbarLayout(context, attrs), GlassGround {

    override val watch = GlassGround.Watch()

    init {
        // One UI 9.5's room at the sides of a wide screen, a little more than the library's.
        setAdaptiveMarginProvider(PageSides)
    }

    /**
     * The keyboard's room at the bottom changed. While the keyboard moves that is every frame, and nobody else hears of it before the
     * movement is over: what stands above it keeps its distance with this.
     */
    var onKeyboardRoom: (() -> Unit)? = null

    /**
     * The page lies in the main screen's own frame, over its tabs. That one keeps clear of the keyboard and of what stands at the screen's
     * sides, for both; the page reaches up under the status bar, and its bar keeps clear of that itself.
     */
    var inside = false

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        if (isAttachedToWindow) watch.redrawn(target)
    }

    override fun applyWindowInsets(insets: WindowInsetsCompat) {
        if (inside) {
            val top = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()).top
            if (paddingTop != top) setPadding(0, top, 0, 0)
            return
        }
        super.applyWindowInsets(insets)
        // The library's immersive scroll mode handles the bottom itself; it is not used by this app.
        if (isImmersiveScroll) return
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        if (paddingBottom != ime) setPadding(paddingLeft, paddingTop, paddingRight, ime)
        // Every time: with the keyboard higher than the gesture bar the library has already set the same room above.
        onKeyboardRoom?.invoke()
    }
}
