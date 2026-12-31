package com.fahadali.onemusic.ui.common

import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.core.content.getSystemService
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.search.SearchCircle

/**
 * The floating bar makes way for a list that is scrolled far, as One UI 9.5's do: gone once the list has gone [FAR_DP] down without a rest,
 * and back as it is scrolled up, or [REST_MS] after it has come to rest; the round search button beside it goes and comes with it. Not
 * while songs are being picked, not while the search field stands under the bar, and not with TalkBack.
 */
class BarOnScroll private constructor(private val list: RecyclerView) : RecyclerView.OnScrollListener() {
    private val far = ThemeColors.dp(list.context, FAR_DP)
    private val manager = list.context.getSystemService<AccessibilityManager>()
    private var down = 0f
    private val back = Runnable { show(true) }

    /** The screen's views: held, for a list that has just left it can no longer find them. */
    private var bar: View? = null
    private var circle: SearchCircle? = null

    init {
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                bar = v.rootView.findViewById<View?>(R.id.floating_bottom)
            }

            override fun onViewDetachedFromWindow(v: View) {
                list.removeCallbacks(back)
                // Its page was left while it still ran: nobody else would bring the bar back.
                if (hid) show(true)
                down = 0f
                bar = null
                circle = null
            }
        })
        if (list.isAttachedToWindow) bar = list.rootView.findViewById<View?>(R.id.floating_bottom)
    }

    /** This list has sent the bar away. */
    private var hid = false

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        // Laid out anew, or moved by the app itself: no finger scrolled it.
        if (dy == 0 || list.scrollState == RecyclerView.SCROLL_STATE_IDLE) return
        list.removeCallbacks(back)
        if (dy < 0) {
            down = 0f
            return show(true)
        }
        down += dy
        if (down >= far) show(false)
    }

    override fun onScrollStateChanged(recyclerView: RecyclerView, state: Int) {
        list.removeCallbacks(back)
        if (state != RecyclerView.SCROLL_STATE_IDLE) return
        down = 0f
        list.postDelayed(back, REST_MS)
    }

    private fun show(on: Boolean) {
        val bar = bar ?: return
        val away = bar.getTag(R.id.bar_on_scroll) == true
        if (on != away) return
        if (!on && (!bar.isShown || holds(bar) || manager?.isTouchExplorationEnabled == true)) return
        bar.setTag(R.id.bar_on_scroll, !on)
        hid = !on
        bar.crossfade(on, View.INVISIBLE, pop = true)
        // There is one only with Search at the bottom.
        if (!on) circle = bar.rootView.findViewById<SearchCircle?>(R.id.search_circle)
        circle?.aside(!on)
    }

    /** The bar is needed where it is: for the picked songs, or over the search field. */
    private fun holds(bar: View): Boolean =
        bar.findViewById<View>(R.id.edit_bar)?.isShown == true || bar.rootView.findViewById<View>(R.id.search_dock)?.isShown == true

    companion object {
        const val FAR_DP = 400f
        const val REST_MS = 300L

        fun on(list: RecyclerView) = list.addOnScrollListener(BarOnScroll(list))
    }
}
