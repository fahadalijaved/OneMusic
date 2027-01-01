package com.fahadali.onemusic.ui.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.OneUiFont
import com.fahadali.onemusic.ui.common.ThemeColors

internal data class SpotifyRow(val title: String, val detail: String = "", val icon: Int = 0, val tap: (() -> Unit)? = null)

internal class SpotifyRows : RecyclerView.Adapter<SpotifyRows.Holder>() {
    private var content: List<SpotifyRow> = emptyList()
    private var key = ""
    private var list: RecyclerView? = null

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) { list = recyclerView }
    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) { list = null }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(rows: List<SpotifyRow>, page: String) {
        content = rows
        notifyDataSetChanged()
        if (page != key) list?.scrollToPosition(0)
        key = page
    }

    override fun getItemCount() = content.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(parent.context)
    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(content[position])

    class Holder(context: Context) : RecyclerView.ViewHolder(LinearLayout(context)) {
        private val root = itemView as LinearLayout
        private val icon = ImageView(context)
        private val title = TextView(context)
        private val detail = TextView(context)
        private fun dp(value: Int) = ThemeColors.dp(root.context, value.toFloat()).toInt()

        init {
            root.gravity = Gravity.CENTER_VERTICAL
            root.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(3), dp(14), dp(3)) }
            root.addView(icon, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(14) })
            icon.setPadding(dp(8), dp(8), dp(8), dp(8))
            val labels = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(title)
            labels.addView(detail)
            root.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            title.setTextColor(ThemeColors.textPrimary(context))
            detail.setTextColor(ThemeColors.textSecondary(context))
            detail.typeface = OneUiFont.of(OneUiFont.REGULAR)
            detail.textSize = 14f
        }

        fun bind(row: SpotifyRow) {
            val context = root.context
            val action = row.tap != null
            val gap = dp(if (action) 14 else 8)
            root.setPaddingRelative(dp(16), gap, dp(16), gap)
            root.minimumHeight = if (action) dp(52) else 0
            root.background = if (action) ThemeColors.roundedRect(context, ThemeColors.card(context), 22f) else null
            root.foreground = if (action) ThemeColors.roundedRipple(context, 22f) else null
            icon.isVisible = row.icon != 0
            if (row.icon != 0) {
                icon.setImageResource(row.icon)
                icon.setColorFilter(android.graphics.Color.WHITE)
                icon.background = ThemeColors.roundedRect(context, context.getColor(R.color.settings_green), 19f)
            }
            title.text = row.title
            val heading = !action && bindingAdapterPosition == 0
            title.textSize = if (heading) 19f else 17f
            title.typeface = OneUiFont.of(if (heading) OneUiFont.BOLD else OneUiFont.REGULAR)
            title.isVisible = row.title.isNotEmpty()
            detail.isVisible = row.detail.isNotEmpty()
            detail.text = row.detail
            root.setOnClickListener(if (action) android.view.View.OnClickListener { row.tap?.invoke() } else null)
            root.isFocusable = action
            root.isClickable = action
        }
    }
}
