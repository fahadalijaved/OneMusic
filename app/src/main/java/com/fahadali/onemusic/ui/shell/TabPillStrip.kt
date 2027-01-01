package com.fahadali.onemusic.ui.shell

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.withTranslation
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The main screen's tab row, as One UI 9.5 has it: words of one size, the open one in a pill. The pill follows the pager: a swipe
 * slides it from one word to the next, stretching to fit, as the words' colours and weights cross over, and the row scrolls to keep it
 * in the middle. A tap on a neighbour rides the pager's own smooth scroll; a tap further away slides the pill straight there.
 * A word under the finger answers with a pill of its own, a little smaller ([Row.press]).
 *
 * Moving the pill only draws; nothing is laid out again. Wire it to the pager with [setupWithPager]; the pages' adapter changing
 * (Manage tabs) rebuilds the tabs. The row takes any size it is given ([FloatingHeader] has it in two places) and keeps the open tab
 * in view; the pill stands in the middle of its height, all of which takes the taps.
 */
class TabPillStrip @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : HorizontalScrollView(context, attrs, defStyleAttr) {

    private val argb = ArgbEvaluator()
    @VisibleForTesting internal val primaryColor = ThemeColors.textPrimary(context)
    @VisibleForTesting internal val secondaryColor = ThemeColors.textSecondary(context)
    @VisibleForTesting internal val disabledColor = context.getColor(R.color.tab_text_disabled)

    // After the colours, which it draws with.
    private val row = Row(context)

    /** How open each tab is, 0..1; they add up to 1. */
    private var weights = FloatArray(0)
    private var pager: ViewPager2? = null
    private var labelOf: (Int) -> CharSequence = { "" }
    private var observed: RecyclerView.Adapter<*>? = null
    private var selected = -1

    /** A tap on a tab further than the next one: the pill crosses over on its own, and the pager's callbacks wait until it rests. */
    private var jump: ValueAnimator? = null
    private var jumping = false

    /**
     * The tabs share the row between them, each as wide as the next, as One UI 9.5 has two on a page; on a screen wider than [SHARE_FROM_DP]
     * three quarters of it, in the middle. Only where all of them fit so.
     */
    var shares = false
        set(value) {
            field = value
            requestLayout()
        }

    /** What each tab gets of the row while they share it; 0: each is as wide as its word. */
    private var shareWidth = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val whole = MeasureSpec.getSize(widthMeasureSpec)
        shareWidth = 0
        if (shares && row.childCount > 0 && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            val wide = whole >= dp(SHARE_FROM_DP)
            val part = if (wide) (whole * SHARE_WIDE).roundToInt() else whole - 2 * dp(SHARE_SIDE_DP).roundToInt()
            val side = (whole - part) / 2
            if (paddingStart != side || paddingEnd != side) setPaddingRelative(side, 0, side, 0)
            shareWidth = part / row.childCount
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** The open tab tapped again. */
    var onReselect: ((Int) -> Unit)? = null

    init {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        setFadingEdgeLength(min(dp(FADE_DP).roundToInt(), w / 2))
    }

    val tabCount: Int get() = row.childCount

    // The words run on through the padding at either side, so they fade out at the row's own edges, not at the padding's.
    override fun isPaddingOffsetRequired() = true
    override fun getLeftPaddingOffset() = -paddingLeft
    override fun getRightPaddingOffset() = paddingRight

    /** How wide the row is with every tab in it. */
    val contentWidth: Int get() = row.measuredWidth

    /** Tab [index]'s view (it takes the taps and carries the tab's accessibility). */
    fun tabAt(index: Int): View? = row.getChildAt(index)

    /** The pill's colour. */
    @VisibleForTesting internal val pillColor: Int get() = row.pillColor

    /** Where the pill is drawn, in the row's own coordinates. */
    @VisibleForTesting internal val pillBounds: RectF get() = RectF(row.pill)

    /** Whether the word of the tab at [position] is written semi-bold. */
    @VisibleForTesting internal fun isSemiBold(position: Int): Boolean = (row.getChildAt(position) as Tab).let { it.brush === it.paint }

    @VisibleForTesting internal fun labelAt(index: Int): TextView? = row.getChildAt(index) as? TextView

    /** Taps on the tabs on or off (selection mode); off, every word is grey. */
    fun setTabsEnabled(enabled: Boolean) {
        isEnabled = enabled
        row.letGo()
        for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = enabled
    }

    /** Shows one tab per page of [pager], labelled by [label], and follows the pager from now on. */
    fun setupWithPager(pager: ViewPager2, label: (Int) -> CharSequence) {
        this.pager = pager
        labelOf = label
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                if (!jumping) showAt(position, positionOffset)
            }

            override fun onPageSelected(position: Int) = markSelected(position)

            override fun onPageScrollStateChanged(state: Int) {
                when (state) {
                    // A finger on the pages takes over from a tap's crossing.
                    ViewPager2.SCROLL_STATE_DRAGGING -> if (jumping) endJump()
                    ViewPager2.SCROLL_STATE_IDLE -> {
                        if (jumping && jump?.isRunning != true) endJump()
                        row.rest()
                    }
                }
            }
        })
        val adapter = pager.adapter
        if (adapter != null && adapter !== observed) {
            observed?.unregisterAdapterDataObserver(adapterObserver)
            observed = adapter
            adapter.registerAdapterDataObserver(adapterObserver)
        }
        populate()
    }

    private var onPick: ((Int) -> Unit)? = null

    /** Tabs of their own, with no pager: [labels] with [chosen] open; a tap on another slides the pill there and tells [onPick]. */
    fun setTabs(labels: List<CharSequence>, chosen: Int, onPick: (Int) -> Unit) {
        this.onPick = onPick
        cancelJump()
        row.letGo()
        row.removeAllViews()
        labels.forEach { row.addView(newTab(it)) }
        weights = FloatArray(labels.size).also { if (chosen in it.indices) it[chosen] = 1f }
        selected = -1
        markSelected(chosen)
        requestLayout()
    }

    /** Opens tab [index] of [setTabs]: the pill slides there. */
    fun choose(index: Int) {
        if (index == selected || index !in weights.indices) return
        markSelected(index)
        if (isShown && isLaidOut && ValueAnimator.areAnimatorsEnabled()) startJump(index) else showAt(index, 0f)
    }

    /** The open tab. */
    val chosen: Int get() = selected

    private val adapterObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = populate()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) = populate()
        override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) = populate()
        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) = populate()
        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = populate()
        override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) = populate()
    }

    private fun populate() {
        val pager = pager ?: return
        cancelJump()
        row.letGo()
        val count = pager.adapter?.itemCount ?: 0
        row.removeAllViews()
        for (i in 0 until count) row.addView(newTab(labelOf(i)))
        val current = pager.currentItem.coerceIn(0, max(count - 1, 0))
        weights = FloatArray(count).also { if (count > 0) it[current] = 1f }
        selected = -1
        if (count > 0) markSelected(current)
        requestLayout()
    }

    private fun newTab(text: CharSequence): TextView = Tab(context).apply {
        this.text = text
        isEnabled = this@TabPillStrip.isEnabled
        setOnClickListener { tapped(row.indexOfChild(this)) }
    }

    private fun tapped(index: Int) {
        if (index < 0 || !isEnabled) return
        val pager = pager ?: return pick(index)
        if (index == pager.currentItem && !jumping) {
            showAt(index, 0f)
            onReselect?.invoke(index)
            return
        }
        // Further than the next tab ViewPager2 jumps most of the way and scrolls the rest, so the pill crosses over on its own.
        if (abs(index - pager.currentItem) > 1) startJump(index)
        pager.setCurrentItem(index, true)
    }

    private fun pick(index: Int) {
        if (index == selected) {
            onReselect?.invoke(index)
            return
        }
        choose(index)
        onPick?.invoke(index)
    }

    private fun startJump(to: Int) {
        cancelJump()
        val from = weights.copyOf()
        jumping = true
        jump = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = JUMP_MS
            interpolator = ONE_UI_EASE
            addUpdateListener {
                val t = it.animatedValue as Float
                applyWeights(FloatArray(from.size) { i -> from[i] * (1f - t) + (if (i == to) t else 0f) })
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || jump !== animation) return
                    // The pager may still be scrolling: its callbacks are left out until it rests.
                    if (pager == null || pager?.scrollState == ViewPager2.SCROLL_STATE_IDLE) endJump()
                }
            })
            start()
        }
    }

    private fun cancelJump() {
        val running = jump
        jump = null
        jumping = false
        running?.cancel()
    }

    private fun endJump() {
        cancelJump()
        showAt(pager?.currentItem ?: selected.coerceAtLeast(0), 0f)
        row.rest()
    }

    /** Whether the pill is on its way to another word. */
    private val moving: Boolean get() = jumping || pager.let { it != null && it.scrollState != ViewPager2.SCROLL_STATE_IDLE }

    /** The pager is at [position] plus [offset] of the way to the next page. */
    @VisibleForTesting
    internal fun showAt(position: Int, offset: Float) {
        val count = weights.size
        if (count == 0) return
        val at = (position + offset).coerceIn(0f, (count - 1).toFloat())
        applyWeights(FloatArray(count) { i -> (1f - abs(at - i)).coerceIn(0f, 1f) })
    }

    private fun applyWeights(w: FloatArray) {
        if (w.size != row.childCount) return
        weights = w
        row.place()
        follow()
    }

    private fun markSelected(index: Int) {
        if (index == selected) return
        selected = index
        for (i in 0 until row.childCount) row.getChildAt(i).isSelected = i == index
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        row.place()
        follow()
    }

    override fun onDetachedFromWindow() {
        cancelJump()
        super.onDetachedFromWindow()
    }

    /** Scrolls the row so the pill is in the middle, as far as the row goes. */
    private fun follow() {
        if (row.childCount == 0 || width == 0) return
        val visible = width - paddingLeft - paddingRight
        val x = (row.left + row.pill.centerX() - paddingLeft - visible / 2f).roundToInt()
        if (x != scrollX) scrollTo(x, 0) // HorizontalScrollView keeps it within the row
    }

    /** The tabs side by side, with the pill drawn under them. */
    private inner class Row(context: Context) : ViewGroup(context) {
        val pill = RectF()
        val pillColor = context.getColor(R.color.tab_pill)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shape = RectF()

        /** The word under the finger, or tapped and not yet the open one; -1: none. */
        private var pressed = -1
        private var held = false
        private var depth = 1f
        private var tint = 0f
        private var shrinking: ValueAnimator? = null
        private var tinting: ValueAnimator? = null

        init {
            setWillNotDraw(false)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            var width = 0
            var height = dp(PILL_DP).roundToInt()
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) height = max(height, MeasureSpec.getSize(heightMeasureSpec))
            for (i in 0 until childCount) {
                val tab = getChildAt(i)
                tab.measure(free, free)
                height = max(height, tab.measuredHeight)
            }
            val widest = (0 until childCount).maxOfOrNull { getChildAt(it).measuredWidth } ?: 0
            val share = shareWidth.takeIf { it >= widest } ?: 0
            for (i in 0 until childCount) {
                val tab = getChildAt(i)
                tab.measure(MeasureSpec.makeMeasureSpec(if (share > 0) share else tab.measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
                width += tab.measuredWidth
            }
            setMeasuredDimension(width, height)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            var x = if (rtl) width else 0
            for (i in 0 until childCount) {
                val tab = getChildAt(i)
                if (rtl) x -= tab.measuredWidth
                tab.layout(x, 0, x + tab.measuredWidth, height)
                if (!rtl) x += tab.measuredWidth
            }
        }

        /** The pill and the words' looks, from how open each tab is. */
        fun place() {
            var left = 0f
            var right = 0f
            for (i in 0 until childCount) {
                val tab = getChildAt(i) as Tab
                val w = weights.getOrElse(i) { 0f }
                left += w * tab.left
                right += w * tab.right
                tab.show(w)
            }
            val over = (height - min(height.toFloat(), dp(PILL_DP))) / 2
            pill.set(left, over, right, height - over)
            invalidate()
        }

        /** The finger is on [tab]: its pill comes in, giving way as it does. On the open word it is the row's own pill that gives way. */
        fun press(tab: View) {
            val index = indexOfChild(tab)
            pressed = index
            held = true
            depth = 1f
            tint = if (weights.getOrElse(index) { 0f } >= 1f) 1f else 0f
            shrink(PRESSED_SCALE, PRESS_MS)
            tinting?.cancel()
            if (tint < 1f) tinting = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = PRESS_IN_MS
                interpolator = LinearInterpolator()
                addUpdateListener {
                    tint = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        /** The finger left the word, on it ([tapped]) or not: the pill grows back, and one that is not the open word's goes at once unless it was tapped. */
        fun release(tapped: Boolean) {
            if (!held) return
            held = false
            if (!tapped && weights.getOrElse(pressed) { 0f } < 1f) return letGo()
            shrink(1f, RELEASE_MS)
        }

        /** The row's own pill has come to rest: a tapped word's pill has done its part. */
        fun rest() {
            if (!held && shrinking?.isRunning != true && !moving) letGo()
        }

        fun letGo() {
            if (pressed < 0) return
            pressed = -1
            held = false
            shrinking?.cancel()
            tinting?.cancel()
            depth = 1f
            tint = 0f
            invalidate()
        }

        private fun shrink(to: Float, ms: Long) {
            shrinking?.cancel()
            shrinking = ValueAnimator.ofFloat(depth, to).apply {
                duration = ms
                interpolator = PRESS_EASE
                addUpdateListener {
                    depth = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        // The click comes after the finger has left: the row may start to move only now.
                        if (shrinking === animation && !held) post(::rest)
                    }
                })
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (childCount == 0) return
            val under = pressed.takeIf { it in 0 until childCount }
            val own = under == null || weights.getOrElse(under) { 0f } >= 1f
            drawPill(canvas, pill.left, pill.right, if (own) depth else 1f, 1f)
            if (!own) getChildAt(under!!).let { drawPill(canvas, it.left.toFloat(), it.right.toFloat(), depth, tint) }
        }

        private fun drawPill(canvas: Canvas, left: Float, right: Float, scale: Float, alpha: Float) {
            shape.set(left, pill.top, right, pill.bottom)
            shape.inset(shape.width() * (1f - scale) / 2, shape.height() * (1f - scale) / 2)
            paint.color = pillColor
            paint.alpha = (255 * alpha).roundToInt()
            val r = shape.height() / 2
            canvas.drawRoundRect(shape, r, r, paint)
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(1, childCount, false, AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE)
        }
    }

    /** One tab: its word. The open one's is semi-bold, and every word has the room it needs then, so nothing moves as it changes. */
    private inner class Tab(context: Context) : TextView(context) {
        private var shown = -1f
        private val plain = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = OneUiFont.of(OneUiFont.REGULAR) }

        /** What the word is written with now. */
        val brush: TextPaint get() = if (shown >= 0.5f) paint else plain

        init {
            typeface = OneUiFont.of(OneUiFont.SEMI_BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
            maxLines = 1
            isSingleLine = true
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            val side = dp(SIDE_DP).roundToInt()
            setPadding(side, 0, side, 0)
            minWidth = dp(MIN_DP).roundToInt()
            background = focusFill()
            setTextColor(secondaryColor)
        }

        /** The finger has the pill to answer it: this shows for the keyboard and the pointer only, as high as the pill. */
        private fun focusFill(): RippleDrawable {
            val highlight = ThemeColors.attr(context, androidx.appcompat.R.attr.colorControlHighlight)
            val colours = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(Color.TRANSPARENT, highlight))
            return RippleDrawable(colours, null, ThemeColors.roundedRect(context, Color.BLACK, PILL_DP))
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val over = ((h - dp(PILL_DP)) / 2).roundToInt().coerceAtLeast(0)
            (background as? RippleDrawable)?.setLayerInset(0, 0, over, 0, over)
            super.onSizeChanged(w, h, oldw, oldh)
        }

        // The look only: the click stays the view's own.
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (isEnabled) when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> row.press(this)
                MotionEvent.ACTION_MOVE -> if (!holds(event)) row.release(tapped = false)
                MotionEvent.ACTION_UP -> row.release(tapped = holds(event))
                MotionEvent.ACTION_CANCEL -> row.release(tapped = false)
            }
            return super.onTouchEvent(event)
        }

        private fun holds(event: MotionEvent) = event.x >= 0 && event.x < width && event.y >= 0 && event.y < height

        override fun setEnabled(enabled: Boolean) {
            super.setEnabled(enabled)
            recolour()
        }

        fun show(w: Float) {
            if (w == shown) return
            shown = w
            recolour()
        }

        private fun recolour() {
            val w = shown.coerceIn(0f, 1f)
            setTextColor(if (isEnabled) argb.evaluate(w, secondaryColor, primaryColor) as Int else disabledColor)
        }

        override fun onDraw(canvas: Canvas) {
            val brush = brush
            brush.textSize = textSize
            brush.color = currentTextColor
            // A single line stands far into the view's own scrolling: back to what shows of it.
            canvas.withTranslation(scrollX.toFloat(), scrollY.toFloat()) {
                drawText(text, 0, text.length, (width - brush.measureText(text, 0, text.length)) / 2, baseline.toFloat(), brush)
            }
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            // Read as a tab ("Tab, 3 of 7"), as Material's tab row does.
            info.className = "android.app.ActionBar\$Tab"
            info.collectionItemInfo = AccessibilityNodeInfo.CollectionItemInfo.obtain(0, 1, row.indexOfChild(this), 1, false, isSelected)
            if (isSelected) {
                info.isClickable = false
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
            }
        }
    }

    private fun dp(v: Float) = ThemeColors.dp(context, v)

    companion object {
        const val TEXT_SP = 15f

        /** The pill's height; the space either side of a word; the narrowest tab. */
        const val PILL_DP = 40f
        const val SIDE_DP = 15f
        const val MIN_DP = 48f


        /** How far in from each side the words fade out, when the row goes on past that side (no more than half the row). */
        const val FADE_DP = 52f

        /** A word pressed: its pill comes in and shrinks to this, and grows back once let go. */
        const val PRESSED_SCALE = 0.95f
        /** Tabs that share their row: this far from its sides, and on a screen this wide this much of it. */
        private const val SHARE_SIDE_DP = 9f
        private const val SHARE_FROM_DP = 480f
        private const val SHARE_WIDE = 0.75f

        const val PRESS_IN_MS = 100L
        const val PRESS_MS = 250L
        const val RELEASE_MS = 350L
        private val PRESS_EASE = PathInterpolator(0.22f, 0.25f, 0f, 1f)
        const val JUMP_MS = 300L

        /** One UI's "sine in-out 80" curve. */
        private val ONE_UI_EASE = PathInterpolator(0.33f, 0f, 0.2f, 1f)
    }
}
