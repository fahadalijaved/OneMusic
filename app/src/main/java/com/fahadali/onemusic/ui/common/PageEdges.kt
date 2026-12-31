package com.fahadali.onemusic.ui.common

import android.content.Context
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.widget.AdaptiveCoordinatorLayout
import dev.oneuiproject.oneui.widget.AdaptiveCoordinatorLayout.SideMarginParams
import kotlin.math.roundToInt

/**
 * How far a page of settings keeps in from the sides of a wide screen, as One UI 9.5's music app has it: its cards keep the 10dp they have
 * on a phone, and the page is never wider than [WIDEST_DP].
 */
object PageSides : AdaptiveCoordinatorLayout.MarginProvider {

    override fun getSideMarginParams(context: Context): SideMarginParams {
        val left = (context.resources.configuration.screenWidthDp - WIDEST_DP).coerceAtLeast(0) / 2f
        return SideMarginParams((left * context.resources.displayMetrics.density).roundToInt(), true)
    }

    private const val WIDEST_DP = 860
}

/**
 * A page of music takes the whole width of any screen, as One UI 9.5's music app has it: its rows and shelves keep the 24dp they have on a
 * phone, and a shelf that scrolls sideways runs to the screen's edges. (The other pages keep in from the sides: [PageSides].)
 */
fun ToolbarLayout.runToEdges() = setAdaptiveMarginProvider(AdaptiveCoordinatorLayout.MARGIN_PROVIDER_ZERO)
