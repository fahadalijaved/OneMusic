package com.fahadali.onemusic.ui.shell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Closing
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.GlassPlate
import com.fahadali.onemusic.ui.common.PillShadow
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.Press
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The main screen's header on a phone, with One UI 9.5's parts and places. With the page at its top: the app's name with Search and More
 * options beside it, and the tab row under them, on the plain page. As the page scrolls the tab row goes up with it and takes the name's
 * place, closing up into a floating pill of clear glass at the start, with Search and More options in a second one at the end; the page
 * runs on behind both, up to the edge of the screen.
 *
 * It lies over the pages, which leave [roomHeight] free at their top. [setOffset] says how far the open page has scrolled; everything is
 * placed from that ([Closing]), so the header moves exactly with the finger, and between two pages it is as far as each of them says
 * ([MainActivity] blends the two while a swipe goes on). Only its own words, buttons and pills take touches; the rest falls through to
 * the page.
 *
 * While songs are picked ([selecting]) the bar for that stands where the name or the pills are: they make way at once. The tab row under
 * the name stays, grey ([TabPillStrip.setTabsEnabled]), for as long as the page is at its top.
 */
class FloatingHeader @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : ViewGroup(context, attrs) {

    private val titleBlock: View
    private val subtitle: TextView
    private val tabsPlate: GlassPlate
    private val actionsPlate: GlassPlate
    private val actions: View
    val strip: TabPillStrip
    val create: View
    val search: View
    val more: View

    private val barHeight = resources.getDimensionPixelSize(R.dimen.header_bar_height)
    private val titleRow = resources.getDimensionPixelSize(R.dimen.header_title_row)
    private val titleTop = resources.getDimensionPixelSize(R.dimen.header_title_top)
    private val tabRow = resources.getDimensionPixelSize(R.dimen.header_tab_row)
    private val side = resources.getDimensionPixelSize(R.dimen.header_side)
    private val titleStart = resources.getDimensionPixelSize(R.dimen.header_title_start)
    private val inner = resources.getDimensionPixelSize(R.dimen.header_bar_inner)
    private val between = resources.getDimensionPixelSize(R.dimen.header_bar_gap)

    /** Where the two pills stand under the status bar. */
    private val barDown = titleTop + (titleRow - titleTop - barHeight) / 2
    private val shadow = PillShadow(context)
    private val stripBounds = Rect()

    /** The words start this far into the tab row's first tab. */
    private val wordInset = ThemeColors.dp(context, TabPillStrip.SIDE_DP).roundToInt()

    /** The status bar's height: the header starts under it. */
    var statusBar = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    /** How far the page scrolls while the header closes: as far as the tab row has to go up. */
    val range: Int = titleRow + (tabRow - barHeight) / 2 - barDown

    /** The room the pages leave at their top: the header with the page at its top. */
    val roomHeight: Int get() = statusBar + titleRow + tabRow

    /** How far the header has closed ([0, range]). */
    var offset = 0
        private set

    /** Whether the tab row is in its pill. */
    val closed: Boolean get() = offset >= range

    /** Whether the page has left its top. */
    val left: Boolean get() = offset > 0

    private val part: Float get() = offset / range.toFloat()

    /** Songs are being picked: another bar has the place of the name, the actions and the pills. */
    var selecting = false
        set(value) {
            if (field == value) return
            field = value
            show()
        }

    /** Keeps the two pills showing what is behind them now. */
    val glass: FloatingGlass

    init {
        LayoutInflater.from(context).inflate(R.layout.view_floating_header, this, true)
        titleBlock = findViewById(R.id.header_title_block)
        subtitle = findViewById(R.id.header_subtitle)
        tabsPlate = findViewById(R.id.header_tabs_plate)
        actionsPlate = findViewById(R.id.header_actions_plate)
        strip = findViewById(R.id.tab_strip)
        actions = findViewById(R.id.header_actions)
        create = findViewById(R.id.header_create)
        search = findViewById(R.id.header_search)
        more = findViewById(R.id.header_more)
        for (button in listOf(create, search, more)) {
            button.background = ThemeColors.roundedRipple(context, BUTTON_RADIUS_DP)
            TooltipCompat.setTooltipText(button, button.contentDescription)
        }
        Press.button(create, search, more)
        for (plate in listOf(tabsPlate, actionsPlate)) plate.clear = true
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        glass = FloatingGlass(this, GlassPlate.Together(listOf(tabsPlate, actionsPlate)))
    }

    /** The tabs' pill on the screen while they stand in it, or null. */
    fun tabsPlace(): Rect? {
        if (!closed || width == 0) return null
        val at = IntArray(2).also(tabsPlate::getLocationOnScreen)
        return Rect(at[0], at[1], at[0] + tabsPlate.width, at[1] + tabsPlate.height)
    }

    /** What is said under the app's name (Offline mode), or nothing. */
    fun setSubtitle(text: CharSequence?) {
        subtitle.text = text
        subtitle.isVisible = !text.isNullOrEmpty()
    }

    /** The page is [px] from its top. */
    fun setOffset(px: Int) {
        val to = px.coerceIn(0, range)
        if (to == offset) return
        offset = to
        show()
        place()
    }

    /** What stands here now, and how much of it is there. */
    private fun show() {
        titleBlock.alpha = Closing.name(part)
        titleBlock.isInvisible = selecting || titleBlock.alpha == 0f
        actions.isInvisible = selecting
        strip.isInvisible = selecting && left
        val glass = if (selecting) 0f else Closing.glass(part)
        tabsPlate.show(glass)
        actionsPlate.show(glass)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        shadow.draw(canvas, tabsPlate)
        shadow.draw(canvas, actionsPlate)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        actions.measure(free, MeasureSpec.makeMeasureSpec(barHeight, MeasureSpec.EXACTLY))
        val name = (width - titleStart - side - actions.measuredWidth).coerceAtLeast(0)
        titleBlock.measure(MeasureSpec.makeMeasureSpec(name, MeasureSpec.AT_MOST), free)
        strip.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(tabRow, MeasureSpec.EXACTLY))
        setMeasuredDimension(width, roomHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place()

    /** Puts everything where [offset] has it: only the header's own parts are measured and placed. */
    private fun place() {
        if (width == 0) return
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val barTop = statusBar + barDown

        // The name goes up with the page.
        val nameTop = statusBar + titleTop + (titleRow - titleTop - titleBlock.measuredHeight) / 2 - offset
        placeAt(titleBlock, titleStart, nameTop, titleBlock.measuredWidth, titleBlock.measuredHeight, rtl)

        // The actions stay where they are; the glass comes in behind them.
        val actionsStart = width - side - actions.measuredWidth
        placeAt(actions, actionsStart, barTop, actions.measuredWidth, barHeight, rtl)
        put(actionsPlate, actionsStart, barTop, actions.measuredWidth, barHeight, rtl)

        // The tab row: the whole width with the page at its top, and closed in a pill as wide as it needs or as there is room beside the
        // actions. It has drawn in before it comes level with them, so the two never touch.
        val drawn = Closing.drawn(part)
        val hugged = min(actionsStart - between - side, strip.contentWidth + 2 * inner).coerceAtLeast(0)
        val start = lerp(0, side, drawn)
        val wide = lerp(width, hugged, drawn)
        val top = barTop + range - offset
        put(tabsPlate, start, top, wide, barHeight, rtl)
        // Open, the row's first word lines up with the app's name, and the row runs to the screen's edges as it scrolls.
        val room = lerp(titleStart - wordInset, 0, drawn)
        if (strip.paddingStart != room || strip.paddingEnd != room) strip.setPaddingRelative(room, 0, room, 0)
        val aside = lerp(0, inner, drawn)
        val high = lerp(tabRow, barHeight, drawn)
        put(strip, start + aside, top + (barHeight - high) / 2, wide - 2 * aside, high, rtl)
        // The words dissolve towards the row's ends and end there: outside its own bounds the row would go on drawing.
        stripBounds.set(0, 0, strip.width, strip.height)
        strip.clipBounds = stripBounds
    }

    private fun lerp(a: Int, b: Int, f: Float) = (a + (b - a) * f).roundToInt()

    private fun put(view: View, start: Int, top: Int, width: Int, height: Int, rtl: Boolean) {
        view.measure(MeasureSpec.makeMeasureSpec(width.coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        placeAt(view, start, top, width.coerceAtLeast(0), height, rtl)
    }

    private fun placeAt(view: View, start: Int, top: Int, width: Int, height: Int, rtl: Boolean) {
        val left = if (rtl) this.width - start - width else start
        view.layout(left, top, left + width, top + height)
    }

    private companion object {
        const val BUTTON_RADIUS_DP = 24f
    }
}
