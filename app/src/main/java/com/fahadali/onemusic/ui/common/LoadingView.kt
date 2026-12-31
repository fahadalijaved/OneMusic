package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.fahadali.onemusic.R

/** A page while it reads what it shows, as One UI 9.5's music has it: the large spinner in the page's middle and "Loading" under it. */
class LoadingView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val size = resources.getDimensionPixelSize(R.dimen.loading_size)
        addView(
            BusySpinner(context).apply {
                isIndeterminate = true
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LayoutParams(size, size),
        )
        addView(
            TextView(context).apply {
                TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_Loading)
                setText(R.string.mini_player_loading)
                isSingleLine = true
                updatePadding(top = resources.getDimensionPixelSize(R.dimen.space_xs))
            },
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
    }
}
