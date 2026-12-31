package com.fahadali.onemusic.ui.player.queue

import android.animation.ValueAnimator
import android.content.res.Resources
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.RowDividers
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.common.lit
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.youtube.CardActions
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The player's queue as a list that can be changed, wherever it shows (the queue page, or in the cover's place in Now Playing): a tap
 * plays a row, its More opens its song's menu; a drag by the handle moves it within its group; a swipe towards the start removes it
 * (with Undo in a snackbar while the player can still put it back), towards the end puts it into the user's queue.
 *
 * On the queue page ([editable]) a long press starts the editing ([QueueViewModel.picked]): check boxes on the rows, where a tap then
 * picks, and the handles. Elsewhere it opens that page, already editing.
 *
 * The rows shown run ahead of the player after a drop or a swipe: new rows wait until the player's queue has caught up ([hold]).
 * [onNow]: the song playing now was tapped. [topLine]: the line with the order and the count is the list's first row (else it stands elsewhere).
 * [divided]: lines between the rows, on the page's colour.
 */
class QueueList(
    private val activity: AppCompatActivity,
    val list: RecyclerView,
    private val viewModel: QueueViewModel,
    private val topLine: Boolean = true,
    private val divided: Boolean = true,
    private val editable: Boolean = false,
    private val onNow: () -> Unit = {},
) : QueueAdapter.Listener, QueueTouch.Host {

    val adapter = QueueAdapter(this)
    private val touch = QueueTouch(list, adapter, this)
    private val touchHelper = ItemTouchHelper(touch)
    private val dividers = RowDividers(activity, adapter::dividerBelow)

    /** Rows the player has not caught up with yet (a drop or a removal on its way): new rows wait until a later revision, or a timeout. */
    private var holdRevision: Long? = null
    private var holdUntil = 0L
    private var scrolledToStart = false
    private var undoBar: Snackbar? = null

    /** What Undo stands over, when not at the foot of the screen. */
    var undoOver: View? = null
    private var undoToken: String? = null

    /** Where the dividers start with nothing being picked, and how far they have moved over for the check boxes (0 to 1). */
    private var lastInset = -1
    private var moved = 0f
    private var moving: ValueAnimator? = null
    private val shift = activity.resources.getDimension(R.dimen.row_select_shift)

    init {
        list.layoutManager = LinearLayoutManager(activity)
        list.adapter = adapter
        // The playing state changes in place: no cross-fade of the row. Moves and removals keep their motion.
        list.itemAnimator = DefaultItemAnimator().apply { supportsChangeAnimations = false }
        if (divided) {
            dividers.setDividerInsetEnd(activity.resources.getDimensionPixelSize(R.dimen.queue_divider_end))
            list.addItemDecoration(dividers)
            list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateDividerInset() }
        }
        touchHelper.attachToRecyclerView(list)
    }

    /** Shows [page]'s rows, once the player has caught up with what was just done here. */
    fun show(page: QueuePage) {
        if (touch.dragging) return
        holdRevision?.let { held ->
            if (page.revision <= held && SystemClock.uptimeMillis() < holdUntil) return
            holdRevision = null
        }
        val items = if (topLine) page.items else page.items.filterNot { it is QueueItem.Top }
        adapter.submit(items)
        list.invalidateItemDecorations()
        if (!scrolledToStart && items.isNotEmpty()) {
            scrolledToStart = true
            // Start at the song playing now; the songs played before stay above it, a scroll up away.
            val now = items.indexOfFirst { it is QueueItem.Row && it.place == RowPlace.NOW }
            if (now > (if (topLine) 1 else 0)) (list.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(now, 0)
        }
    }

    /** Waits for a revision of the queue after [revision] before showing new rows (at most [HOLD_MS]). */
    private fun hold(revision: Long) {
        holdRevision = revision
        holdUntil = SystemClock.uptimeMillis() + HOLD_MS
        list.postDelayed({ if (holdRevision == revision) { holdRevision = null; show(viewModel.page.value) } }, HOLD_MS)
    }

    /** The queue is edited, with these rows picked; null: it is not. */
    fun showEditing(picked: Set<String>?) {
        val began = (picked != null) != (adapter.picked != null)
        adapter.picked = picked
        if (!began || !divided) return
        // The dividers go with the words they start at.
        moving?.cancel()
        val to = if (picked != null) 1f else 0f
        moving = ValueAnimator.ofFloat(moved, to).apply {
            duration = if (list.isLaidOut) QueueAdapter.SLIDE_MS else 0
            interpolator = QueueAdapter.SLIDE
            addUpdateListener {
                moved = it.animatedValue as Float
                placeDividers()
            }
            start()
        }
    }

    private fun placeDividers() {
        if (lastInset < 0) return
        dividers.setDividerInsetStart(lastInset + (shift * moved).roundToInt())
        list.invalidate()
    }

    // Rows.

    override fun onTap(row: QueueItem.Row) {
        if (adapter.picked != null) {
            if (row.place != RowPlace.NOW) viewModel.pick(row.track)
            return
        }
        if (row.place == RowPlace.NOW) return onNow()
        if (row.unavailable) {
            list.snack(R.string.ytm_not_available_offline)
            return
        }
        viewModel.play(row)
    }

    override fun onLongPress(row: QueueItem.Row, view: View) {
        if (touch.dragging || adapter.picked != null) return
        if (!editable) return QueueActivity.edit(activity, row.track)
        viewModel.edit(row.track)
    }

    override fun onMenu(row: QueueItem.Row, view: View) {
        if (touch.dragging) return
        val song = row.track.song
        val card = ShelfCard("queue:${row.track.key}", CardKind.SQUARE, song.title, song.artist, song.thumbnailUrl, CardTarget.Play(song))
        // The song playing now is not taken out from under itself.
        val remove = if (row.place.removable) listOf(CardActions.Extra(R.id.menu_remove_from_queue, R.string.queue_menu_remove) { onRemove(row) }) else emptyList()
        CardActions(activity, activity.getString(R.string.queue_title)).show(card, view, remove, queued(row))
    }

    /** What Play next and Add to queue do for a song in the queue: its row moves there. Left out where it stands there already. */
    private fun queued(row: QueueItem.Row): CardActions.Queued {
        val key = row.track.key
        val playsNext = adapter.shown.firstNotNullOfOrNull { (it as? QueueItem.Row)?.takeIf { next -> next.place.draggable } }?.track?.key == key
        val users = row.place == RowPlace.USER
        val atEnd = users && adapter.rowsOf(RowPlace.USER).last().key == key
        return CardActions.Queued(
            next = if (playsNext) null else ({ enqueue(row, next = true) }),
            // One from further down goes behind the songs added by hand.
            last = if (atEnd) null else ({ enqueue(row, next = false) }),
            lastTitle = if (users) R.string.queue_menu_move_to_end else R.string.menu_add_to_queue,
        )
    }

    private fun enqueue(row: QueueItem.Row, next: Boolean) {
        activity.lifecycleScope.launch {
            val done = viewModel.enqueue(row, next)
            val message = when {
                !done -> R.string.ytm_queue_failed
                next -> R.string.ytm_queued_next
                row.place == RowPlace.USER -> R.string.queue_moved_to_end
                else -> R.string.ytm_queued
            }
            // No way to the queue on it, as elsewhere: this is the queue.
            val over = undoOver
            Snackbar.make(list, message, Snackbar.LENGTH_SHORT).run { if (over != null) setAnchorView(over).lit() else aboveFloating(list) }.show()
        }
    }

    override fun onStartDrag(holder: RecyclerView.ViewHolder) = touchHelper.startDrag(holder)

    override fun onRemove(row: QueueItem.Row) {
        hold(viewModel.page.value.revision)
        viewModel.remove(row.track)
    }

    override fun onMovedByAction(row: QueueItem.Row, before: List<QueueTrack>) {
        list.invalidateItemDecorations()
        sendMove(row, before)
    }

    /** The order over the list: the queue's own, or shuffled. */
    override fun onOrder(top: QueueItem.Top, view: View) {
        val popup = PopupMenu(activity, view)
        popup.inflate(R.menu.queue_order)
        val now = if (top.shuffled) R.id.queue_order_shuffled else R.id.queue_order_own
        popup.menu.findItem(now).isChecked = true
        popup.setOnMenuItemClickListener {
            if (it.itemId != now) viewModel.toggleShuffle()
            true
        }
        popup.show()
    }

    // Gestures.

    override fun swipesEnabled() = holdRevision == null && adapter.picked == null

    override fun swipePlaysNext() = activity.graph.settings[Keys.SWIPE_TO_PLAY_NEXT]

    override fun onDragStarted() {
        undoBar?.dismiss()
    }

    override fun onDropped(row: QueueItem.Row, before: List<QueueTrack>) = sendMove(row, before)

    private fun sendMove(row: QueueItem.Row, before: List<QueueTrack>) {
        val move = dropMove(before, adapter.rowsOf(row.place), row.track.key)
        if (move == null) {
            show(viewModel.page.value)
            return
        }
        hold(viewModel.page.value.revision)
        viewModel.move(move.first, move.second)
    }

    override fun onSwipedAway(row: QueueItem.Row, position: Int) {
        hold(viewModel.page.value.revision)
        val shown = adapter.shown.toMutableList()
        if (position in shown.indices && shown[position] == row) {
            shown.removeAt(position)
            adapter.submit(shown)
        }
        viewModel.remove(row.track)
    }

    override fun onMoveToUserQueue(row: QueueItem.Row) {
        viewModel.moveToUserQueue(row.track)
    }

    override fun onSwipedToQueue(row: QueueItem.Row, position: Int) {
        // The row comes back into place; the player then moves it among the user's own.
        adapter.notifyItemChanged(position)
        viewModel.moveToUserQueue(row.track)
    }

    // Undo.

    fun showUndo(notice: QueueUndoNotice?) {
        if (notice == null) {
            undoToken = null
            undoBar?.dismiss()
            undoBar = null
            return
        }
        if (notice.token == undoToken) return
        undoToken = notice.token
        undoBar?.dismiss()
        undoBar = Snackbar.make(list, notice.message, Snackbar.LENGTH_INDEFINITE)
            .setAction(R.string.queue_undo) { viewModel.undo(notice.token) }
            // In the player, over the song's title: not over the controls.
            .apply { undoOver?.let { setAnchorView(it).lit() } ?: aboveFloating(list) }
            .also { it.show() }
    }

    /** Dividers start where the titles do: measured on a laid-out row, so they follow right-to-left. */
    private fun updateDividerInset() {
        val row = (0 until list.childCount).map { list.getChildAt(it) }
            .firstNotNullOfOrNull { list.getChildViewHolder(it) as? QueueAdapter.RowHolder } ?: return
        val title = row.title
        val textStart = (title.parent as View).left + title.left
        val inset = if (row.itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL) row.itemView.width - ((title.parent as View).left + title.right)
        else textStart
        if (inset <= 0 || inset == lastInset) return
        lastInset = inset
        placeDividers()
        list.post { list.invalidateItemDecorations() }
    }

    companion object {
        /** How long rows wait for the player to show a change sent from the list. */
        const val HOLD_MS = 1_500L
    }
}

/** "43 min left" (rounded up to the minute) with the playhead at [positionMs], or null with nothing queued. How many songs: the line over them says it. */
fun queueSummary(res: Resources, page: QueuePage, positionMs: Long): String? {
    if (page.songCount <= 0) return null
    val minutes = ceil(page.timeLeftMs(positionMs) / 60_000.0).toLong()
    return if (minutes >= 60) res.getString(R.string.queue_time_left_hours, minutes / 60, minutes % 60) else res.getString(R.string.queue_time_left_minutes, minutes)
}
