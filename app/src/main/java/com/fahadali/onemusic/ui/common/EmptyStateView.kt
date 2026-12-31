package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import com.fahadali.onemusic.R

/**
 * What a page shows while it has nothing, as One UI 9.5's music says it: a title and one line saying why or what will come, no picture,
 * a little above the middle of the page ([DOWN]) and at most three quarters as wide. Never rows made up to fill the page. Read by TalkBack
 * as one block (title, then the line). When the user can do something about it, one button under them ([setAction]), a separate TalkBack
 * item: primary for the step the page needs, the grey tonal one for a way elsewhere. The player's own pages may have an icon over the title.
 */
class EmptyStateView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val icon: ImageView
    private val title: TextView
    private val text: TextView
    private val primary: Button
    private val secondary: Button
    private var action: Button

    /** Says it, or does not: at once, as One UI 9.5 does (a page's content fades in, see the other [present]). */
    fun present(on: Boolean) {
        if (isVisible != on) isVisible = on
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        LayoutInflater.from(context).inflate(R.layout.view_empty_state, this, true)
        icon = findViewById(R.id.empty_icon)
        title = findViewById(R.id.empty_title)
        text = findViewById(R.id.empty_text)
        primary = findViewById(R.id.empty_action)
        secondary = findViewById(R.id.empty_action_secondary)
        action = primary
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun bind(@StringRes titleRes: Int, @StringRes textRes: Int) = bind(0, context.getString(titleRes), context.getString(textRes))

    fun bind(titleText: CharSequence, lineText: CharSequence) = bind(0, titleText, lineText)

    fun bind(@DrawableRes iconRes: Int, @StringRes titleRes: Int, @StringRes textRes: Int) =
        bind(iconRes, context.getString(titleRes), context.getString(textRes))

    /** [iconRes] 0: no icon. */
    fun bind(@DrawableRes iconRes: Int, titleText: CharSequence, lineText: CharSequence) {
        icon.visibility = if (iconRes == 0) GONE else VISIBLE
        if (iconRes != 0) icon.setImageResource(iconRes)
        title.text = titleText
        text.text = lineText
        contentDescription = "${title.text}. ${text.text}"
    }

    /**
     * The button under the text: [label] runs [onClick]; 0 hides it. [tonal]: One UI's grey pill, for a way elsewhere rather than the
     * step this page needs.
     */
    fun setAction(@StringRes label: Int, tonal: Boolean = false, onClick: (() -> Unit)? = null) {
        val shown = if (tonal) secondary else primary
        val other = if (tonal) primary else secondary
        other.visibility = GONE
        other.setOnClickListener(null)
        action = shown
        shown.visibility = if (label == 0) GONE else VISIBLE
        if (label == 0) {
            shown.setOnClickListener(null)
            return
        }
        shown.setText(label)
        shown.setOnClickListener { onClick?.invoke() }
    }

    /**
     * Colours for a page that is not the theme's own surface (the player's frost): [icon] for the icon, [title] and [line] for the
     * text. The buttons keep their One UI colours unless [tintTonal] says otherwise.
     */
    fun tint(icon: Int, title: Int, line: Int) {
        this.icon.imageTintList = android.content.res.ColorStateList.valueOf(icon)
        this.title.setTextColor(title)
        text.setTextColor(line)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            // Of the page, whatever it keeps free at its own sides.
            val page = MeasureSpec.getSize(widthMeasureSpec) + ((parent as? View)?.run { paddingLeft + paddingRight } ?: 0)
            val most = (page * WIDEST).toInt()
            if (title.maxWidth != most) title.maxWidth = most
            if (text.maxWidth != most) text.maxWidth = most
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** The grey tonal pill recoloured for such a page: [fill] behind (a light veil of the page's text colour) and [label] on it. */
    fun tintTonal(fill: Int, label: Int) {
        secondary.backgroundTintList = android.content.res.ColorStateList.valueOf(fill)
        secondary.setTextColor(label)
    }

    /** Puts the message in its place between [from] and [to], distances from the top of the page it lies in. */
    fun standIn(from: Int, to: Int) {
        translationY = (from + ((to - from - height) * DOWN).toInt().coerceAtLeast(0) - top).toFloat()
    }

    /** Whether the button shown is the grey tonal one (for tests). */
    val actionTonal: Boolean get() = action === secondary && secondary.visibility == VISIBLE

    /** The button's label, or null when there is none (for tests). */
    val actionLabel: CharSequence? get() = action.text.takeIf { action.visibility == VISIBLE }

    /** Taps the button (for tests). */
    fun performAction(): Boolean = action.visibility == VISIBLE && action.performClick()

    companion object {
        /** How far down its room a message stands: a little above the middle. */
        const val DOWN = 0.47f

        /** How wide it is at most, as a part of its page. */
        private const val WIDEST = 0.75f
    }
}
