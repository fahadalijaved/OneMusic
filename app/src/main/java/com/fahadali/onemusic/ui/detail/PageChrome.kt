package com.fahadali.onemusic.ui.detail

import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Space
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.common.standBetween
import com.fahadali.onemusic.ui.library.DetailHeaderView
import com.fahadali.onemusic.ui.library.list.PageInfo
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.roundToInt

/**
 * What a page has around its list: the bar that floats over it ([floatBar]), the page's header in it or beside the list ([attachHeader],
 * [showHeader]), and the place of what is said when there is no list ([keepInView]).
 *
 * The mini player and the player's sheet are not the page's: they are the main screen's ([com.fahadali.onemusic.ui.shell.OpenedPages]), or
 * those of a screen of its own ([com.fahadali.onemusic.ui.player.PlayerFoot]). [floor] is the mini player, down to which the page can be seen.
 */
class PageChrome(private val frame: ToolbarLayout, private val floor: View) {
    private val context = frame.context
    private val resources = context.resources
    private var header: DetailHeaderView? = null

    /** The bar floats over the page's list ([floatBar]). */
    var floatingBar: FloatingPageBar? = null
        private set

    /** The page opens with the bar open on its header; one made again (turned, folded), as it was left. */
    private var openAtStart = false

    /** The bar's height with its header open, as it was last asked for. */
    private var fitted = 0

    init {
        frame.toolbar.setTitleTextAppearance(context, R.style.TextAppearance_OneMusic_BarTitle)
        frame.toolbar.setSubtitleTextAppearance(context, R.style.TextAppearance_OneMusic_BarSubtitle)
    }

    /** [empty], and the [spinner] before it, stand in the middle of what shows of the page, whatever its header does ([standBetween]). */
    fun keepInView(empty: EmptyStateView, spinner: View? = null) {
        empty.standBetween(frame.appBarLayout, floor) { frame.setExpanded(false, true) }
        spinner?.standBetween(frame.appBarLayout, floor) {}
    }

    fun save(out: Bundle) {
        // Beside the list the header is always there: upright again it shows over a list at its top.
        if (header != null) out.putBoolean(KEY_HEADER_OPEN, if (headerInPane) floatingBar?.atTop == true else frame.isExpanded)
    }

    /**
     * Puts [header] over the list: in the bar, which opens on it, as high as the header is, and lets it go again as the list scrolls; or
     * sideways in the page's own column beside the list (activity_detail in layout-sw360dp-land has `R.id.detail_pane`). [header] null, or
     * a window too low for one: the page has no more than its name in the bar. [saved]: the page's saved state.
     */
    fun attachHeader(header: DetailHeaderView?, saved: Bundle?) {
        val column = frame.findViewById<ViewGroup>(R.id.detail_pane)
        if (column != null && header != null) {
            this.header = header
            header.inColumn = true
            column.addView(header, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            return
        }
        (column?.parent as? ViewGroup)?.removeView(column)
        if (header == null || resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            frame.isExpandable = false
            return
        }
        this.header = header
        openAtStart = saved?.getBoolean(KEY_HEADER_OPEN, true) ?: true
        val bar = frame.appBarLayout
        val inside = bar.children.filterIsInstance<CollapsingToolbarLayout>().first()
        // The library's own large title stays away: the header has the name.
        frame.setCustomTitleView(Space(context))
        // It stays wherever a finger leaves it, half open too.
        (inside.layoutParams as AppBarLayout.LayoutParams).scrollFlags =
            AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED
        // Under Back and the actions, which stay in front of it, and at a pace of its own: half the bar's.
        inside.addView(
            header, 0,
            CollapsingToolbarLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                collapseMode = CollapsingToolbarLayout.LayoutParams.COLLAPSE_MODE_PARALLAX
                topMargin = closedHeight
            },
        )
        bar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { moved, offset ->
            val range = moved.totalScrollRange
            val shows = headerAlpha(if (range > 0) -offset / range.toFloat() else 0f)
            if (header.alpha == shows) return@OnOffsetChangedListener
            header.alpha = shows
            // Gone from sight it is not read out either: the bar says the name then.
            header.importantForAccessibility = if (shows > 0f) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        })
        bar.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) bar.post(::fitBar)
        }
    }

    /** The closed bar's height, where the header's picture begins. */
    private val closedHeight: Int
        get() = resources.getDimensionPixelSize(androidx.appcompat.R.dimen.sesl_action_bar_height_with_padding)

    /** The open bar is as high as its header, for the width it has. */
    private fun fitBar() {
        val header = header?.takeIf { !it.inColumn } ?: return
        val bar = frame.appBarLayout
        // Before the page is laid out: it will be as wide as the place it is put in, which is less than the screen beside the side menu.
        val width = bar.width.takeIf { it > 0 } ?: (frame.parent as? View)?.width?.takeIf { it > 0 }
            ?: resources.run { (configuration.screenWidthDp * displayMetrics.density).roundToInt() }
        val height = closedHeight + header.heightFor(width)
        if (height == fitted) return
        fitted = height
        bar.seslSetCustomHeight(height)
    }

    /**
     * One UI 9.5's bar: [list] runs up under it, leaving the room it is told ([setTopRoom]) at its top, while it is what lies under the
     * bar ([overList]). [list] null: several lists take turns there, and [scrolled] says how far the one that shows has gone. After
     * [attachHeader].
     */
    fun floatBar(list: RecyclerView?, overList: () -> Boolean = { true }, scrolled: ((Int) -> Int)? = null, setTopRoom: (Int) -> Unit) {
        floatingBar = FloatingPageBar(frame, list, overList, pinned = header != null && !headerInPane, scrolled = scrolled, setTopRoom = setTopRoom)
    }

    /** Whether the header stands beside the list rather than in the bar. */
    val headerInPane: Boolean get() = header?.inColumn == true

    /**
     * Shows [page] in the header and the bar: the name as the bar's title, [collapsedSubtitle] under it once collapsed (a playlist's: how
     * many songs). The first page opens the bar (when [attachHeader] said so).
     */
    fun showHeader(page: PageInfo, collapsedSubtitle: String?) {
        header?.bind(page)
        fitBar()
        // Beside the list the name stands for good: the bar does not say it again.
        frame.setTitle(if (headerInPane) "" else page.title)
        frame.collapsedSubtitle = if (headerInPane) null else collapsedSubtitle
        if (openAtStart) {
            openAtStart = false
            frame.setExpanded(true, false)
        }
    }

    /**
     * The main screen's floating bar changed. The header beside the list does not mind it: it stands in the middle of the whole height, over
     * the gesture bar, and the floating bar begins where its column ends.
     */
    fun setBottomRoom() {
        val gestures = ViewCompat.getRootWindowInsets(frame)?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        frame.findViewById<View>(R.id.detail_pane)?.updatePadding(bottom = gestures)
    }

    companion object {
        /** Saved state: the bar was open on its header. */
        private const val KEY_HEADER_OPEN = "detail:headerOpen"

        /** How the header goes as the bar closes ([closed]: 0 open, 1 closed): evenly, and all of it before the bar is quite closed. */
        fun headerAlpha(closed: Float): Float = (1f - closed / GONE_AT).coerceIn(0f, 1f)

        /** The header has gone once the bar is 85 % closed. */
        const val GONE_AT = 0.85f
    }
}
