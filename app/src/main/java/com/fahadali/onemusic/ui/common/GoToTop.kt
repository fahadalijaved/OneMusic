package com.fahadali.onemusic.ui.common

import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * When a list's go-to-top button shows, as One UI 9.5 has it: on the way up, not on the way down, and always at the very end. A change of
 * direction counts once the list has gone [TURN_DP] that way. (The library's own shows it with every scroll.)
 */
class GoToTop private constructor(private val list: RecyclerView) : RecyclerView.OnScrollListener() {
    private val turn = ThemeColors.dp(list.context, TURN_DP)
    private var way = 0
    private var turned = 0f
    private var turning = false

    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
        // Zero: laid out anew, no scroll.
        if (dy == 0) return
        if (!list.canScrollVertically(1)) return show()
        val now = if (dy < 0) -1 else 1
        if (way != 0 && now != way) {
            turning = true
            turned = 0f
        }
        way = now
        if (turning) {
            turned += abs(dy)
            if (turned < turn) return
            turning = false
        }
        if (now < 0) show() else list.seslSetGoToTopSuppressed(true)
    }

    private fun show() {
        list.seslSetGoToTopSuppressed(false)
        list.seslShowGoToTop()
        // Left alone it may come only when it is asked to: a new layout would bring it up too.
    }

    companion object {
        const val TURN_DP = 10f

        /** Gives [list] its button. */
        fun on(list: RecyclerView) {
            list.seslSetGoToTopEnabled(true)
            list.seslSetGoToTopSuppressed(true)
            list.addOnScrollListener(GoToTop(list))
        }
    }
}
