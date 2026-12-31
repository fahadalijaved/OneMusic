package com.fahadali.onemusic.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.EdgeLight
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.WholeHeightLayout
import com.google.android.material.oneui.responsivepane.ResponsiveDrawerLayout
import com.google.android.material.oneui.responsivepane.ResponsivePaneLayout
import com.google.android.material.oneui.responsivepane.helper.ResponsiveConfigBuilder
import com.google.android.material.oneui.responsivepane.helper.ResponsivePaneLayoutMode
import com.google.android.material.oneui.responsivepane.model.PaneState
import kotlin.math.roundToInt
import com.google.android.material.R as MaterialR

/**
 * The side menu of a large screen, as One UI 9.5's own apps have it: closed, its icons stand straight on the page; opened (its button,
 * or a pull), it comes over the page as a floating pane of glass and the page stays where it is. A touch beside it, Back, or choosing
 * a tab closes it. In a window wide enough for both ([BESIDE_DP]) it is open from the start and the page stands beside it, without glass.
 *
 * The library's pane does the moving, the pulling, the glass and the shadow ([ResponsivePaneLayout]); only the light along its edge, which
 * the library does not have yet, is drawn here.
 */
@SuppressLint("RestrictedApi")
class SidePane(private val root: ResponsivePaneLayout) {

    private val context: Context = root.context
    private val drawer: ResponsiveDrawerLayout = root.findViewById(MaterialR.id.responsive_pane_drawer)
    private val page: View = root.findViewById(MaterialR.id.responsive_pane_content)
    private val edge = EdgeLight(context, px(CORNER_DP).toFloat())

    val menu: SideMenu = root.findViewById(R.id.side_menu)

    /** Whether the page stands beside the open menu instead of under it. */
    val beside = context.resources.configuration.screenWidthDp >= BESIDE_DP

    /** How far the menu is open. */
    var openness = 0f
        private set

    val isOpen: Boolean get() = openness > 0.5f

    /** Back closes the menu. */
    val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = root.close()
    }

    /** Keeps the open menu's glass showing what is behind it now. */
    val glass: FloatingGlass

    init {
        // Before the pane is first drawn: closed, it has no ground.
        drawer.background = GradientDrawable().apply {
            setColor(context.getColor(R.color.side_menu_ground))
            cornerRadius = px(CORNER_DP).toFloat()
            alpha = 0
        }
        drawer.foreground = edge
        if (beside) {
            for (state in PaneState.entries) root.setPaneConfig(state, ResponsiveConfigBuilder.create(context, ResponsivePaneLayoutMode.LARGE, state).build())
            root.setOutsideTouchEnabled(true)
        } else drawer.applyBlurInfo(context)
        root.addResponsivePaneListener(object : ResponsivePaneLayout.ResponsivePaneListener {
            override fun onDrawerSlide(drawer: View, slideRatio: Float) = follow(slideRatio)
            override fun onDrawerOpened(drawer: View) = follow(1f)
            override fun onDrawerClosed(drawer: View) = follow(0f)
        })
        menu.onToggle = { if (isOpen) root.close() else root.open() }
        glass = FloatingGlass(drawer, Glass())
        // Under the status bar, clear of the gesture bar.
        ViewCompat.setOnApplyWindowInsetsListener(drawer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val under = (root.parent as? WholeHeightLayout)?.gestureBar ?: bars.bottom
            v.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = bars.top + px(TOP_DP)
                bottomMargin = under + px(GAP_DP)
                marginStart = px(GAP_DP) + if (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) bars.right else bars.left
            }
            insets
        }
        follow(if (root.isOpen()) 1f else 0f)
    }

    /** Closes the menu if it lies over the page. */
    fun close() {
        if (!beside && openness > 0f) root.close()
    }

    /** While something on the page is searched for or picked. */
    var locked: Boolean
        get() = menu.locked
        set(value) {
            menu.locked = value
            if (value) close()
        }

    private fun follow(ratio: Float) {
        openness = ratio
        menu.openness = ratio
        back.isEnabled = !beside && ratio > 0f
        val lit = if (beside) 0f else COMES_IN.getInterpolation(ratio)
        edge.alpha = (lit * 255).roundToInt()
        val start = px(GAP_DP + if (beside) SideMenu.lerp(SideMenu.CLOSED_DP, SideMenu.OPEN_DP, ratio) else SideMenu.CLOSED_DP)
        if (page.paddingStart != start) page.updatePaddingRelative(start = start)
    }

    private fun px(dp: Float) = ThemeColors.dp(context, dp).roundToInt()

    private inner class Glass : FloatingGlass.Glass {
        private var setUpAtNight = CanvasBlur.night(context)

        override val blurred: Boolean get() = drawer.isBlurApplied()

        override val current: Boolean
            get() = beside || blurred == CanvasBlur.available(context) && (!blurred || setUpAtNight == CanvasBlur.night(context))

        override fun redraw() {
            if (openness > 0f && blurred) drawer.invalidate()
        }

        // On its way the pane sets its glass up itself, for every width it has.
        override fun rearm(): Boolean {
            if (beside || openness > 0f && openness < 1f) return blurred
            setUpAtNight = CanvasBlur.night(context)
            return drawer.applyBlurInfo(context)
        }
    }

    companion object {
        /** From this width on the page stands beside the open menu. */
        const val BESIDE_DP = 960

        /** The pane's distance from the window's side and from the gesture bar, from the status bar, and its corners. */
        const val GAP_DP = 10f
        const val TOP_DP = 4f
        const val CORNER_DP = 22f

        /** How the glass comes in with the pane's width, in One UI 9.5, and the light on its edge with it. */
        private val COMES_IN = PathInterpolator(0.22f, 0.25f, 0f, 1f)
    }
}
