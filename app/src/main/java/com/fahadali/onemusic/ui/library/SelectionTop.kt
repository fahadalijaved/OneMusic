package com.fahadali.onemusic.ui.library

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import androidx.core.view.doOnPreDraw
import androidx.core.view.updateLayoutParams
import androidx.core.widget.TextViewCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.BAR_DAMPING
import com.fahadali.onemusic.ui.common.BAR_STIFFNESS
import com.fahadali.onemusic.ui.common.Fade
import com.fahadali.onemusic.ui.common.FloatingGlass
import com.fahadali.onemusic.ui.common.GlassPlate
import com.fahadali.onemusic.ui.common.PillShadow
import com.fahadali.onemusic.ui.player.motion.Ease
import com.google.android.material.appbar.CollapsingToolbarLayout
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.design.R as DesignR
import kotlin.math.roundToInt

/**
 * The top of a page that selects, as One UI 9.5 has it: with the page at its top, the All check box and "3 selected" on the plain page;
 * once something is under them ([away]), a pill of glass at the start with the check box and the number alone. The one is gone in
 * [OUT_MS] and the other there in [IN_MS].
 *
 * The first is the library's own bar for selecting, with its parts where 9.5 has them; the pill lies in the page's frame, over that bar.
 * [SelectionBar] starts and ends it. Who knows whether the page has scrolled says so: the bar of an opened page
 * ([com.fahadali.onemusic.ui.detail.FloatingPageBar]) or the main screen.
 */
class SelectionTop(private val frame: ToolbarLayout) {

    private val context: Context = frame.context
    private val stage = frame.appBarLayout.parent as CoordinatorLayout
    private val pill = Pill(context)

    /** The parts of the library's bar, once it has made it. */
    private var full: View? = null
    private var on = false

    /** Where on the screen the pill grows out of as the selecting begins on a page that has scrolled: the main screen's tabs in their own pill. */
    var from: (() -> Rect?)? = null

    /** The page has left its top. */
    var away = false
        set(value) {
            if (field == value) return
            field = value
            if (on) stand(animate = true)
        }

    /** Whether the pill stands for the bar (for tests). */
    val pilled: Boolean get() = on && away

    /** Keeps the pill showing what is behind it now. */
    val glass: FloatingGlass get() = pill.glass

    init {
        frame.setTag(R.id.selection_top, this)
        stage.clipChildren = false
        pill.translationZ = OVER_BAR
        pill.visibility = View.INVISIBLE
        val res = context.resources
        val bar = res.getDimensionPixelSize(R.dimen.header_title_row)
        val air = res.getDimensionPixelSize(R.dimen.header_title_top)
        val high = res.getDimensionPixelSize(R.dimen.header_bar_height)
        stage.addView(pill, CoordinatorLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, high).apply {
            marginStart = res.getDimensionPixelSize(R.dimen.header_side)
            topMargin = air + (bar - air - high) / 2
        })
        pill.setOnClickListener { frame.findViewById<View>(DesignR.id.toolbarlayout_selectall)?.performClick() }
        frame.findViewTreeLifecycleOwner()?.lifecycle?.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = glass.wake()
            override fun onResume(owner: LifecycleOwner) = glass.wake()
        })
    }

    /** The library's bar for selecting has come up. */
    fun start() {
        on = true
        arrange()
        val tabs = if (away) from?.invoke() else null
        stand(animate = false)
        if (tabs != null) pill.growFrom(tabs)
    }

    fun end() {
        on = false
        // The library lets the page's own name jump in from the side; it is simply there.
        frame.toolbar.children.filterIsInstance<TextView>().forEach {
            it.animate().cancel()
            it.translationX = 0f
            it.alpha = 1f
        }
        full?.settle(true, animate = false)
        pill.stand(false, animate = false)
    }

    /** [count] picked; [all] of them, or not; [enabled]: there is something to pick. */
    fun show(count: Int, enabled: Boolean, all: Boolean) = pill.show(count, enabled, all)

    private fun stand(animate: Boolean) {
        full?.settle(!away, animate)
        pill.stand(away, animate)
    }

    /** The library's bar on the plain page, its check box and words where One UI 9.5 has them. */
    private fun arrange() {
        val bar = frame.appBarLayout
        bar.setBackgroundColor(Color.TRANSPARENT)
        bar.children.filterIsInstance<CollapsingToolbarLayout>().forEach {
            it.setBackgroundColor(Color.TRANSPARENT)
            it.setContentScrimColor(Color.TRANSPARENT)
            it.setStatusBarScrimColor(Color.TRANSPARENT)
        }
        val toolbar = bar.findViewById<Toolbar>(DesignR.id.toolbarlayout_action_mode_toolbar) ?: return
        toolbar.background = null
        val all = toolbar.findViewById<View>(DesignR.id.toolbarlayout_selectall) ?: return
        val title = toolbar.findViewById<TextView>(DesignR.id.toolbar_layout_action_mode_title) ?: return
        val row = all.parent as? LinearLayout ?: return
        // It comes in with a bounce of the library's; here it is simply there.
        for (part in listOf(title, all.findViewById<View>(DesignR.id.toolbarlayout_selectall_checkbox))) {
            part?.animate()?.cancel()
            part?.translationX = 0f
            part?.scaleX = 1f
            part?.scaleY = 1f
            part?.alpha = 1f
        }
        if (full === row) return
        full = row
        val res = context.resources
        // The check box in the middle of a column that begins at the screen's edge: a wide thing to tap, the box where it belongs.
        val column = 2 * res.getDimensionPixelSize(R.dimen.selection_check_start) + res.getDimensionPixelSize(R.dimen.selection_check)
        row.setPaddingRelative(0, 0, 0, 0)
        all.updateLayoutParams { width = column }
        TextViewCompat.setTextAppearance(title, R.style.TextAppearance_OneMusic_SelectionTitle)
        title.isAllCaps = false
        title.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = res.getDimensionPixelSize(R.dimen.selection_title_start) - column }
    }

    /** The glass, and on it the check box and the number. */
    private class Pill(context: Context) : ViewGroup(context) {
        private val plate = GlassPlate(context)
        private val words: View = LayoutInflater.from(context).inflate(R.layout.view_selection_pill, this, false)
        private val check: CheckBox = words.findViewById(R.id.selection_pill_check)
        private val count: TextView = words.findViewById(R.id.selection_pill_count)
        val glass = FloatingGlass(this, GlassPlate.Together(listOf(plate)))
        private val glassy = Fade(on = false, inMs = Fade.GLASS_MS, outMs = Fade.GLASS_MS, drawn = ::showGlass)

        init {
            plate.clear = true
            setWillNotDraw(false)
            words.settle(false, animate = false)
            addView(plate)
            addView(words)
            clipChildren = false
            isFocusable = true
            ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = CheckBox::class.java.name
                    info.isCheckable = true
                    info.isChecked = check.isChecked
                }
            })
        }

        fun show(picked: Int, enabled: Boolean, all: Boolean) {
            val text = picked.toString()
            if (count.text.toString() != text) count.text = text
            check.isChecked = all
            isEnabled = enabled
            contentDescription = context.getString(DesignR.string.oui_des_action_mode_n_selected, picked) + ", " +
                context.getString(DesignR.string.oui_des_action_mode_all_checkbox)
        }

        fun stand(on: Boolean, animate: Boolean) {
            isClickable = on
            words.settle(on, animate)
            if (animate) glassy.to(on) else glassy.set(on)
        }

        // Out of the tabs' pill, as One UI 9.5 has it: the glass draws in on a spring, pressed a little first, and what was on it is gone at once.

        private var tabs: Rect? = null
        private var own = 1f
        private var drawing: SpringAnimation? = null

        fun growFrom(place: Rect) {
            if (!ValueAnimator.areAnimatorsEnabled() || !isLaidOut && !isLayoutRequested) return
            doOnPreDraw {
                val here = IntArray(2).also(::getLocationOnScreen)
                tabs = Rect(place).apply { offset(-here[0], -here[1]) }
                own = 0f
                pose()
                words.animate().cancel()
                words.alpha = 0f
                words.animate().alpha(1f).setStartDelay(WORDS_AFTER_MS).setDuration(WORDS_MS).setInterpolator(Ease.QUICK)
                    .withEndAction { words.animate().startDelay = 0 }.start()
                for (way in arrayOf(DynamicAnimation.SCALE_X, DynamicAnimation.SCALE_Y)) SpringAnimation(plate, way, 1f).apply {
                    setStartValue(PRESSED)
                    spring = SpringForce(1f).setStiffness(OUT_STIFFNESS).setDampingRatio(1f)
                    start()
                }
                drawing?.cancel()
                drawing = SpringAnimation(FloatValueHolder(0f)).apply {
                    spring = SpringForce(1f).setStiffness(BAR_STIFFNESS).setDampingRatio(BAR_DAMPING)
                    minimumVisibleChange = SMALLEST
                    addUpdateListener { _, value, _ ->
                        own = value
                        pose()
                    }
                    addEndListener { _, _, _, _ ->
                        tabs = null
                        plate.layout(0, 0, width, height)
                    }
                    start()
                }
            }
        }

        private fun pose() {
            val from = tabs ?: return
            fun between(a: Int, b: Int) = (a + (b - a) * own).roundToInt()
            plate.layout(between(from.left, 0), between(from.top, 0), between(from.right, width), between(from.bottom, height))
            invalidate()
        }

        private val shadow = PillShadow(context)

        override fun onDraw(canvas: Canvas) = shadow.draw(canvas, plate)

        private fun showGlass() {
            plate.show(glassy.amount)
            invalidate()
            visibility = if (glassy.amount > 0f) VISIBLE else INVISIBLE
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val high = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec), MeasureSpec.EXACTLY)
            words.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), high)
            plate.measure(MeasureSpec.makeMeasureSpec(words.measuredWidth, MeasureSpec.EXACTLY), high)
            setMeasuredDimension(words.measuredWidth, MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            plate.layout(0, 0, r - l, b - t)
            words.layout(0, 0, r - l, b - t)
            pose()
        }
    }

    companion object {
        /** The bar and the pill as they stand in for each other. */
        const val OUT_MS = 50L
        const val IN_MS = 150L

        /** The pill growing out of the tabs' pill: pressed to this at first, and its words come after so long. */
        private const val PRESSED = 0.88f
        private const val OUT_STIFFNESS = 420f
        private const val SMALLEST = 0.002f
        private const val WORDS_AFTER_MS = 50L
        private const val WORDS_MS = 100L

        /** Over the glass and the bar of an opened page. */
        private const val OVER_BAR = 3f

        /** What stands at the top of [frame]'s page while it selects; null: that page never does. */
        fun of(frame: ToolbarLayout): SelectionTop? = frame.getTag(R.id.selection_top) as? SelectionTop

        private fun View.settle(on: Boolean, animate: Boolean) {
            animate().cancel()
            if (!animate || !isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
                alpha = if (on) 1f else 0f
                visibility = if (on) View.VISIBLE else View.INVISIBLE
                return
            }
            if (on) {
                visibility = View.VISIBLE
                animate().alpha(1f).setDuration(IN_MS).withEndAction(null).start()
            } else animate().alpha(0f).setDuration(OUT_MS).withEndAction { visibility = View.INVISIBLE }.start()
        }
    }
}
