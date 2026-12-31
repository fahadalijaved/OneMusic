package com.fahadali.onemusic.ui.common

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import com.fahadali.onemusic.R

/**
 * A vertical or horizontal LinearLayout never wider than its `maxColumnWidth`: on a phone it takes the width it is given, on an
 * unfolded foldable or a tablet it becomes one centred column (the parent centres it with its layout gravity).
 */
class ColumnLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    var maxColumnWidth: Int = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    init {
        context.obtainStyledAttributes(attrs, R.styleable.ColumnLayout).apply {
            try {
                maxColumnWidth = getDimensionPixelSize(R.styleable.ColumnLayout_maxColumnWidth, 0)
            } finally {
                recycle()
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val spec = if (maxColumnWidth > 0 && mode != MeasureSpec.UNSPECIFIED && MeasureSpec.getSize(widthMeasureSpec) > maxColumnWidth) {
            MeasureSpec.makeMeasureSpec(maxColumnWidth, mode)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(spec, heightMeasureSpec)
    }
}
