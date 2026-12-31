package com.fahadali.onemusic.ui.player.now

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import androidx.core.graphics.ColorUtils
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.FloatingGlass

/**
 * The glass that comes behind the player's bar buttons once the queue has scrolled under them, as One UI 9.5's floating bars have it, in
 * the shape of a pill. Its tone follows the page, not the phone's light or dark mode: the glyphs on it are the page's. Where the phone
 * can't blur it is the page's own colour, nearly solid.
 */
class PagePlate @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private var page = Color.BLACK
    private var dark = true
    private var blurred = false
    private var shown = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
        }
        clipToOutline = true
        foreground = EdgeLight(context)
        visibility = INVISIBLE
        alpha = 0f
    }

    /** The page is [dark] or light, and about [page] behind the bar. */
    fun setColors(page: Int, dark: Boolean) {
        if (this.page == page && this.dark == dark) return
        val other = this.dark != dark
        this.page = page
        this.dark = dark
        if (shown && other) arm() else ground()
    }

    /** Comes or goes. */
    fun show(on: Boolean, animate: Boolean) {
        if (shown == on) return
        shown = on
        animate().cancel()
        if (on) {
            visibility = VISIBLE
            arm()
        }
        val gone = Runnable { if (!shown) leave() }
        if (animate) animate().alpha(if (on) 1f else 0f).setDuration(FADE_MS).withEndAction(gone).start()
        else {
            alpha = if (on) 1f else 0f
            gone.run()
        }
    }

    private fun arm() {
        blurred = CanvasBlur.apply(this, if (dark) FloatingGlass.PILL_DARK else FloatingGlass.PILL_LIGHT)
        ground()
    }

    private fun ground() = setBackgroundColor(if (blurred) Color.TRANSPARENT else ColorUtils.setAlphaComponent(page, SOLID))

    private fun leave() {
        visibility = INVISIBLE
        if (blurred) CanvasBlur.clear(this)
        blurred = false
    }

    /** What is behind it moved: the glass looks again. */
    fun look() {
        if (shown && blurred) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateOutline()
    }

    private companion object {
        const val FADE_MS = 150L
        const val SOLID = 0xE6
    }
}
