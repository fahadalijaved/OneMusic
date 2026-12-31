package com.fahadali.onemusic.ui.shell

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.capTextScale

/**
 * The rows of Manage tabs, one per tab in the user's order, then the caption. The order shown can run ahead of the stored one while a
 * row is dragged ([move]); [Listener.onOrderChanged] stores it when the row is dropped.
 */
class ManageTabsAdapter(private val listener: Listener) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Listener {
        /** The row of [tab] was tapped: turn it [on] or off. */
        fun onToggle(tab: MainTab, on: Boolean)

        /** The row of the only tab still on was tapped. */
        fun onLastOneTapped()

        /** The handle of [holder] was touched: start dragging it. */
        fun onStartDrag(holder: RecyclerView.ViewHolder)

        /** A row was moved without a drag (TalkBack's Move up / Move down). */
        fun onOrderChanged(order: List<MainTab>)
    }

    private var arrangement: TabArrangement = TabArrangement.DEFAULT
    private val order = arrangement.order.toMutableList()

    /** The order as the rows show it. */
    val shownOrder: List<MainTab> get() = order.toList()

    init {
        setHasStableIds(true)
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(new: TabArrangement) {
        if (new == arrangement && new.order == order) return
        arrangement = new
        order.clear()
        order += new.order
        notifyDataSetChanged()
    }

    fun isRow(position: Int) = position in order.indices

    /** A row dragged from [from] to [to]. */
    fun move(from: Int, to: Int): Boolean {
        if (!isRow(from) || !isRow(to) || from == to) return false
        order.add(to, order.removeAt(from))
        notifyItemMoved(from, to)
        return true
    }

    /** Whether the divider under the item at [position] is drawn: between rows only. */
    fun dividerBelow(position: Int) = isRow(position) && isRow(position + 1)

    override fun getItemCount() = order.size + 1

    override fun getItemViewType(position: Int) = if (isRow(position)) TYPE_ROW else TYPE_CAPTION

    override fun getItemId(position: Int) = if (isRow(position)) order[position].ordinal.toLong() else CAPTION_ID

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_ROW) RowHolder(inflater.inflate(R.layout.item_manage_tab, parent, false))
        else CaptionHolder(inflater.inflate(R.layout.item_manage_caption, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        if (holder is RowHolder) holder.bind(order[position])
    }

    class CaptionHolder(view: View) : RecyclerView.ViewHolder(view)

    // The handle only starts the drag (it is not a button of its own: TalkBack moves rows with the row's actions).
    @SuppressLint("ClickableViewAccessibility")
    inner class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val check: CheckBox = view.findViewById(R.id.manage_check)
        private val name: TextView = view.findViewById(R.id.manage_name)
        private val handle: ImageView = view.findViewById(R.id.manage_handle)
        private var actions = IntArray(0)
        private var tab: MainTab? = null

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            name.capTextScale()
            view.setOnClickListener { tab?.let(::tapped) }
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) listener.onStartDrag(this)
                false
            }
            ViewCompat.setAccessibilityDelegate(view, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = CheckBox::class.java.name
                    info.isCheckable = true
                    // The boolean form works on every Android version (the int form is new in Android 16).
                    @Suppress("DEPRECATION")
                    info.isChecked = check.isChecked
                }
            })
        }

        val nameView: TextView get() = name

        fun bind(tab: MainTab) {
            this.tab = tab
            val ctx = itemView.context
            val on = arrangement.isOn(tab)
            check.isChecked = on
            // The last tab on cannot be turned off: its box is greyed out, and a tap says why.
            check.isEnabled = !arrangement.isLastOn(tab)
            name.setText(tab.labelRes)
            handle.contentDescription = ctx.getString(R.string.manage_tabs_drag, ctx.getString(tab.labelRes))
            bindMoveActions(tab)
        }

        private fun tapped(tab: MainTab) {
            val on = arrangement.isOn(tab)
            if (on && arrangement.isLastOn(tab)) listener.onLastOneTapped()
            else listener.onToggle(tab, !on)
        }

        /** TalkBack cannot drag: the row offers Move up and Move down instead. */
        private fun bindMoveActions(tab: MainTab) {
            actions.forEach { ViewCompat.removeAccessibilityAction(itemView, it) }
            val ctx = itemView.context
            val added = ArrayList<Int>()
            val at = order.indexOf(tab)
            if (at > 0) added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.manage_tabs_move_up)) { _, _ ->
                moveByAction(tab, -1)
            }
            if (at in 0 until order.lastIndex) added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.manage_tabs_move_down)) { _, _ ->
                moveByAction(tab, 1)
            }
            actions = added.toIntArray()
        }

        private fun moveByAction(tab: MainTab, by: Int): Boolean {
            val from = order.indexOf(tab)
            if (!move(from, from + by)) return false
            listener.onOrderChanged(order.toList())
            return true
        }
    }

    private companion object {
        const val TYPE_ROW = 0
        const val TYPE_CAPTION = 1
        const val CAPTION_ID = -1L
    }
}
