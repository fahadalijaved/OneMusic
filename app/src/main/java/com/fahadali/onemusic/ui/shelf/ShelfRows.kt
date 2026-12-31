package com.fahadali.onemusic.ui.shelf

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SnapHelper
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.common.Haptics

/**
 * What every shelf of one screen shares: one pool of cards for all its carousels (a card that scrolls off one shelf is reused by the
 * next), and where each shelf was scrolled to.
 */
class ShelfKit(val pool: RecyclerView.RecycledViewPool = CardAdapter.newPool(), val scrolls: ShelfScrollStates = ShelfScrollStates())

/**
 * A row of a page that scrolls sideways: a horizontal list made once for the row and rebound to whichever shelf it shows, laid out for
 * smooth scrolling (fixed card sizes and a fixed height, the next cards built ahead, no change animations, the Activity's pool of
 * cards), inside a [NestedScrollGuard] so it shares gestures with the page and the tabs. Cards come to rest with a start on the
 * shelf's start; a rest the user's own swipe brought to another card ticks ([Haptics.tick]), a scroll made by code never does.
 *
 * [bleedPx]: the page list's own side padding, which the row reaches past so cards run to the pane's edges. [height]: the row's own,
 * fixed for as long as the holder lives (a kind of card's height, or a quick-picks shelf's rows).
 */
abstract class CarouselRowHolder(
    parent: ViewGroup,
    protected val kit: ShelfKit,
    val sizes: CardSizes,
    val kind: CardKind,
    snap: SnapHelper,
    bleedPx: Int = 0,
    height: Int = sizes.height(kind),
    /** The same at the end, where the list keeps in further on one side. */
    bleedEndPx: Int = bleedPx,
) : RecyclerView.ViewHolder(NestedScrollGuard(parent.context)) {

    val list = RecyclerView(parent.context)
    protected val layout = LinearLayoutManager(parent.context, LinearLayoutManager.HORIZONTAL, false).apply {
        initialPrefetchItemCount = sizes.prefetch(kind)
        recycleChildrenOnDetach = true
    }

    /** The shelf this row shows now. */
    var key: String? = null
        private set

    private var swiping = false
    private var swipeStart = RecyclerView.NO_POSITION

    init {
        val guard = itemView as NestedScrollGuard
        guard.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, height).apply {
            marginStart = -bleedPx
            marginEnd = -bleedEndPx
        }
        guard.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        list.layoutManager = layout
        list.setHasFixedSize(true)
        list.itemAnimator = null
        list.isNestedScrollingEnabled = false
        list.clipToPadding = false
        list.isHorizontalFadingEdgeEnabled = false
        // Each card is followed by the gap; the end padding leaves the rest of the inset after the last.
        list.setPaddingRelative(sizes.startInset, 0, (sizes.startInset - sizes.gap).coerceAtLeast(0), 0)
        list.addItemDecoration(EndGap(sizes.gap))
        list.setRecycledViewPool(kit.pool)
        list.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            // It gave its cards back as it left. Where that was while the page was being laid out (the keyboard came), Android has forgotten
            // that it is to be laid out again, and the page has it back as it was: under its heading, and empty.
            override fun onViewAttachedToWindow(v: View) {
                if (list.childCount > 0) return
                putBack()
                list.forceLayout()
                guard.forceLayout()
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        })
        snap.attachToRecyclerView(list)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) {
                    swiping = true
                    swipeStart = snap.findSnapView(layout)?.let(layout::getPosition) ?: layout.findFirstVisibleItemPosition()
                }
                if (state == RecyclerView.SCROLL_STATE_IDLE && swiping) rv.post {
                    if (rv.scrollState != RecyclerView.SCROLL_STATE_IDLE || !swiping) return@post
                    swiping = false
                    val settled = snap.findSnapView(layout)?.let(layout::getPosition) ?: layout.findFirstVisibleItemPosition()
                    if (settled != RecyclerView.NO_POSITION && settled != swipeStart) Haptics.tick(rv)
                }
            }
        })
    }

    /**
     * The row now shows [newKey]: true when that is another shelf than before (the previous one's position is remembered first, and
     * the caller shows the new shelf from scratch, then [putBack]).
     */
    protected fun switchTo(newKey: String): Boolean {
        if (newKey == key) return false
        rememberScroll()
        key = newKey
        return true
    }

    /** Back to where [key]'s shelf was, or its start. */
    protected fun putBack() {
        val shelf = key ?: return
        if (!kit.scrolls.putBack(shelf, layout)) layout.scrollToPosition(0)
    }

    /** For the shelf's new cards: a row standing at its start is there afterwards too, with what came in before its first card. */
    protected fun stayAtStart(): () -> Unit {
        val atStart = layout.childCount > 0 && layout.findFirstCompletelyVisibleItemPosition() == 0 && list.scrollState == RecyclerView.SCROLL_STATE_IDLE
        return { if (atStart && list.scrollState == RecyclerView.SCROLL_STATE_IDLE) layout.scrollToPosition(0) }
    }

    /** Keeps where the shelf is scrolled to (the row is about to show another, or leaves the screen). */
    fun rememberScroll() {
        // Off the page it has given its cards back, and its place with them: what was remembered as it left stands.
        if (layout.childCount == 0) return
        key?.let { kit.scrolls.remember(it, layout) }
    }

    /** The song playing now: the card of it lights. */
    abstract fun setPlaying(song: Song?, running: Boolean)

    private class EndGap(private val gap: Int) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) outRect.left = gap else outRect.right = gap
        }
    }
}

/** A shelf of square, round or 16:9 cards. */
open class ShelfRowHolder(
    parent: ViewGroup,
    kit: ShelfKit,
    sizes: CardSizes,
    kind: CardKind,
    listener: CardListener,
    bleedPx: Int = 0,
    bleedEndPx: Int = bleedPx,
) : CarouselRowHolder(parent, kit, sizes, kind, StartSnapHelper(), bleedPx, bleedEndPx = bleedEndPx) {

    val cards = CardAdapter(listener, sizes)

    init {
        list.adapter = cards
    }

    /** Shows [items] as the shelf [key] ([interactive]: whether they take taps). */
    fun bind(key: String, items: List<ShelfCard>, interactive: Boolean) {
        cards.interactive = interactive
        if (switchTo(key)) {
            // Another shelf: shown at once (no diff against the one before), then scrolled back to where it was.
            cards.submitList(null)
            cards.submitList(items) { putBack() }
        } else {
            val stay = stayAtStart()
            cards.submitList(items) { stay() }
        }
    }

    override fun setPlaying(song: Song?, running: Boolean) = cards.setPlaying(song, running)
}

/**
 * A quick-picks shelf: columns of four track rows, one column (two on a wide pane) to a page, [rows] rows high (1 to 4: a shelf of
 * fewer songs than a column holds is only as high as they are, with no empty rows under them). Each height is a holder of its own
 * ([ShelfPageAdapter]'s view types), so a holder never changes its height as it is rebound while the page scrolls; the columns keep
 * their one fixed size and the card pool they share, and the rows a short shelf leaves empty are cut off.
 */
class QuickPicksRowHolder(
    parent: ViewGroup,
    kit: ShelfKit,
    sizes: CardSizes,
    listener: CardListener,
    bleedPx: Int = 0,
    val rows: Int = CardSizes.ROWS_PER_COLUMN,
) : CarouselRowHolder(parent, kit, sizes, CardKind.ROW, StartPagerSnapHelper(), bleedPx, sizes.quickPicksHeight(rows)) {

    val columns = QuickPicksAdapter(listener, sizes)

    init {
        list.adapter = columns
    }

    fun bind(key: String, items: List<QuickColumn>, interactive: Boolean) {
        columns.interactive = interactive
        if (switchTo(key)) {
            columns.submitList(null)
            columns.submitList(items) { putBack() }
        } else {
            val stay = stayAtStart()
            columns.submitList(items) { stay() }
        }
    }

    override fun setPlaying(song: Song?, running: Boolean) = columns.setPlaying(song, running)
}
