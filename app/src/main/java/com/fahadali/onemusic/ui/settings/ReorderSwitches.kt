package com.fahadali.onemusic.ui.settings

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import dev.oneuiproject.oneui.utils.ItemDecorRule
import dev.oneuiproject.oneui.utils.SemItemDecoration

/** The same draggable switch rows for the player and for lyrics sources, with an optional footer. */
internal class ReorderSwitches<T : Enum<T>>(
    private val order: MutableList<T>,
    private val enabled: MutableSet<T>,
    private val nameOf: (T) -> Int,
    private val captionOf: ((T) -> Int)? = null,
    private val footer: Int? = null,
    private val store: (List<T>, Set<T>) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    init { setHasStableIds(true) }

    fun attach(list: RecyclerView) {
        list.layoutManager = LinearLayoutManager(list.context)
        list.adapter = this
        list.itemAnimator = DefaultItemAnimator().apply { supportsChangeAnimations = false }
        list.addItemDecoration(
            GroupDividers(
                list.context,
                dividerRule = ItemDecorRule.SELECTED { it.bindingAdapterPosition in 0 until order.lastIndex },
                subHeaderRule = ItemDecorRule.SELECTED { it is CaptionHolder },
            ),
        )
        reorder.attachToRecyclerView(list)
    }

    private val reorder = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
            if (vh is RowHolder) makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0

        override fun canDropOver(rv: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = target is RowHolder

        private var beforeDrag: List<T>? = null

        override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(viewHolder, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                beforeDrag = order.toList()
            } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                val original = beforeDrag
                beforeDrag = null
                if (original != null && original != order) store(order, enabled)
            }
        }

        override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) =
            move(vh.bindingAdapterPosition, target.bindingAdapterPosition)

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit
        override fun isLongPressDragEnabled() = true

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            rv.invalidateItemDecorations()
        }
    })

    private fun move(from: Int, to: Int): Boolean {
        if (from !in order.indices || to !in order.indices || from == to) return false
        order.add(to, order.removeAt(from))
        notifyItemMoved(from, to)
        notifyItemRangeChanged(minOf(from, to), kotlin.math.abs(to - from) + 1, "position")
        return true
    }

    override fun getItemCount() = order.size + if (footer == null) 0 else 1
    override fun getItemViewType(position: Int) = if (position in order.indices) 0 else 1
    override fun getItemId(position: Int) = order.getOrNull(position)?.ordinal?.toLong() ?: -1L

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == 0) RowHolder(inflater.inflate(R.layout.item_lyrics_source_setting, parent, false), reorder)
        else CaptionHolder(inflater.inflate(requireNotNull(footer), parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder !is RowHolder) return
        val item = order[position]
        holder.bind(nameOf(item), captionOf?.invoke(item), item in enabled, position, order.lastIndex) { by ->
            val at = order.indexOf(item)
            move(at, at + by).also { moved -> if (moved) store(order, enabled) }
        }
        holder.itemView.setOnClickListener {
            if (!enabled.remove(item)) enabled += item
            holder.switch.isChecked = item in enabled
            store(order, enabled)
        }
    }

    private class CaptionHolder(view: View) : RecyclerView.ViewHolder(view)

    @SuppressLint("ClickableViewAccessibility")
    private class RowHolder(view: View, reorder: ItemTouchHelper) : RecyclerView.ViewHolder(view) {
        private val handle: ImageView = view.findViewById(R.id.lyrics_sources_handle)
        private val name: TextView = view.findViewById(R.id.lyrics_sources_name)
        private val caption: TextView = view.findViewById(R.id.lyrics_sources_caption)
        val switch: SwitchCompat = view.findViewById(R.id.lyrics_sources_switch)
        private var actions = IntArray(0)

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) reorder.startDrag(this)
                false
            }
            ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = SwitchCompat::class.java.name
                    info.isCheckable = true
                    @Suppress("DEPRECATION")
                    info.isChecked = switch.isChecked
                }
            })
        }

        fun bind(title: Int, summary: Int?, checked: Boolean, at: Int, last: Int, moveBy: (Int) -> Boolean) {
            val ctx = itemView.context
            name.setText(title)
            caption.visibility = if (summary == null) View.GONE else View.VISIBLE
            if (summary != null) caption.setText(summary)
            switch.isChecked = checked
            handle.contentDescription = ctx.getString(R.string.manage_tabs_drag, ctx.getString(title))
            actions.forEach { ViewCompat.removeAccessibilityAction(itemView, it) }
            val added = ArrayList<Int>()
            if (at > 0) added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.manage_tabs_move_up)) { _, _ -> moveBy(-1) }
            if (at in 0 until last) {
                added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.manage_tabs_move_down)) { _, _ -> moveBy(1) }
            }
            actions = added.toIntArray()
        }
    }

    private class GroupDividers(ctx: android.content.Context, dividerRule: ItemDecorRule, subHeaderRule: ItemDecorRule) :
        SemItemDecoration(ctx, dividerRule, subHeaderRule) {
        override fun onDraw(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) = Unit
        override fun onDrawOver(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) =
            super.onDraw(canvas, recyclerView, state)
    }

}
