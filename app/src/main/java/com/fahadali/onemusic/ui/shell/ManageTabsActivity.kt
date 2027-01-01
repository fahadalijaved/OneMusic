package com.fahadali.onemusic.ui.shell

import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.common.leaveBottomRoom
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.ui.common.opensClosed
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.common.SubPageActivity
import com.fahadali.onemusic.ui.common.snack
import dev.oneuiproject.oneui.layout.ToolbarLayout
import dev.oneuiproject.oneui.utils.ItemDecorRule
import dev.oneuiproject.oneui.utils.SemItemDecoration
import kotlinx.coroutines.launch

/**
 * Manage tabs: which of the main screen's tabs show, and their order. Each change is stored at once (a check box when it is tapped, the
 * order when a dragged row is dropped); the main screen follows when it is visible again. At least one tab stays on: its check box is
 * greyed out, and tapping it says why.
 */
class ManageTabsActivity : SubPageActivity(), ManageTabsAdapter.Listener {

    private val viewModel: ManageTabsViewModel by viewModels { ManageTabsViewModel.Factory }

    private lateinit var list: RecyclerView
    private lateinit var adapter: ManageTabsAdapter
    private lateinit var dividers: SemItemDecoration
    private var dragging = false
    private var dragMoved = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_manage_tabs)
        findViewById<ToolbarLayout>(R.id.manage_frame).apply {
            appBarLayout.setUseFloatingToolbar(false)
            setNavigationButtonOnClickListener { onBackPressedDispatcher.onBackPressed() }
            if (opensWindow) showNavigationButtonAsBack = false
        }

        list = findViewById(R.id.manage_list)
        adapter = ManageTabsAdapter(this)
        list.dissolveAtEnds(underBar = false)
        findViewById<ToolbarLayout>(R.id.manage_frame).opensClosed(list)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        // Check boxes change in place: no cross-fade of the row. Moves keep their motion.
        list.itemAnimator = DefaultItemAnimator().apply { supportsChangeAnimations = false }
        dividers = GroupDividers(
            this,
            dividerRule = ItemDecorRule.SELECTED { adapter.dividerBelow(it.bindingAdapterPosition) },
            subHeaderRule = ItemDecorRule.SELECTED { it is ManageTabsAdapter.CaptionHolder },
        )
        list.addItemDecoration(dividers)
        reorder.attachToRecyclerView(list)
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateDividerInset() }

        // Edge to edge: the list scrolls under the gesture bar and its end stays clear of it.
        val end = resources.getDimensionPixelSize(R.dimen.space_xl)
        list.leaveBottomRoom(end)

        adapter.submit(viewModel.tabs.value)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.tabs.collect { if (!dragging) adapter.submit(it) }
            }
        }
    }

    override fun onToggle(tab: MainTab, on: Boolean) {
        if (on && tab == MainTab.SPOTIFY && !graph.device[DeviceKeys.SPOTIFY_TAB_REVEALED]) {
            SettingsActivity.open(this, SettingsActivity.Page.SPOTIFY)
            return
        }
        if (!viewModel.setOn(tab, on)) onLastOneTapped()
    }

    override fun onLastOneTapped() {
        list.snack(R.string.manage_tabs_last_one)
    }

    override fun onStartDrag(holder: RecyclerView.ViewHolder) = reorder.startDrag(holder)

    override fun onOrderChanged(order: List<MainTab>) {
        list.invalidateItemDecorations()
        viewModel.setOrder(order)
    }

    /** Dividers start where the tab names do: measured on a laid-out row, so they follow the font size and right-to-left. */
    private fun updateDividerInset() {
        val row = (0 until list.childCount).map { list.getChildAt(it) }
            .firstNotNullOfOrNull { list.getChildViewHolder(it) as? ManageTabsAdapter.RowHolder } ?: return
        val name = row.nameView
        val inset = if (row.itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL) row.itemView.width - name.right else name.left
        if (inset <= 0 || inset == lastInset) return
        lastInset = inset
        dividers.setDividerInsetStart(inset)
        list.post { list.invalidateItemDecorations() }
    }

    private var lastInset = -1

    /** Drag a row by its handle to move it; the new order is stored when it is dropped. */
    private val reorder = ItemTouchHelper(object : ItemTouchHelper.Callback() {
        override fun getMovementFlags(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
            if (vh is ManageTabsAdapter.RowHolder) makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) else 0

        override fun canDropOver(rv: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) =
            target is ManageTabsAdapter.RowHolder

        override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
            adapter.move(vh.bindingAdapterPosition, target.bindingAdapterPosition).also {
                if (it) {
                    dragMoved = true
                    list.invalidateItemDecorations()
                }
            }

        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) = Unit

        // The handle starts a drag; so does a long press anywhere on the row.
        override fun isLongPressDragEnabled() = true

        override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, actionState: Int) {
            super.onSelectedChanged(vh, actionState)
            if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) dragging = true
        }

        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            dragging = false
            if (dragMoved) {
                dragMoved = false
                viewModel.setOrder(adapter.shownOrder)
            }
            list.invalidateItemDecorations()
        }
    })

    /**
     * The library decoration (the group's rounded corners against the caption, inset dividers between rows), drawn over the rows:
     * every row paints the group colour, which hid a divider drawn under it.
     */
    private class GroupDividers(ctx: android.content.Context, dividerRule: ItemDecorRule, subHeaderRule: ItemDecorRule) :
        SemItemDecoration(ctx, dividerRule, subHeaderRule) {
        override fun onDraw(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) = Unit
        override fun onDrawOver(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) =
            super.onDraw(canvas, recyclerView, state)
    }
}
