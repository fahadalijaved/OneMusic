package com.fahadali.onemusic.ui.common

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.TouchDelegate
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import com.fahadali.onemusic.R
import kotlin.math.roundToInt

/**
 * A choice among a few as a small capsule, One UI 9.5's chip: filled with the accent while it is the one ([mark]), otherwise grey, or an outline as a
 * streaming page's are ([outline]). The capsule is 32dp high in the middle of whatever height the chip has: the rest takes the finger.
 */
object Chips {

    fun make(context: Context, label: CharSequence, onTap: (View) -> Unit): TextView = TextView(context).apply {
        TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_Chip)
        text = label
        gravity = Gravity.CENTER
        maxLines = 1
        val pad = resources.getDimensionPixelSize(R.dimen.online_chip_padding)
        setPaddingRelative(pad, 0, pad, 0)
        foreground = press(context)
        isClickable = true
        isFocusable = true
        setOnClickListener(onTap)
        asButton(this)
        mark(this, false)
    }

    /** [chip] shares its row evenly with others: words that would not fit are written smaller. */
    fun share(chip: TextView) {
        val side = ThemeColors.dp(chip.context, SHARED_SIDE_DP).roundToInt()
        chip.setPaddingRelative(side, 0, side, 0)
        val most = chip.textSize.roundToInt()
        chip.setAutoSizeTextTypeUniformWithConfiguration((most / 2).coerceAtLeast(1), most, 1, TypedValue.COMPLEX_UNIT_PX)
    }

    /** Text that is tapped is a button to TalkBack. */
    fun asButton(view: View) = ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    })

    /** Taps over [chip] and under it, as far as its [row] goes, are the chip's: the capsule itself is lower than a finger wants. */
    fun reachAcross(row: View, chip: View) = row.doOnLayout {
        fun reach() {
            row.touchDelegate = if (chip.isVisible) TouchDelegate(Rect(chip.left, 0, chip.right, row.height), chip) else null
        }
        reach()
        chip.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reach() }
    }

    /** [chip] is the one [chosen], or is not. [outlined]: those that are not have an outline alone. */
    fun mark(chip: TextView, chosen: Boolean, outlined: Boolean = false) {
        val context = chip.context
        val accent = ThemeColors.attr(context, androidx.appcompat.R.attr.colorPrimary)
        chip.isSelected = chosen
        chip.background = when {
            chosen -> capsule(context, ThemeColors.roundedRect(context, accent, RADIUS_DP))
            outlined -> ring(context)
            else -> capsule(context, ThemeColors.roundedRect(context, context.getColor(R.color.chip_fill), RADIUS_DP))
        }
        chip.setTextColor(
            when {
                !chosen -> context.getColor(if (outlined) R.color.page_text_artist else R.color.chip_text)
                ColorUtils.calculateContrast(Color.WHITE, accent or OPAQUE) >= READABLE -> Color.WHITE
                else -> Color.BLACK
            },
        )
    }

    /** Makes [view] an outlined capsule that leads somewhere, with its press. */
    fun outline(view: View) {
        view.background = ring(view.context)
        view.foreground = press(view.context)
        view.isClickable = true
        view.isFocusable = true
        asButton(view)
    }

    private fun ring(context: Context) = capsule(context, ThemeColors.roundedRect(context, Color.TRANSPARENT, RADIUS_DP).apply {
        setStroke(ThemeColors.dp(context, 1f).roundToInt(), context.getColor(R.color.chip_outline))
    })

    private fun press(context: Context) = ThemeColors.roundedRipple(context, RADIUS_DP).also { middle(context, it) }

    private fun capsule(context: Context, shape: Drawable) = LayerDrawable(arrayOf(shape)).also { middle(context, it) }

    /** As high as a capsule is, in the middle of the chip. */
    private fun middle(context: Context, drawn: LayerDrawable) {
        drawn.setLayerHeight(0, context.resources.getDimensionPixelSize(R.dimen.chip_height))
        drawn.setLayerGravity(0, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
    }

    private const val OPAQUE = 0xFF000000.toInt()
    private const val RADIUS_DP = 16f
    private const val SHARED_SIDE_DP = 4f
    private const val READABLE = 3.0
}
