package com.fahadali.onemusic.ui.common

import android.app.Activity
import android.content.Intent
import androidx.core.content.ContextCompat
import dev.oneuiproject.oneui.ktx.startPopOverActivity
import dev.oneuiproject.oneui.popover.PopOverOptions
import dev.oneuiproject.oneui.popover.PopOverSize
import kotlin.math.min

/**
 * Pages opened from the main screen (Manage tabs, Settings), as Samsung's apps open them: a window over a large screen, on the side
 * of what opened it ([Place]), a full-screen page on a phone or a folded cover screen. The chosen form travels in the Intent
 * ([EXTRA_POP_OVER]), so [SubPageActivity] can switch when the phone is folded or unfolded while the page is open.
 */
object SubPages {
    /** The large-screen threshold the library uses (tablet, unfolded foldable). */
    const val LARGE_SCREEN_DP = 600

    const val EXTRA_POP_OVER = "com.fahadali.onemusic.extra.POP_OVER"

    /** The page was opened from the app itself, not from another such page: in a window there is nothing before it to go back to. */
    const val EXTRA_FIRST = "com.fahadali.onemusic.extra.POP_OVER_FIRST"

    /** How many such pages lie under it. */
    private const val EXTRA_DEPTH = "com.fahadali.onemusic.extra.POP_OVER_DEPTH"
    private const val EXTRA_PLACE = "com.fahadali.onemusic.extra.POP_OVER_PLACE"

    /** One UI 9's window. */
    private const val WIDTH_DP = 400
    private const val HEIGHT_DP = 909

    /** Where the window stands: at the top on the side menu's side, at the top under the page's buttons, or in the middle. */
    enum class Place { START, END, MIDDLE }

    /** Whether the screen is large. A page in a window may be told of no more than its window, which is narrow: then the screen itself is asked. */
    fun wantsPopOver(activity: Activity): Boolean =
        activity.resources.configuration.smallestScreenWidthDp >= LARGE_SCREEN_DP ||
            activity is SubPageActivity && activity.intent.getBooleanExtra(EXTRA_POP_OVER, false) && screenWidthDp(activity) >= LARGE_SCREEN_DP

    private fun screenWidthDp(activity: Activity): Float {
        val screen = ContextCompat.getDisplayOrDefault(activity).mode
        return min(screen.physicalWidth, screen.physicalHeight) / activity.resources.displayMetrics.density
    }

    /** Opens the page of [intent]. One opened from another such page stands where that one does, unless [place] says otherwise. */
    fun open(activity: Activity, intent: Intent, place: Place? = null) {
        val from = activity as? SubPageActivity
        intent.putExtra(EXTRA_FIRST, from == null)
        intent.putExtra(EXTRA_DEPTH, if (from == null) 0 else depthOf(from.intent) + 1)
        intent.putExtra(EXTRA_PLACE, (place ?: from?.intent?.let(::placeOf) ?: Place.START).name)
        start(activity, intent)
    }

    /** Opens [page] again in the form that the screen of [from], the one in front, wants. */
    internal fun openAgain(page: SubPageActivity, from: SubPageActivity) = start(from, Intent(page.intent))

    internal fun depthOf(intent: Intent) = intent.getIntExtra(EXTRA_DEPTH, 0)

    private fun placeOf(intent: Intent) = Place.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_PLACE) }

    private fun start(activity: Activity, intent: Intent) {
        if (!wantsPopOver(activity)) {
            intent.removeExtra(EXTRA_POP_OVER)
            activity.startActivity(intent)
            return
        }
        intent.putExtra(EXTRA_POP_OVER, true)
        val at = when (placeOf(intent)) {
            Place.END -> PopOverOptions.topRightAnchored(activity)
            Place.MIDDLE -> PopOverOptions.centerAnchored(activity)
            else -> PopOverOptions.topLeftAnchored(activity)
        }
        activity.startPopOverActivity(intent, at.copy(popOverSize = PopOverSize(HEIGHT_DP, WIDTH_DP, HEIGHT_DP, WIDTH_DP)))
    }
}
