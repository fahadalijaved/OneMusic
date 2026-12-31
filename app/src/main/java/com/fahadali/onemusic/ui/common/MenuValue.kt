package com.fahadali.onemusic.ui.common

import android.content.Context
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan

/** A menu item's name with what it is set to after it, small and grey. */
object MenuValue {
    private const val GAP = "   "
    private const val SIZE = 0.75f

    /** [name] with [value] after it; null or blank: the name alone. */
    fun title(context: Context, name: CharSequence, value: String?): CharSequence {
        if (value.isNullOrBlank()) return name
        return SpannableStringBuilder(name).append(GAP).append(
            SpannableString(value).apply {
                setSpan(RelativeSizeSpan(SIZE), 0, length, 0)
                setSpan(ForegroundColorSpan(ThemeColors.textSecondary(context)), 0, length, 0)
            },
        )
    }
}
