package com.fahadali.onemusic.ui.oneui95

import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.LastTouch
import com.fahadali.onemusic.ui.common.ThemeColors
import kotlin.math.roundToInt
import androidx.appcompat.widget.PopupMenu as SeslPopupMenu

/** One UI's popup menu, with the light One UI 9.5 puts along its edge. Used in place of the library's everywhere. */
class PopupMenu(context: Context, private val anchor: View, gravity: Int = Gravity.NO_GRAVITY) : SeslPopupMenu(context, anchor, gravity) {
    private val light = context

    /** Opens where the finger is on the anchor, as One UI's menus of a row do; by the anchor as always when no finger asked for it. */
    fun atTouch(): PopupMenu = apply {
        val place = LastTouch.within(anchor) ?: return@apply
        seslSetOverlapAnchor(true)
        seslSetOffset(place.x, place.y)
    }

    override fun show() {
        super.show()
        keepOffTheSides()
        stayOffTheSides()
        if (CanvasBlur.themed(light)) return
        seslGetPopupWindow()?.contentView?.foreground = EdgeLight(light, ThemeColors.dp(light, RADIUS_DP))
    }

    /** At the screen's side the window is only kept on the screen: One UI 9.5 leaves [SIDE_DP] there. Before its first frame, so nothing jumps. */
    private fun keepOffTheSides() {
        val window = seslGetPopupWindow() ?: return
        val place = window.contentView?.rootView?.layoutParams as? WindowManager.LayoutParams ?: return
        val width = window.width.takeIf { it > 0 } ?: return
        val visible = Rect().also(anchor::getWindowVisibleDisplayFrame)
        val origin = IntArray(2).also(anchor.rootView::getLocationOnScreen)
        val side = ThemeColors.dp(light, SIDE_DP).roundToInt()
        val last = visible.right - origin[0] - side - width
        val x = place.x.coerceIn(minOf(visible.left - origin[0] + side, last), last)
        val y = place.y
        if (x == place.x) return
        // By its distance from the anchor: a place of its own it would lose with the next layout of the page, when it goes back to the anchor.
        val at = IntArray(2).also(anchor::getLocationInWindow)
        var right = x - at[0]
        var down = y - at[1] - if (window.overlapAnchor) 0 else anchor.height
        repeat(TRIES) {
            window.update(anchor, right, down, -1, -1)
            if (place.x == x && place.y == y) return
            right += x - place.x
            down += y - place.y
        }
    }

    /**
     * While it is open the library puts the popup back to its own place, at the screen's very edge, with every layout of the page behind it (a
     * cover that has loaded is enough). It does so from the page's view tree; asked after it there, this has its say before the frame is drawn.
     */
    private fun stayOffTheSides() {
        val popup = seslGetPopupWindow()?.contentView?.rootView ?: return
        val laidOut = ViewTreeObserver.OnGlobalLayoutListener { if (seslIsShowing()) keepOffTheSides() }
        // The page's own: the anchor may be taken out of it while the menu is open.
        val page = anchor.viewTreeObserver
        page.addOnGlobalLayoutListener(laidOut)
        popup.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                if (page.isAlive) page.removeOnGlobalLayoutListener(laidOut)
            }
        })
    }

    private companion object {
        const val SIDE_DP = 10f

        /** Which of its sides the window counts from is the library's: the second try has it right. */
        const val TRIES = 3

        /** The popup's corner. */
        const val RADIUS_DP = 26f
    }
}
