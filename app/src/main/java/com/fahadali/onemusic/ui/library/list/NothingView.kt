package com.fahadali.onemusic.ui.library.list

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.EmptyStateView

/**
 * The item of a list that says there is nothing of the page's own yet: as high as what the items over it leave free of the list, and at
 * least [LEAST_DP], its line where a page's own message stands in that.
 */
class NothingView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val least = (LEAST_DP * resources.displayMetrics.density).toInt()
        val list = parent as? RecyclerView
        val free = if (list == null) 0 else {
            val own = list.getChildAdapterPosition(this)
            val above = list.children.filter { list.getChildAdapterPosition(it) in 0 until own }.maxOfOrNull { it.bottom } ?: list.paddingTop
            list.height - list.paddingBottom - above - resources.getDimensionPixelSize(R.dimen.space_l)
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxOf(least, free), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val line = getChildAt(0) ?: return
        val x = (width - line.measuredWidth) / 2
        val y = ((height - line.measuredHeight) * EmptyStateView.DOWN).toInt().coerceAtLeast(0)
        line.layout(x, y, x + line.measuredWidth, y + line.measuredHeight)
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        private val text: TextView = view.findViewById(R.id.nothing_text)

        fun bind(item: LibraryItem.Nothing) {
            text.text = item.text
        }
    }

    private companion object {
        const val LEAST_DP = 116f
    }
}
