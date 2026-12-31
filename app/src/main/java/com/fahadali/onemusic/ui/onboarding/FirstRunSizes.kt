package com.fahadali.onemusic.ui.onboarding

import android.content.res.Configuration
import com.fahadali.onemusic.ui.common.SubPages
import kotlin.math.roundToInt

/**
 * Where the parts of the first run stand on a screen, One UI 9.5's own places for each kind of it: a phone upright and on its side, and a
 * large screen (an unfolded phone, a tablet), whose text keeps in further from the sides. All in dp.
 */
data class FirstRunSizes(
    /** A page's title from the top, and the room under it. */
    val titleTop: Int,
    val titleBottom: Int,
    /** The welcome page as a whole, and what the app does on it: from the sides, and from one to the next. */
    val welcomeSide: Int,
    val featureSide: Int,
    val featureGap: Int,
    /** The line about the licence, from the sides. */
    val noticeSide: Int,
    /** The permissions: from the sides; under "Optional"; over the closing line. */
    val permissionSide: Int,
    val headingBottom: Int,
    val closingTop: Int,
    /** The button: under it, and how wide it is. */
    val buttonBottom: Int,
    val buttonWidth: Int,
) {
    companion object {
        /** A page's title keeps this far from the sides on every screen. */
        const val TITLE_SIDE = 32

        fun of(screen: Configuration): FirstRunSizes {
            val width = screen.screenWidthDp
            val height = screen.screenHeightDp
            fun share(of: Int, part: Float) = (of * part).roundToInt()
            return when {
                screen.smallestScreenWidthDp >= SubPages.LARGE_SCREEN_DP -> FirstRunSizes(
                    // Wider than high there is less of it: the whole page shows without scrolling.
                    titleTop = share(height, if (width > height) 0.09f else 0.14f), titleBottom = share(height, if (width > height) 0.05f else 0.08f),
                    welcomeSide = 0, featureSide = 120, featureGap = 24, noticeSide = 120,
                    permissionSide = 100, headingBottom = 6, closingTop = 32,
                    buttonBottom = 40, buttonWidth = 240,
                )
                height >= width -> FirstRunSizes(
                    titleTop = share(height, 0.14f), titleBottom = share(height, 0.08f),
                    welcomeSide = 0, featureSide = 32, featureGap = 24, noticeSide = 28,
                    permissionSide = 32, headingBottom = 16, closingTop = 24,
                    buttonBottom = 20, buttonWidth = 200,
                )
                else -> FirstRunSizes(
                    titleTop = share(height, 0.1f), titleBottom = 14,
                    welcomeSide = share(width, 0.14f), featureSide = 0, featureGap = 14, noticeSide = 0,
                    permissionSide = 146, headingBottom = 16, closingTop = 24,
                    buttonBottom = 20, buttonWidth = 200,
                )
            }
        }
    }
}
