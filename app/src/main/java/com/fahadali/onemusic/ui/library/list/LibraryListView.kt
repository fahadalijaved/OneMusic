package com.fahadali.onemusic.ui.library.list

import android.animation.ValueAnimator
import com.fahadali.onemusic.ui.common.BarOnScroll
import com.fahadali.onemusic.ui.common.GoToTop
import com.fahadali.onemusic.ui.common.MusicList
import com.fahadali.onemusic.ui.common.barFloats
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.ui.common.dissolveUnder
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.SwipeLook
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.SeslSwipeListAnimator
import android.graphics.Canvas
import android.view.View
import androidx.appcompat.util.SeslRoundedCorner
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.ui.common.SteadyGridLayoutManager
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import dev.oneuiproject.oneui.widget.AutoHideIndexScrollView
import dev.oneuiproject.oneui.widget.RoundedRecyclerView
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A library list on screen: the RecyclerView set up for smooth scrolling (rows of one height, stable ids, the diff off the main thread,
 * no change cross-fades, a shared pool of rows), its dividers and rounded groups, the grid's columns and the A-Z index. Used by the
 * library tabs and the album, artist and folder pages alike.
 *
 * Selection mode ([setSelection]) shows the rows' check boxes; a long press that goes on into a drag selects every row the finger
 * passes ([startDragSelect], One UI's long-press multi-selection: [onDragSelect]). Where the page allows it, rows are dragged into a
 * new order by their handle ([startDrag]); the order is handed over once, on the drop ([onDrop]).
 *
 * [artistGrid]: a grid here holds artists (more, smaller columns) rather than albums.
 */
class LibraryListView(
    val list: RecyclerView,
    index: AutoHideIndexScrollView?,
    listener: LibraryListAdapter.Listener,
    pool: RecyclerView.RecycledViewPool? = null,
    private val artistGrid: Boolean = false,
    /** The list is there to pick one of its rows (Add to playlist): they are names only, and start nearer the edge. */
    picker: Boolean = false,
    /** Its rows never move: they are there or gone at once (search, and a list to pick from). */
    still: Boolean = picker,
    /** Rows under one that goes close up once it has faded, as in One UI 9.5's lists of songs; on its Playlists tab at once. */
    closesUpLater: Boolean = true,
) {
    val adapter = LibraryListAdapter(listener, picker)
    private val layout = SteadyGridLayoutManager(list.context, 1)
    private val index = index?.let { IndexController(it, list) }
    private val spacing = TileSpacing(list.resources.displayMetrics.density, list.resources.getDimensionPixelSize(R.dimen.list_side_margin))
    private var shownGrid = false
    private var pendingScroll: IntArray? = null
    private var bottomRoom = 0
    private val dividers = ListDividers(list.context, adapter, picker)
    private var dragSelectFrom = RecyclerView.NO_ID
    private var touching = false
    private var dragMoved = false

    /** A drag ended with rows in a new order: the items as they show now. */
    var onDrop: ((List<LibraryItem>) -> Unit)? = null

    /** The finger passed over [item] in a long-press multi-selection. */
    var onDragSelect: ((LibraryItem) -> Unit)? = null

    /**
     * A song's row swiped into the queue: to play next (toward the end) or at the queue's end (toward the start). Null where a sideways
     * drag means something else (the main screen's tabs on a phone).
     */
    var onSwipe: ((LibraryItem.SongRow, next: Boolean) -> Unit)? = null

    private val swipes by lazy { SeslSwipeListAnimator(list, list.context) }
    private val rtl get() = list.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private var configuredRtl: Boolean? = null

    private fun configureSwipes() {
        if (configuredRtl == rtl) return
        configuredRtl = rtl
        val ctx = list.context
        val next = SwipeLook.Side(ctx.getString(R.string.queue_swipe_play_next), ctx.getColor(R.color.swipe_queue), R.drawable.ic_play_next)
        val last = SwipeLook.Side(ctx.getString(R.string.queue_swipe_add_to_queue), ctx.getColor(R.color.swipe_queue), R.drawable.ic_add_to_queue)
        swipes.setSwipeConfiguration(if (rtl) SwipeLook.of(ctx, last, next) else SwipeLook.of(ctx, next, last))
    }

    private val touch = ItemTouchHelper(
        object : ItemTouchHelper.Callback() {
            override fun getMovementFlags(recyclerView: RecyclerView, holder: RecyclerView.ViewHolder): Int {
                val item = adapter.items.getOrNull(holder.bindingAdapterPosition)
                val movable = adapter.reorder && (item is LibraryItem.SongRow || (item is LibraryItem.PlaylistRow && item.playlistId != null))
                if (movable) return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
                val queueable = onSwipe != null && !adapter.selecting && item is LibraryItem.SongRow && !item.missing && !item.unavailable
                return if (queueable) makeMovementFlags(0, ItemTouchHelper.START or ItemTouchHelper.END) else 0
            }

            override fun onMove(recyclerView: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val moved = adapter.move(from.bindingAdapterPosition, to.bindingAdapterPosition)
                if (moved) dragMoved = true
                return moved
            }

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
                val position = holder.bindingAdapterPosition
                val item = adapter.items.getOrNull(position) as? LibraryItem.SongRow ?: return
                swipes.onSwiped(holder.itemView)
                Haptics.tick(holder.itemView)
                onSwipe?.invoke(item, (direction == ItemTouchHelper.RIGHT) != rtl)
                // The song stays where it is: only a copy of it goes into the queue.
                adapter.notifyItemChanged(position)
            }

            override fun onChildDraw(
                c: Canvas, recyclerView: RecyclerView, holder: RecyclerView.ViewHolder, dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean,
            ) {
                if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) swipes.doMoveAction(c, holder.itemView, dX, isCurrentlyActive)
                else super.onChildDraw(c, recyclerView, holder, dX, dY, actionState, isCurrentlyActive)
            }

            override fun getAnimationDuration(recyclerView: RecyclerView, animationType: Int, animateDx: Float, animateDy: Float): Long =
                if (animationType == ItemTouchHelper.ANIMATION_TYPE_DRAG) super.getAnimationDuration(recyclerView, animationType, animateDx, animateDy)
                else swipes.getAnimationDuration(recyclerView, animationType, animateDx, animateDy)

            override fun isLongPressDragEnabled() = false

            override fun isItemViewSwipeEnabled() = onSwipe != null

            override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(holder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) configureSwipes()
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) holder?.itemView?.let { it.translationZ = it.resources.getDimension(R.dimen.space_xs) }
            }

            override fun clearView(recyclerView: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, holder)
                holder.itemView.translationZ = 0f
                swipes.clearSwipeAnimation(holder.itemView)
                holder.itemView.translationX = 0f
                holder.itemView.alpha = 1f
                val moved = dragMoved
                dragMoved = false
                if (moved) onDrop?.invoke(adapter.items)
                adapter.endDrag()
            }
        },
    )

    init {
        layout.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (adapter.isFullWidth(position)) layout.spanCount else 1
        }.apply {
            isSpanIndexCacheEnabled = true
            isSpanGroupIndexCacheEnabled = true
        }
        // On the flat pages rows and page are one colour: no corners and no side strips painted over a shelf that runs to the edge.
        if (list is RoundedRecyclerView && ThemeColors.card(list.context) == ThemeColors.attr(list.context, androidx.appcompat.R.attr.roundedCornerColor)) {
            list.roundedCorners = SeslRoundedCorner.ROUNDED_CORNER_NONE
            list.fillHorizontalPadding = false
            list.seslSetFillHorizontalPaddingEnabled(false)
        }
        list.dissolveAtEnds(underBar = true)
        list.layoutManager = layout
        list.adapter = adapter
        adapter.onMoved = {
            onDrop?.invoke(adapter.items)
            adapter.endDrag()
        }
        // The list's own size never follows its content.
        list.setHasFixedSize(true)
        // The now-playing mark and a re-sorted row change in place: no cross-fade.
        // A row that goes fades first, and only then do those under it close up ([still]: a page whose rows never move).
        list.itemAnimator = if (still) null else DefaultItemAnimator().apply {
            supportsChangeAnimations = false
            enableRemoveDelay(closesUpLater)
        }
        list.setItemViewCacheSize(ITEM_CACHE)
        if (pool != null) list.setRecycledViewPool(pool)
        list.addItemDecoration(dividers)
        list.addItemDecoration(spacing)
        touch.attachToRecyclerView(list)
        // Whether a finger is on the list: a long press that came from one may go on into a drag selection.
        list.addOnItemTouchListener(
            object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
                    when (e.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> touching = true
                        android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> touching = false
                    }
                    return false
                }
            },
        )
        list.seslSetLongPressMultiSelectionListener(
            object : RecyclerView.SeslLongPressMultiSelectionListener {
                override fun onItemSelected(view: RecyclerView, child: View, position: Int, id: Long) {
                    if (id == dragSelectFrom) return
                    val item = adapter.items.getOrNull(position)?.takeIf(LibraryItem::selectable) ?: return
                    onDragSelect?.invoke(item)
                }

                override fun onLongPressMultiSelectionStarted(x: Int, y: Int) = Unit

                override fun onLongPressMultiSelectionEnded(x: Int, y: Int) {
                    dragSelectFrom = RecyclerView.NO_ID
                }
            },
        )
        GoToTop.on(list)
        BarOnScroll.on(list)
        list.seslSetFastScrollerEnabled(true)
        // Folded, unfolded or the pane resized: the grid takes the columns the new width holds.
        list.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left == oldRight - oldLeft) return@addOnLayoutChangeListener
            updateSpans()
            dividers.fit(right - left)
        }
    }

    /** Shows [model]; [done] runs once the list has taken it. */
    fun submit(model: ListModel, done: () -> Unit = {}) {
        adapter.submit(model) {
            // Before the next layout: the tiles and the columns arrive together.
            val gridChanged = model.grid != shownGrid
            shownGrid = model.grid
            if (gridChanged) updateSpans()
            // Offsets depend on the column a tile is in: a grid that changed lays its tiles out again (a list never needs it).
            if (model.grid || gridChanged) list.invalidateItemDecorations()
            index?.show(model.indexLabels, model.indexStarts)
            // One UI's fast scroller and the index bar sit in the same place: the index wins when there is one.
            list.seslSetFastScrollerEnabled(index?.shown != true)
            pendingScroll?.takeIf { !model.isEmpty }?.let { (position, offset) ->
                pendingScroll = null
                layout.scrollToPositionWithOffset(position.coerceAtMost(adapter.itemCount - 1), offset)
            }
            done()
        }
    }

    /** Selection mode [on] or off with [ids] selected; [reorder]: the rows show drag handles. */
    fun setSelection(on: Boolean, ids: Set<Long>, reorder: Boolean) {
        val modeChanged = on != adapter.selecting
        adapter.setSelection(on, ids, reorder)
        if (modeChanged) {
            // The dividers start at the text, which moves over for the check boxes.
            val to = if (on) 1f else 0f
            shifting?.cancel()
            if (!list.isShown || !ValueAnimator.areAnimatorsEnabled()) return shiftDividers(to)
            shifting = ValueAnimator.ofFloat(dividers.over, to).apply {
                duration = LibraryListAdapter.SLIDE_MS
                interpolator = LibraryListAdapter.SLIDE
                addUpdateListener { shiftDividers(it.animatedValue as Float) }
                start()
            }
        }
    }

    private var shifting: ValueAnimator? = null

    private fun shiftDividers(over: Float) {
        dividers.over = over
        list.invalidate()
    }

    /** A long press started selection mode on the row [id]: the finger may now drag on over more rows to select them. */
    fun startDragSelect(id: Long) {
        // Only from a finger on the list (a long press from the keyboard or accessibility has no drag to follow).
        if (!touching) return
        dragSelectFrom = id
        (list as MusicList).startPicking()
    }

    /** Starts dragging [holder] by its handle. */
    fun startDrag(holder: RecyclerView.ViewHolder) {
        if (adapter.reorder) touch.startDrag(holder)
    }

    /** Rows came in above a list that was at its top: it stays at its top, asked for again once they have their height. */
    fun backToTop() {
        list.scrollToPosition(0)
        list.post {
            if (list.scrollState != RecyclerView.SCROLL_STATE_IDLE) return@post
            list.scrollToPosition(0)
            noGoToTop()
        }
    }

    /**
     * A list at its top that is laid out anew there (rows above it, more room under the bar) counts as scrolled for that moment, and
     * One UI brings up the go-to-top button, which then takes the finger where it stands: gone again at once.
     */
    private fun noGoToTop() = list.doOnNextLayout {
        if (list.canScrollVertically(-1)) return@doOnNextLayout
        list.seslSetGoToTopEnabled(false)
        list.seslSetGoToTopEnabled(true)
    }

    /** The song playing now (its id), or none. */
    fun setPlaying(id: String?, running: Boolean = false) = adapter.setPlaying(id, running)

    /**
     * The rows show their downloads' badges (and an online page its Download action's state), following [marks] while [owner] is
     * started. The marks are worked out off the main thread and come at most twice a second; only the rows they change are bound.
     */
    fun followDownloads(owner: LifecycleOwner, marks: StateFlow<DownloadMarks>) {
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) { marks.collect(adapter::setDownloads) }
        }
    }

    /** What the floating bar and the gesture bar take of the list, without a gap. */
    private var bar = 0

    /** The room the list leaves at its bottom (above the mini player and the gesture bar, with a gap), in pixels. */
    fun setBottomRoom(room: Int) {
        bottomRoom = room
        val res = list.resources
        val gap = res.getDimensionPixelSize(R.dimen.page_bottom_room)
        val floats = list.barFloats(room - gap)
        // The button stands over the bar and the last row ends over the button; with no bar it has the library's own place.
        bar = room - gap - if (floats) res.getDimensionPixelSize(R.dimen.floating_top_padding) else 0
        val foot = bar + if (floats) ThemeColors.dp(list.context, MusicList.BUTTON_OVER_DP).roundToInt() else list.seslGetGoToTopDefaultBottomPadding()
        val end = foot + ThemeColors.dp(list.context, MusicList.END_OVER_BUTTON_DP).roundToInt()
        if (list.paddingBottom != end) list.updatePadding(bottom = end)
        list.seslSetGoToTopBottomPadding(foot)
        (list as? MusicList)?.setRooms(list.paddingTop, bar)
        list.dissolveUnder(floats)
        index?.setMargins(list.paddingTop, room)
    }

    /** The room the list leaves at its top (the main screen's header over it), in pixels. The list stays where it is under it. */
    fun setTopRoom(room: Int) {
        if (list.paddingTop == room) return
        if (!list.canScrollVertically(-1)) noGoToTop()
        layout.setTopRoom(list, room)
        (list as? MusicList)?.setRooms(room, bar)
        index?.setMargins(room, bottomRoom)
    }

    /** Where the list is scrolled to (the first row on screen and how far it is scrolled past), to come back to later. */
    fun scrollPosition(): IntArray? {
        val first = layout.findFirstVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION) return null
        val top = layout.findViewByPosition(first)?.top ?: 0
        return intArrayOf(first, top - list.paddingTop)
    }

    /** Scrolls back to [position] (from [scrollPosition]) once the list has rows. */
    fun restoreScroll(position: IntArray?) {
        if (position == null || position.size != 2) return
        if (adapter.itemCount > 1 && !adapter.model.isEmpty) layout.scrollToPositionWithOffset(position[0], position[1])
        else pendingScroll = position
    }

    private fun updateSpans() {
        val widthDp = if (list.width > 0) (list.width / list.resources.displayMetrics.density).toInt()
        else list.resources.configuration.screenWidthDp
        val spans = if (!shownGrid) 1 else if (artistGrid) GridSpans.artists(widthDp) else GridSpans.albums(widthDp)
        if (layout.spanCount != spans) {
            layout.spanCount = spans
            list.invalidateItemDecorations()
        }
    }

    /** Whether the list is what the page shows now (it may be hidden behind a spinner or an empty state). */
    val isShown: Boolean get() = list.visibility == View.VISIBLE

    private companion object {
        /** Rows kept bound just off screen, so a short scroll back binds nothing. */
        const val ITEM_CACHE = 8
    }
}
