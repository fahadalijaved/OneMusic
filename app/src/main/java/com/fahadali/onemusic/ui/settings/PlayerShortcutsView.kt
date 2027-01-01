package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.player.now.OutputIndicator
import com.fahadali.onemusic.ui.player.now.PlayerAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

class PlayerShortcutsView(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {
    private fun dp(value: Float) = ThemeColors.dp(context, value).roundToInt()

    private val tint = ColorStateList.valueOf(ThemeColors.textPrimary(context))
    private val secondary = ColorStateList.valueOf(ThemeColors.textSecondary(context))
    private var output: OutputIndicator? = null
    private var observing: Job? = null
    private val settings = context.graph.settings
    private val buttons = PlayerAction.buttons(settings).toMutableList()

    init {
        val ripple = ColorStateList.valueOf(context.getColor(R.color.list_button_press))
        val fill = ThemeColors.inset(context)
        repeat(PlayerAction.LIMIT) { index ->
            val button = ImageButton(context).apply {
                // A 40dp circle inside a 48dp touch target. Only the circle follows the finger.
                background = InsetDrawable(RippleDrawable(ripple, ThemeColors.roundedRect(context, fill, 20f), null), dp(4f))
                outlineProvider = null
                val inset = dp(11f)
                setPadding(inset, inset, inset, inset)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setOnClickListener { choose(index) }
            }
            addView(button, LayoutParams(dp(48f), dp(48f)))
        }
        render()
    }

    private val slots get() = minOf(buttons.size + 1, PlayerAction.LIMIT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val size = minOf(dp(48f), width / slots)
        val exact = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
        for (i in 0 until slots) getChildAt(i).measure(exact, exact)
        setMeasuredDimension(width, resolveSize(dp(80f), heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val size = getChildAt(0).measuredWidth
        val inset = minOf(dp(16f), (width - size * slots) / 2)
        val step = (width - 2 * inset - size).toFloat() / (slots - 1)
        val y = (height - size) / 2
        for (i in 0 until slots) {
            val slot = if (layoutDirection == LAYOUT_DIRECTION_RTL) slots - i - 1 else i
            val x = inset + (slot * step).roundToInt()
            getChildAt(i).layout(x, y, x + size, y + size)
        }
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var source = -1
    private var destination = -1

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                source = buttons.indices.firstOrNull { downX >= getChildAt(it).left && downX < getChildAt(it).right } ?: -1
            }
            MotionEvent.ACTION_MOVE -> if (source >= 0 && buttons.size > 1) {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (dy > slop && dy >= dx) source = -1
                else if (dx > slop) {
                    parent.requestDisallowInterceptTouchEvent(true)
                    destination = source
                    val active = getChildAt(source)
                    active.animate().cancel()
                    active.translationZ = 1f
                    move(event.x)
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (destination < 0) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> move(event.x)
            MotionEvent.ACTION_UP -> {
                move(event.x)
                finishDrag(commit = true)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> finishDrag(commit = false)
        }
        return true
    }

    private fun center(index: Int) = getChildAt(index).run { (left + right) / 2f }

    // Keep the original views under the pointer until release. Neighbours make room at each midpoint.
    private fun move(x: Float) {
        val first = center(0)
        val last = center(buttons.lastIndex)
        val at = (center(source) + x - downX).coerceIn(minOf(first, last), maxOf(first, last))
        val active = getChildAt(source)
        active.translationX = at - center(source)
        val next = buttons.indices.minBy { abs(center(it) - at) }
        if (destination == next) return
        destination = next
        active.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        for (i in buttons.indices) {
            if (i == source) continue
            val slot = when {
                i > source && i <= destination -> i - 1
                i < source && i >= destination -> i + 1
                else -> i
            }
            getChildAt(i).animate().translationX(center(slot) - center(i)).setDuration(100).start()
        }
    }

    private fun finishDrag(commit: Boolean) {
        val positions = buttons.indices.map { center(it) + getChildAt(it).translationX }.toMutableList()
        val landing = if (commit) destination else source
        if (commit && source != destination) {
            buttons.add(destination, buttons.removeAt(source))
            positions.add(destination, positions.removeAt(source))
            settings[Keys.PLAYER_SHORTCUTS] = buttons.map { it.key }
            render()
        }
        for (i in buttons.indices) {
            val view = getChildAt(i)
            view.animate().cancel()
            view.translationZ = if (i == landing) 1f else 0f
            view.translationX = positions[i] - center(i)
            view.animate().translationX(0f).setDuration(120).withEndAction { view.translationZ = 0f }.start()
        }
        parent?.requestDisallowInterceptTouchEvent(false)
        source = -1
        destination = -1
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val owner = findViewTreeLifecycleOwner() ?: return
        observing = owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                context.followPlayerOutput { current ->
                    output = current
                    val index = buttons.indexOf(PlayerAction.OUTPUT)
                    if (index >= 0) current.show(getChildAt(index) as ImageButton)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        observing?.cancel()
        if (destination >= 0) finishDrag(commit = false)
        super.onDetachedFromWindow()
    }

    private fun render() {
        repeat(childCount) { index ->
            val button = getChildAt(index) as ImageButton
            val action = buttons.getOrNull(index)
            button.isVisible = index <= buttons.size
            button.imageTintList = if (action == null) secondary else tint
            button.setImageResource(action?.icon ?: R.drawable.ic_player_add_button)
            button.contentDescription = context.getString(action?.title ?: R.string.player_add_button)
            if (action == PlayerAction.OUTPUT) output?.show(button)
        }
    }

    private fun choose(index: Int) {
        val current = buttons.getOrNull(index)
        val choices = PlayerAction.entries.filter { current != null || it !in buttons }
        val labels = choices.map { context.getString(it.title) }.toMutableList()
        if (current != null && buttons.size > 1) labels.add(context.getString(R.string.player_move_menu))
        OneDialog(context)
            .setTitle(current?.title ?: R.string.player_add_button)
            .setSingleChoiceItems(labels.toTypedArray(), current?.let(choices::indexOf) ?: -1) { dialog, which ->
                change(index, choices.getOrNull(which))
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun change(index: Int, action: PlayerAction?) {
        val previous = buttons.getOrNull(index)
        when {
            action == null -> if (buttons.size > 1) buttons.removeAt(index)
            previous == null -> buttons.add(action)
            else -> {
                val other = buttons.indexOf(action)
                if (other >= 0) buttons[other] = previous
                buttons[index] = action
            }
        }
        // A displaced button returns to the menu even if that action was originally hidden.
        settings[Keys.PLAYER_MENU_HIDDEN] = settings[Keys.PLAYER_MENU_HIDDEN].filterNot { it == previous?.key || it == action?.key }
        settings[Keys.PLAYER_SHORTCUTS] = buttons.map { it.key }
        if (action == PlayerAction.FAVOURITE) settings[Keys.PLAYER_FAVOURITE] = true
        render()
    }
}
