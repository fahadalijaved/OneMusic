package com.fahadali.onemusic.ui.library.list

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors

/**
 * The way to a folder of a tree over its list ([LibraryItem.PathBar]): each folder on it goes there at a tap, the open one says so. A way
 * too long for the screen scrolls sideways and shows its end first.
 */
class PathBarHolder(parent: ViewGroup) :
    RecyclerView.ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.item_library_path, parent, false)) {

    private val root: TextView = itemView.findViewById(R.id.path_root)
    private val scroll: HorizontalScrollView = itemView.findViewById(R.id.path_scroll)
    private val parts: LinearLayout = itemView.findViewById(R.id.path_parts)

    /** How much of the item lies behind the line under it. */
    private val foot = itemView.resources.getDimensionPixelSize(R.dimen.path_bar_foot)
    private var shown: LibraryItem.PathBar? = null
    private var owner: LibraryListAdapter? = null

    fun bind(item: LibraryItem.PathBar, owner: LibraryListAdapter) {
        this.owner = owner
        bindSelecting(owner.selecting)
        if (item == shown) return
        shown = item
        root.text = item.parts.first().name
        opens(root, item.parts.first())
        parts.removeAllViews()
        val folders = item.parts.drop(1)
        folders.forEachIndexed { i, part ->
            if (i > 0) parts.addView(arrow())
            parts.addView(name(part, open = i == folders.lastIndex))
        }
        scroll.post { scroll.fullScroll(if (itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL) View.FOCUS_LEFT else View.FOCUS_RIGHT) }
    }

    /** While songs are selected the way stands back, as the line under it does. */
    fun bindSelecting(selecting: Boolean) {
        itemView.alpha = if (selecting) QUIET_ALPHA else 1f
        root.isEnabled = !selecting
        for (i in 0 until parts.childCount) parts.getChildAt(i).isEnabled = !selecting
    }

    private fun name(part: LibraryItem.PathBar.Part, open: Boolean) = TextView(itemView.context).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
        TextViewCompat.setTextAppearance(this, R.style.TextAppearance_OneMusic_PathPart)
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        updatePadding(bottom = foot)
        text = part.name
        if (open) {
            setTextColor(context.getColor(R.color.path_open))
            ViewCompat.setStateDescription(this, context.getString(R.string.selected))
        } else {
            opens(this, part)
        }
    }

    private fun opens(view: TextView, part: LibraryItem.PathBar.Part) {
        view.background = ThemeColors.roundedRipple(view.context, PRESS_RADIUS_DP).apply { setLayerInset(0, 0, 0, 0, foot) }
        view.setOnClickListener { owner?.listener?.onPathPart(part) }
    }

    private fun arrow() = ImageView(itemView.context).apply {
        val size = resources.getDimensionPixelSize(R.dimen.path_arrow)
        val gap = resources.getDimensionPixelSize(R.dimen.space_s)
        layoutParams = LinearLayout.LayoutParams(size, size).apply {
            marginStart = gap
            marginEnd = gap
            bottomMargin = resources.getDimensionPixelSize(R.dimen.path_arrow_foot)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setImageResource(R.drawable.ic_path_arrow)
        setColorFilter(context.getColor(R.color.path_part))
    }

    private companion object {
        const val QUIET_ALPHA = 0.4f
        const val PRESS_RADIUS_DP = 6f
    }
}
