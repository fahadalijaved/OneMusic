package com.fahadali.onemusic.ui.detail

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.widget.ActionMenuView
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.children
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Closing
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.GlassPlate
import com.fahadali.onemusic.ui.common.PillShadow
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.library.SelectionTop
import com.fahadali.onemusic.ui.shell.PageTop
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import dev.oneuiproject.oneui.delegates.ViewRoundedCorner
import dev.oneuiproject.oneui.layout.ToolbarLayout
import kotlin.math.max
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.design.R as DesignR

/**
 * The bar of a page opened from another one, as One UI 9.5 has it: the page's [list] runs up under it to the top of the screen, and
 * once something is there Back floats in a circle of clear glass and the actions in a pill, and the page's name is gone: with the finger,
 * over the first [COMES_IN_DP] the list goes ([Closing]). With the list at its top the bar is the plain page, with nothing around its
 * buttons. While it searches it is solid; while it selects, what
 * stands there is told whether the list has left its top ([SelectionTop]). Sideways the page's name and picture stand in a column of
 * their own beside the list: only the actions are over the list then. While something else stands between the bar and the list (a row
 * of tabs: [overList] says no), the page lies under the bar as it always did. A page's own tabs can stand in the name's place, in a
 * pill of glass as well ([tabs]).
 *
 * The library's toolbar stays what it is (its buttons, its title, its menu); this lies between it and the list. It looks before each
 * frame is drawn at where the list and the bar are, and moves something only when they have moved, so no page has to tell it anything.
 */
class FloatingPageBar(
    private val frame: ToolbarLayout,
    /** What scrolls under the bar; null where that changes (the main screen's tabs): [scrolled] tells then. */
    private val list: RecyclerView?,
    private val overList: () -> Boolean = { true },
    /**
     * Back and the actions stand at the top of the screen over the open header's picture, not under it (where the library has them, and
     * where they left an empty band between the picture and the page).
     */
    private val pinned: Boolean = false,
    /** How many pixels what is under the bar is scrolled from its top, no more than it is asked for. */
    private val scrolled: ((Int) -> Int)? = null,
    /** The page's colour. */
    private val pageColor: Int = ThemeColors.page(frame.context),
    private val setTopRoom: (Int) -> Unit,
) {

    private val context: Context = frame.context
    private val bar = frame.appBarLayout
    private val stage = bar.parent as CoordinatorLayout
    private val content: View = stage.findViewById(DesignR.id.tbl_main_content)
    private val plates = Plates(context)
    private val pane: View? = frame.findViewById(R.id.detail_pane)
    private val paneTop = pane?.paddingTop ?: 0
    private var room = 0

    /** Keeps the glass showing what is behind it now. */
    val glass: FloatingGlass get() = plates.glass

    /** How far the glass has come in (for tests). */
    val shown: Float get() = plates.amount

    /** What the toolbar holds in the name's place, on a pill of glass of its own for as long as it shows. */
    var tabs: View? = null

    /** Nothing of the page is under the bar. */
    val atTop: Boolean get() = away(1) == 0

    init {
        val clear = 0
        bar.setBackgroundColor(clear)
        bar.children.filterIsInstance<CollapsingToolbarLayout>().forEach {
            it.setBackgroundColor(clear)
            it.setContentScrimColor(clear)
            it.setStatusBarScrimColor(clear)
        }
        // The toolbar's own; the one it searches with stays in the page's colour.
        frame.toolbar.backgroundTintList = ColorStateList.valueOf(clear)
        frame.clipToPadding = false
        frame.clipChildren = false
        stage.clipChildren = false
        // The room is taken inside the part that scrolls with the bar: that part itself must begin at the bar's end, by which the library
        // tells whether a short pull down opens the header.
        (content.parent as ViewGroup).clipChildren = false
        for (view in listOfNotNull(content, list)) (view as? ViewRoundedCorner)?.roundedCorners = 0
        // The glass over the list, the bar over the glass.
        plates.translationZ = OVER_LIST
        bar.stateListAnimator = null
        bar.outlineProvider = null
        bar.elevation = OVER_GLASS
        stage.addView(plates, CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
        val look = ViewTreeObserver.OnPreDrawListener {
            // Another page lies over this one.
            if (!frame.isShown) return@OnPreDrawListener true
            // The bar's height, or the status bar's over it, has changed: laid out again first, and drawn then. (Not while the page is
            // being laid out: asked for then, the library's bar no longer heard it was to close.)
            val changed = makeRoom()
            if (!changed) follow()
            !changed
        }
        plates.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnPreDrawListener(look)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnPreDrawListener(look)
        })
        if (plates.isAttachedToWindow) plates.viewTreeObserver.addOnPreDrawListener(look)
        // Back on the page from another screen, or from a page opened over it: the glass is set up again.
        frame.findViewTreeLifecycleOwner()?.lifecycle?.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = glass.wake()
            override fun onResume(owner: LifecycleOwner) = glass.wake()
        })
    }

    /** The list begins at the top of the screen and leaves the bar's height free there. True: that has just changed. */
    private fun makeRoom(): Boolean {
        val height = bar.height - bar.totalScrollRange
        val now = if (overList()) frame.paddingTop + height else 0
        if (height <= 0 || now == room) return false
        room = now
        // The header opens only over a list at its top. (The library knows that only once a finger has scrolled the list.)
        ((bar.layoutParams as? CoordinatorLayout.LayoutParams)?.behavior as? AppBarLayout.Behavior)?.setDragCallback(object : AppBarLayout.Behavior.DragCallback() {
            override fun canDrag(appBarLayout: AppBarLayout) = if (list != null) !list.canScrollVertically(-1) else away(1) == 0
        })
        content.updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = -now }
        plates.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            this.height = now
            topMargin = -frame.paddingTop
        }
        setTopRoom(now)
        // The column begins at the top of the screen, behind the bar, which has nothing but Back there: its picture stands in the middle of it all.
        pane?.updatePadding(top = paneTop + frame.paddingTop)
        // What stands in the list's place meanwhile (the spinner, the empty page) keeps clear of the bar as well.
        (list?.parent as? FrameLayout)?.children?.filter { it !== list }?.forEach {
            val centred = ((it.layoutParams as FrameLayout.LayoutParams).gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.CENTER_VERTICAL
            it.translationY = if (centred) now / 2f else now.toFloat()
        }
        return true
    }

    private fun follow() {
        if (room > 0 && pinned) {
            val open = (bar.bottom - (room - frame.paddingTop)).coerceAtLeast(0)
            for (bar in listOfNotNull(frame.toolbar, standIn(DesignR.id.toolbarlayout_action_mode_toolbar), standIn(DesignR.id.toolbarlayout_search_toolbar))) {
                if (bar.translationY != -open.toFloat()) bar.translationY = -open.toFloat()
            }
        }
        // What the library searches with has a ground of its own over the toolbar, but not on a page whose header is open or in its column;
        // what it selects with never has.
        if (room > 0 && (pinned || pane != null || frame.isActionMode || away)) makeWay(frame.isSearchMode || frame.isActionMode)
        val closed = room > 0 && bar.bottom <= room - frame.paddingTop
        val range = comesIn(context)
        val far = if (closed) away(range) / range.toFloat() else 0f
        SelectionTop.of(frame)?.away = far > 0f
        // While it searches, what stood there when that began decides whether it is solid.
        if (!frame.isSearchMode) part = far
        dress()
        placeName()
    }

    /** How far the list has gone of the way over which the glass comes and the page's name goes ([0, 1]). */
    private var part = 0f

    private fun dress() {
        val glass = if (frame.isSearchMode || frame.isActionMode) 0f else Closing.glass(part)
        // Over the column beside the list nothing ever comes under Back.
        plates.pose(glass, if (pane == null) glass else 0f, if (tabs?.isVisible == true) glass else 0f, frame.isSearchMode && part > 0f)
    }

    /** Beside the library's own fading of the name as a large header closes, which stays as it is. */
    private fun placeName() {
        val toolbar = frame.toolbar
        val name = Closing.name(part)
        for (i in 0 until toolbar.childCount) {
            val line = toolbar.getChildAt(i) as? TextView ?: continue
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (line.transitionAlpha != name) line.transitionAlpha = name
            } else if (name < 1f) line.alpha = name
        }
    }

    /** The bar the library searches or selects with, once it has made it: as clear as its toolbar, for the open header is behind it. */
    private fun standIn(id: Int): View? = bar.findViewById<View>(id)?.also { if (it.background != null) it.background = null }

    private var away = false

    /** Back, the name and the actions leave while the page searches or selects: the bar for that is in their place, and does not cover them. */
    private fun makeWay(on: Boolean) {
        if (on == away) return
        away = on
        val toolbar = frame.toolbar
        // With the header open its name was not in the bar, and would come in only to go: the header closes for the search or the selection.
        val open = bar.bottom > room - frame.paddingTop
        toolbar.children.filterIsInstance<TextView>().forEach { if (!on || open) it.isInvisible = on }
        if (on) {
            toolbar.alpha = 0f
            listOfNotNull(standIn(DesignR.id.toolbarlayout_action_mode_toolbar), standIn(DesignR.id.toolbarlayout_search_toolbar)).filter { it.isVisible }.forEach {
                it.animate().cancel()
                it.alpha = 1f
            }
        } else {
            toolbar.alpha = 1f
        }
    }

    /** How far what is under the bar is from its top, up to [range]. */
    private fun away(range: Int): Int = when {
        scrolled != null -> scrolled.invoke(range)
        list != null && list.isVisible -> PageTop.offsetOf(list, range)
        else -> 0
    }

    private fun px(dp: Float) = ThemeColors.dp(context, dp).roundToInt()

    /** The two plates, and the page's colour in their place while the page searches. */
    private inner class Plates(context: Context) : ViewGroup(context) {
        private val back = GlassPlate(context)
        private val actions = GlassPlate(context)
        private val middle = GlassPlate(context)
        private val all = listOf(back, actions, middle)
        private val fill = Paint().apply { color = pageColor }
        private val shadow = PillShadow(context)
        private val at = Rect()
        private val half = px(BAR_DP) / 2
        val glass = FloatingGlass(this, GlassPlate.Together(all)).follow(bar)

        var amount = 0f
            private set

        /** The same for Back, which lies over the page's own column sideways, and for what stands in the name's place. */
        private var backAmount = 0f
        private var middleAmount = 0f
        private var solid = false

        init {
            for (plate in all) {
                plate.clear = true
                addView(plate)
            }
            setWillNotDraw(false)
            clipChildren = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place()

        fun pose(amount: Float, backAmount: Float, middleAmount: Float, solid: Boolean) {
            // Most of the time nothing is under the bar, and there is nothing to place.
            val nothing = amount == 0f && backAmount == 0f && middleAmount == 0f
            if (nothing && this.amount == 0f && this.backAmount == 0f && this.middleAmount == 0f && solid == this.solid) return
            if (amount != this.amount || backAmount != this.backAmount || middleAmount != this.middleAmount || solid != this.solid) {
                this.amount = amount
                this.backAmount = backAmount
                this.middleAmount = middleAmount
                this.solid = solid
                invalidate()
            }
            place()
        }

        /** Each plate behind what it carries. The toolbar's parts are read, never moved. */
        private fun place() {
            if (width == 0) return
            val toolbar = frame.toolbar
            val button = toolbar.children.firstOrNull { it is ImageButton && it.isVisible }
            val line = button?.let { bounds(it).centerY() } ?: bounds(toolbar).centerY()
            if (button == null) back.show(0f) else glyph(button).let { put(back, it - half, it + half, line, backAmount) }
            val held = tabs?.takeIf { it.isVisible && it.width > 0 }
            if (held == null) middle.show(0f) else bounds(held).let { put(middle, it.left, it.right, line, middleAmount) }

            val items = toolbar.children.filterIsInstance<ActionMenuView>().firstOrNull()?.children?.filter { it.isVisible && it.width > 0 }?.toList().orEmpty()
            if (items.isEmpty()) actions.show(0f) else {
                var left = Int.MAX_VALUE
                var right = Int.MIN_VALUE
                for (item in items) {
                    val at = glyph(item)
                    // An icon counts by its middle, an action in words by its own width.
                    val reach = if ((item as? TextView)?.text.isNullOrEmpty()) half else max(half, item.width / 2)
                    left = minOf(left, at - reach)
                    right = max(right, at + reach)
                }
                put(actions, left, right, line, amount)
            }
        }

        private fun bounds(view: View): Rect {
            at.set(0, 0, view.width, view.height)
            stage.offsetDescendantRectToMyCoords(view, at)
            at.offset(view.translationX.roundToInt() - left, -top)
            return at
        }

        /** Where the middle of a button's glyph is: its padding is not the same on both sides. (More options holds its glyph in a view within.) */
        private fun glyph(button: View): Int {
            val face = (button as? ViewGroup)?.children?.firstOrNull { it.isVisible } ?: button
            return bounds(face).left + (face.paddingLeft + face.width - face.paddingRight) / 2
        }

        private fun put(plate: GlassPlate, left: Int, right: Int, line: Int, amount: Float) {
            if (plate.left != left || plate.right != right || plate.top != line - half) {
                plate.measure(MeasureSpec.makeMeasureSpec(right - left, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(2 * half, MeasureSpec.EXACTLY))
                plate.layout(left, line - half, right, line + half)
                if (amount > 0f) invalidate()
            }
            plate.show(amount)
        }

        override fun onDraw(canvas: Canvas) {
            // Its own room only: nothing here is clipped to it.
            if (solid) return canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
            for (plate in all) shadow.draw(canvas, plate)
        }
    }

    companion object {
        /** The glass comes in while the list goes its first way under the bar. */
        private const val COMES_IN_DP = 20f

        /** [COMES_IN_DP] in pixels: how far a page tells this bar it has scrolled. */
        fun comesIn(context: Context): Int = ThemeColors.dp(context, COMES_IN_DP).roundToInt()

        /** One UI 9.5's floating header: 48dp high. */
        private const val BAR_DP = 48f

        private const val OVER_LIST = 1f
        private const val OVER_GLASS = 2f
    }
}
