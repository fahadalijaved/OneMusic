package com.fahadali.onemusic.ui.listening

import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import kotlin.math.max
import kotlin.math.roundToInt

/** A see-through sheet with a thin rim, and what lies on it one below the other. */
class BriefCard(context: Context) : LinearLayout(context) {

    init {
        orientation = VERTICAL
        val inner = resources.getDimensionPixelSize(R.dimen.brief_card_inner)
        setPadding(inner, inner, inner, inner)
        // A shelf runs on to the card's edges.
        clipToPadding = false
        background = ThemeColors.roundedRect(context, context.getColor(R.color.brief_card), CORNERS_DP)
        // What runs on ends with the card's own corners, under its rim.
        clipToOutline = true
        foreground = ThemeColors.roundedRect(context, Color.TRANSPARENT, CORNERS_DP).apply {
            setStroke(max(1, resources.displayMetrics.density.roundToInt()), context.getColor(R.color.brief_card_rim))
        }
    }

    private companion object {
        const val CORNERS_DP = 22f
    }
}
