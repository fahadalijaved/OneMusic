package com.fahadali.onemusic.ui.shell

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.widget.NestedScrollView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.Press
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.R as OuiR

/**
 * What stands in the side menu of a large screen ([SidePane]): the button that opens and closes it, a row for each tab, and under a line
 * of dots Your listening and Settings. Closed, only the icons show; open, their names stand beside them. It is always laid out as wide as the open menu and
 * its pane shows as much of it as there is room for, so nothing moves while it opens: the names come in ([openness]), and a row's fill
 * and the dots grow with the pane.
 *
 * Its sizes are those of the menus in One UI 9.5's own apps.
 */
class SideMenu @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    var onTab: (MainTab) -> Unit = {}
    var onSettings: () -> Unit = {}
    var onListening: () -> Unit = {}
    var onToggle: () -> Unit = {}

    private val ink = context.getColor(R.color.side_menu_ink)
    private val fill = context.getColor(R.color.selected_fill)
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }

    /** Opens and closes the menu. */
    val button: ImageButton = round(OuiR.drawable.ic_oui_drawer) { onToggle() }

    private val dots = Dots(context)

    private val listening = Row(null, context.getString(R.string.listening_title), R.drawable.ic_listening_outline, R.drawable.ic_listening_outline) { onListening() }

    /** Settings, the last row. */
    val settings: View = Row(null, context.getString(R.string.action_settings), OuiR.drawable.ic_oui_settings_outline, OuiR.drawable.ic_oui_settings_outline) { onSettings() }

    /** The tabs that have a row, in order. */
    var tabs: List<MainTab> = emptyList()
        private set

    /** The open tab. */
    var current: MainTab? = null
        set(value) {
            field = value
            mark()
        }

    /** How far the menu is open: 0 its icons only, 1 all of it. */
    var openness = -1f
        set(value) {
            if (field == value) return
            field = value
            eachRow(::pose)
            pose(listening)
            pose(settings as Row)
            dots.reach = px(lerp(CLOSED_DP, OPEN_DP, value) - 2 * DOTS_SIDE_DP)
            val word = context.getString(if (value > 0.5f) R.string.side_menu_close else R.string.side_menu_open)
            if (button.contentDescription != word) button.say(word)
        }

    /** While something on the page is being searched for or picked, the menu is there but does nothing. */
    var locked = false
        set(value) {
            if (field == value) return
            field = value
            alpha = if (value) LOCKED_ALPHA else 1f
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
            descendantFocusability = if (value) FOCUS_BLOCK_DESCENDANTS else FOCUS_AFTER_DESCENDANTS
        }

    init {
        orientation = VERTICAL
        val head = FrameLayout(context).apply {
            setPadding(px(SIDE_DP), px(HEAD_TOP_DP), px(SIDE_DP), px(HEAD_BOTTOM_DP))
            addView(button, FrameLayout.LayoutParams(px(BUTTON_DP), px(BUTTON_DP), Gravity.START))
        }
        addView(head, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(rows, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(dots, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(DOTS_HEIGHT_DP)).apply { setMargins(px(DOTS_SIDE_DP), 0, px(DOTS_SIDE_DP), 0) })
            addView(listening, rowPlace())
            addView(settings, rowPlace())
        }
        val list = NestedScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
            clipToPadding = false
            setPadding(0, 0, 0, px(LIST_BOTTOM_DP))
            addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        addView(list, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        openness = 0f
    }

    /** A row for each of [tabs], in their order. */
    fun show(tabs: List<MainTab>) {
        if (tabs == this.tabs) return
        this.tabs = tabs
        rows.removeAllViews()
        for (tab in tabs) {
            val row = Row(tab, context.getString(tab.labelRes), tab.iconRes, tab.openIconRes) { onTab(tab) }
            pose(row)
            rows.addView(row, rowPlace())
        }
        mark()
    }

    private fun rowPlace() = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        setMargins(px(SIDE_DP), px(ROW_GAP_DP), px(SIDE_DP), px(ROW_GAP_DP))
    }

    private fun pose(row: Row) = row.pose(openness, px(lerp(CLOSED_DP, OPEN_DP, openness) - 2 * SIDE_DP))

    private fun mark() = eachRow { row ->
        val on = row.tab == current
        if (row.isSelected != on) row.isSelected = on
    }

    fun rowOf(tab: MainTab): View? = (0 until rows.childCount).map { rows.getChildAt(it) as Row }.firstOrNull { it.tab == tab }

    // Locked, a touch goes nowhere, and does not pull the menu open either.
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (locked) parent?.requestDisallowInterceptTouchEvent(true)
        return locked || super.onInterceptTouchEvent(event)
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = locked || super.onTouchEvent(event)

    private inline fun eachRow(what: (Row) -> Unit) {
        for (i in 0 until rows.childCount) what(rows.getChildAt(i) as Row)
    }

    /** One line of the menu: its icon ([openIcon] while its tab is the open one) and its name. */
    private inner class Row(
        val tab: MainTab?,
        private val name: String,
        @param:DrawableRes private val plainIcon: Int,
        @param:DrawableRes private val openIcon: Int,
        onClick: () -> Unit,
    ) : LinearLayout(this.context) {
        private val ground = Reach(
            RippleDrawable(
                ColorStateList.valueOf(ThemeColors.attr(context, androidx.appcompat.R.attr.colorControlHighlight)),
                StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_selected), ThemeColors.roundedRect(context, fill, CORNER_DP)) },
                ThemeColors.roundedRect(context, Color.BLACK, CORNER_DP),
            ),
        )
        private val words = TextView(context).apply {
            text = name
            setTextColor(ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, WORDS_SP)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        private val plain = words.typeface
        private val icon = ImageView(context).apply {
            setImageResource(plainIcon)
            imageTintList = ColorStateList.valueOf(ink)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(ROW_DP)
            background = ground
            isFocusable = true
            contentDescription = name
            addView(icon, LayoutParams(px(ICON_DP), px(ICON_DP)).apply { marginStart = px(ICON_IN_DP) })
            addView(words, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = px(WORDS_AFTER_DP)
                marginEnd = px(ICON_IN_DP)
            })
            setOnClickListener { onClick() }
            ViewCompat.setAccessibilityDelegate(this, ROLE)
        }

        /** The open tab's row: its fill, its icon filled in and its name bolder. */
        override fun setSelected(selected: Boolean) {
            if (selected != isSelected) {
                icon.setImageResource(if (selected) openIcon else plainIcon)
                words.typeface = if (selected) bolder(plain) else plain
            }
            super.setSelected(selected)
        }

        /** [reach]: how much of the row the pane shows, which is how far its fill goes. */
        fun pose(openness: Float, reach: Int) {
            words.alpha = ((openness - WORDS_FROM) / (1f - WORDS_FROM)).coerceIn(0f, 1f)
            ground.reach = reach
            // Closed, a long press says the name that isn't there to read.
            TooltipCompat.setTooltipText(this, if (openness == 0f) name else null)
        }
    }

    /** The line of dots over Settings, as long as there is menu. */
    private inner class Dots(context: Context) : View(context) {
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.side_menu_dots) }
        private val size = ThemeColors.dp(context, DOT_DP)
        private val step = ThemeColors.dp(context, DOT_STEP_DP)

        var reach = 0
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        override fun onDraw(canvas: Canvas) {
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            var x = size / 2
            while (x + size / 2 <= reach) {
                canvas.drawCircle(if (rtl) width - x else x, height / 2f, size / 2, ink)
                x += step
            }
        }
    }

    private fun round(@DrawableRes icon: Int, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(ink)
        scaleType = ImageView.ScaleType.CENTER
        background = ThemeColors.roundedRipple(context, BUTTON_DP / 2)
        setPadding(0, 0, 0, 0)
        Press.button(this)
        setOnClickListener { onClick() }
    }

    private fun View.say(word: String) {
        contentDescription = word
        TooltipCompat.setTooltipText(this, word)
    }

    private fun px(dp: Float) = ThemeColors.dp(context, dp).roundToInt()

    /** A row's fill and its press, no wider than the part of the row that shows. */
    private class Reach(inner: Drawable) : DrawableWrapper(inner) {
        var reach = 0
            set(value) {
                if (field == value) return
                field = value
                onBoundsChange(bounds)
                invalidateSelf()
            }

        override fun onBoundsChange(bounds: Rect) {
            val wide = reach.coerceAtMost(bounds.width())
            if (layoutDirection == View.LAYOUT_DIRECTION_RTL) drawable?.setBounds(bounds.right - wide, bounds.top, bounds.right, bounds.bottom)
            else drawable?.setBounds(bounds.left, bounds.top, bounds.left + wide, bounds.bottom)
        }

        override fun onLayoutDirectionChanged(layoutDirection: Int): Boolean {
            super.onLayoutDirectionChanged(layoutDirection)
            onBoundsChange(bounds)
            return true
        }
    }

    companion object {
        /** The menu's own width, closed and open. */
        const val CLOSED_DP = 72f
        const val OPEN_DP = 300f

        private const val SIDE_DP = 14f
        private const val HEAD_TOP_DP = 8f
        private const val HEAD_BOTTOM_DP = 8f
        private const val LIST_BOTTOM_DP = 8f
        private const val BUTTON_DP = 44f
        private const val ROW_DP = 40f
        private const val ROW_GAP_DP = 6f
        private const val CORNER_DP = 8f
        private const val ICON_DP = 24f
        private const val ICON_IN_DP = 10f
        private const val WORDS_AFTER_DP = 12f

        /** The names come in once the menu is this far open. */
        private const val WORDS_FROM = 0.1f

        /** The line of dots: the room it has, how far in it starts, a dot, and from one to the next. */
        private const val DOTS_HEIGHT_DP = 24f
        private const val DOTS_SIDE_DP = 24f
        private const val DOT_DP = 1.5f
        private const val DOT_STEP_DP = 4.5f
        private const val WORDS_SP = 17f

        private const val LOCKED_ALPHA = 0.4f
        private const val OPEN_WEIGHT = 600

        private fun bolder(plain: Typeface?): Typeface =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Typeface.create(plain, OPEN_WEIGHT, false) else OneUiFont.of(OPEN_WEIGHT)

        fun lerp(from: Float, to: Float, by: Float) = from + (to - from) * by

        private val ROLE = object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }
}
