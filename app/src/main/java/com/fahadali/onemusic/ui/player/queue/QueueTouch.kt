package com.fahadali.onemusic.ui.player.queue

import android.graphics.Canvas
import android.view.View
import android.view.animation.AnimationUtils
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SeslSwipeListAnimator
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.SwipeLook
import kotlin.math.roundToInt

/**
 * The queue's gestures on its rows ([ItemTouchHelper]):
 * - **drag** by the handle to move a row within its own group; the list scrolls under a row held near either end
 *   ([EdgeScroller], [edgeScrollSpeed]); the move goes to the player once, when the row is dropped ([Host.onDropped]);
 * - **swipe** towards the start to remove a row ([Host.onSwipedAway]), towards the end to put a row of the album or list into the user's
 *   queue ([Host.onSwipedToQueue]). One UI's swipe animator draws the action under the row as it goes.
 */
class QueueTouch(
    private val list: RecyclerView,
    private val adapter: QueueAdapter,
    private val host: Host,
) : ItemTouchHelper.Callback() {

    interface Host {
        /** Swipes are taken (not while a removal is still on its way, say). */
        fun swipesEnabled(): Boolean

        /** Swiping into the queue puts the song next (else at the end of the user's queue). */
        fun swipePlaysNext(): Boolean

        fun onDragStarted()

        /** A dragged [row] was let go; [before] is its group as it was when the drag started. */
        fun onDropped(row: QueueItem.Row, before: List<QueueTrack>)

        fun onSwipedAway(row: QueueItem.Row, position: Int)

        fun onSwipedToQueue(row: QueueItem.Row, position: Int)
    }

    private val rtl get() = list.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val animator = SeslSwipeListAnimator(list, list.context)
    private var configuredFor: Pair<Boolean, Boolean>? = null
    private var dragged: RecyclerView.ViewHolder? = null
    private var dragRow: QueueItem.Row? = null
    private var dragBefore: List<QueueTrack> = emptyList()

    /** Where the held row is drawn (its top in the list): only the finger moves it, so a scroll under it does not. */
    private var heldTop = 0f

    val scroller = EdgeScroller(
        list,
        zone = list.resources.getDimension(R.dimen.queue_edge_zone),
        maxSpeed = list.resources.getDimension(R.dimen.queue_edge_speed),
        onScrolled = ::swapUnderHeldRow,
    )

    /** True while a row is held. */
    val dragging: Boolean get() = dragged != null

    private fun rowOf(holder: RecyclerView.ViewHolder): QueueItem.Row? = (holder as? QueueAdapter.RowHolder)?.row

    override fun getMovementFlags(rv: RecyclerView, holder: RecyclerView.ViewHolder): Int {
        val row = rowOf(holder) ?: return 0
        val drag = if (row.place.draggable) ItemTouchHelper.UP or ItemTouchHelper.DOWN else 0
        var swipe = 0
        if (host.swipesEnabled() && !dragging) {
            if (row.place.removable) swipe = swipe or ItemTouchHelper.START
            if (row.place.queueable) swipe = swipe or ItemTouchHelper.END
        }
        return makeMovementFlags(drag, swipe)
    }

    /** The handle drags; a long press picks the row, as on every other list. */
    override fun isLongPressDragEnabled() = false

    override fun canDropOver(rv: RecyclerView, current: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
        val a = rowOf(current) ?: return false
        val b = rowOf(target) ?: return false
        return a.place == b.place && a.place.draggable
    }

    override fun onMove(rv: RecyclerView, holder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean =
        adapter.move(holder.bindingAdapterPosition, target.bindingAdapterPosition).also { if (it) list.invalidateItemDecorations() }

    override fun onSelectedChanged(holder: RecyclerView.ViewHolder?, actionState: Int) {
        super.onSelectedChanged(holder, actionState)
        if (holder == null) return
        when (actionState) {
            ItemTouchHelper.ACTION_STATE_DRAG -> {
                val row = rowOf(holder) ?: return
                dragged = holder
                dragRow = row
                dragBefore = adapter.rowsOf(row.place)
                heldTop = holder.itemView.top.toFloat()
                Haptics.tick(holder.itemView)
                host.onDragStarted()
            }
            ItemTouchHelper.ACTION_STATE_SWIPE -> configureSwipe()
        }
    }

    override fun onChildDraw(
        c: Canvas,
        rv: RecyclerView,
        holder: RecyclerView.ViewHolder,
        dX: Float,
        dY: Float,
        actionState: Int,
        isCurrentlyActive: Boolean,
    ) {
        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
            animator.doMoveAction(c, holder.itemView, dX, isCurrentlyActive)
            return
        }
        super.onChildDraw(c, rv, holder, dX, dY, actionState, isCurrentlyActive)
        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && isCurrentlyActive && holder === dragged) {
            heldTop = holder.itemView.top + dY
            aim(holder)
        }
    }

    override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
        val row = rowOf(holder) ?: return
        val position = holder.bindingAdapterPosition
        animator.onSwiped(holder.itemView)
        val towardsStart = (direction == ItemTouchHelper.LEFT) != rtl
        if (towardsStart) host.onSwipedAway(row, position) else host.onSwipedToQueue(row, position)
    }

    override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
        super.clearView(rv, holder)
        animator.clearSwipeAnimation(holder.itemView)
        holder.itemView.translationX = 0f
        holder.itemView.alpha = 1f
        if (holder === dragged) {
            scroller.stop()
            val row = dragRow
            val before = dragBefore
            dragged = null
            dragRow = null
            dragBefore = emptyList()
            if (row != null) host.onDropped(row, before)
        }
        list.invalidateItemDecorations()
    }

    override fun getAnimationDuration(rv: RecyclerView, animationType: Int, animateDx: Float, animateDy: Float): Long =
        if (animationType == ItemTouchHelper.ANIMATION_TYPE_DRAG) super.getAnimationDuration(rv, animationType, animateDx, animateDy)
        else animator.getAnimationDuration(rv, animationType, animateDx, animateDy)

    // The list is scrolled by [scroller] from the zones at its ends, not only once the row leaves it.
    override fun interpolateOutOfBoundsScroll(
        rv: RecyclerView,
        viewSize: Int,
        viewSizeOutOfBounds: Int,
        totalSize: Int,
        msSinceStartScroll: Long,
    ): Int = 0

    /** Scrolls only while there is a row that way to trade places with, and list left to scroll. */
    private fun aim(holder: RecyclerView.ViewHolder) {
        val row = rowOf(holder) ?: return scroller.aim(0f)
        val view = holder.itemView
        val speed = edgeScrollSpeed(
            top = heldTop,
            bottom = heldTop + view.height,
            viewportStart = list.paddingTop,
            viewportEnd = list.height - list.paddingBottom,
            zone = scroller.zone,
            speed = scroller.maxSpeed,
        )
        val group = adapter.rowsOf(row.place)
        val blocked = when {
            speed < 0f -> group.firstOrNull()?.key == row.track.key || !list.canScrollVertically(-1)
            speed > 0f -> group.lastOrNull()?.key == row.track.key || !list.canScrollVertically(1)
            else -> true
        }
        scroller.aim(if (blocked) 0f else speed)
    }

    /**
     * The list moved under the held row (the finger did not): the row trades places with the row it now covers past half, as a finger
     * move would have done.
     */
    private fun swapUnderHeldRow() {
        val holder = dragged ?: return
        val view = holder.itemView
        val center = heldTop + view.height / 2f
        val from = holder.bindingAdapterPosition
        if (from == RecyclerView.NO_POSITION) return
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            val target = list.getChildViewHolder(child)
            if (target === holder || !canDropOver(list, holder, target)) continue
            val mid = child.top + child.height / 2f
            val below = child.top >= view.top
            val crossed = if (below) center > mid && center < child.bottom else center < mid && center > child.top
            if (!crossed) continue
            val to = target.bindingAdapterPosition
            if (to == RecyclerView.NO_POSITION) return
            if (onMove(list, holder, target)) onMoved(list, holder, from, target, to, view.left, heldTop.roundToInt())
            return
        }
        aim(holder)
    }

    /** The swipe's colours, words and icons, set again when the direction of the text or the swipe-to-queue setting changes. */
    private fun configureSwipe() {
        val key = rtl to host.swipePlaysNext()
        if (configuredFor == key) return
        configuredFor = key
        val ctx = list.context
        val remove = SwipeLook.Side(
            ctx.getString(R.string.queue_swipe_remove),
            ContextCompat.getColor(ctx, dev.oneuiproject.oneui.design.R.color.oui_des_functional_red_color),
            dev.oneuiproject.oneui.R.drawable.ic_oui_delete_outline,
        )
        val queue = SwipeLook.Side(
            ctx.getString(if (key.second) R.string.queue_swipe_play_next else R.string.queue_swipe_add_to_queue),
            ctx.getColor(R.color.swipe_queue),
            if (key.second) R.drawable.ic_play_next else R.drawable.ic_add_to_queue,
        )
        // Left to right is towards the end in a left-to-right language.
        animator.setSwipeConfiguration(if (rtl) SwipeLook.of(ctx, remove, queue) else SwipeLook.of(ctx, queue, remove))
    }

    /**
     * Scrolls [list] at the speed last [aim]ed (px a second, signed), one step a frame, and reports each step ([onScrolled]) so the held
     * row can trade places with the rows going by. Stops on zero, or when the list can go no further.
     */
    class EdgeScroller(
        private val list: RecyclerView,
        val zone: Float,
        val maxSpeed: Float,
        private val onScrolled: () -> Unit,
    ) : Runnable {
        var speed = 0f
            private set
        private var running = false
        private var lastFrameMs = 0L
        private var carry = 0f

        fun aim(speed: Float) {
            this.speed = speed
            if (speed != 0f && !running) {
                running = true
                lastFrameMs = AnimationUtils.currentAnimationTimeMillis()
                carry = 0f
                list.postOnAnimation(this)
            }
        }

        fun stop() {
            speed = 0f
            running = false
            list.removeCallbacks(this)
        }

        override fun run() {
            if (!running) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            // A dropped frame is not paid back in full: that would land as a lurch.
            val seconds = ((now - lastFrameMs) / 1000f).coerceIn(0f, MAX_FRAME_SECONDS)
            lastFrameMs = now
            carry += speed * seconds
            val step = carry.toInt()
            carry -= step
            if (step != 0) {
                val direction = if (step > 0) 1 else -1
                if (!list.canScrollVertically(direction)) return stop()
                list.scrollBy(0, step)
                onScrolled()
            }
            if (speed == 0f) return stop()
            list.postOnAnimation(this)
        }

        private companion object {
            const val MAX_FRAME_SECONDS = 1f / 30f
        }
    }
}
