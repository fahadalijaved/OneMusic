package com.fahadali.onemusic.ui.shelf

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.R as OuiR

/**
 * The heading of a shelf of cards as One UI 9.5's streaming pages have it: its title in the text colour, 24dp in from the screen's edge.
 * Where there is a page with all of the shelf an arrow stands at the end, and the whole line is the button that opens it. The heading has
 * room over it, but at a page's top.
 *
 * [listSide]: the side padding of the list it is in, which its own distances count in. [beside]: something of its own right after the title
 * (the charts' country).
 */
@SuppressLint("ViewConstructor")
class ShelfTitleView(context: Context, listSide: Int = 0, beside: View? = null) : LinearLayout(context) {

    private val title = TextView(context)
    private val arrow = ImageView(context)

    /** The line was tapped (only while there is more). */
    var onMore: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val side = size(R.dimen.shelf_title_side)
        layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, size(R.dimen.shelf_title_height)).apply {
            marginStart = side - listSide
            marginEnd = side - listSide
        }
        setPaddingRelative(side, size(R.dimen.shelf_title_over), side, 0)
        TextViewCompat.setTextAppearance(title, R.style.TextAppearance_OneMusic_ShelfTitle)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.includeFontPadding = false
        title.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        if (beside == null) {
            addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        } else {
            addView(title, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(beside)
            addView(Space(context), LayoutParams(0, 0, 1f))
        }
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        arrow.setImageResource(if (rtl) OuiR.drawable.ic_oui_keyboard_arrow_left else OuiR.drawable.ic_oui_keyboard_arrow_right)
        arrow.imageTintList = ColorStateList.valueOf(context.getColor(R.color.list_text))
        arrow.scaleType = ImageView.ScaleType.FIT_CENTER
        arrow.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val glyph = size(R.dimen.shelf_title_arrow)
        addView(arrow, LayoutParams(glyph, glyph).apply { marginStart = size(R.dimen.space_xs) })
    }

    private fun size(id: Int) = resources.getDimensionPixelSize(id)

    /** Shows [label]; [more]: the line opens the page with all of it, which TalkBack calls [moreSpoken]. [first]: at the top of its page. */
    fun bind(label: String, more: Boolean, moreSpoken: String?, first: Boolean) {
        title.text = label
        arrow.isVisible = more
        updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = if (first) 0 else size(R.dimen.shelf_space) }
        setOnClickListener(if (more) View.OnClickListener { onMore?.invoke() } else null)
        isClickable = more
        isFocusable = more
        background = if (more) press() else null
        contentDescription = moreSpoken.takeIf { more }
        // With its button the line is one thing to TalkBack, the title in it otherwise.
        if (more) Chips.asButton(this) else ViewCompat.setAccessibilityDelegate(this, null)
        title.importantForAccessibility = if (more) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_YES
        ViewCompat.setAccessibilityHeading(if (more) this else title, true)
        ViewCompat.setAccessibilityHeading(if (more) title else this, false)
    }

    /** The press covers the line less a little over and under it, with round ends; the touch area reaches higher. */
    private fun press() = ThemeColors.roundedRipple(context, PRESS_RADIUS_DP).apply {
        val inset = size(R.dimen.shelf_title_press_inset)
        setLayerInset(0, 0, size(R.dimen.shelf_title_over) + inset, 0, inset)
    }

    private companion object {
        const val PRESS_RADIUS_DP = 26f
    }
}
