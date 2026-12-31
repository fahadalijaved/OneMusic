package com.fahadali.onemusic.ui.shelf

import android.os.Bundle
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.common.BarOnScroll
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.ui.common.SteadyGridLayoutManager
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.common.glideToTop

/**
 * A page's list of shelves ([PageItem] rows), set up for smooth scrolling: stable ids and diffs off the main thread
 * ([ShelfPageAdapter]), no change animations, card sizes fixed from the list's width before its first row is made, the carousels'
 * shared pool ([kit]). [grid]: grid cells ([PageItem.Cell]) sit side by side (Show all); every other row spans the list.
 *
 * Should the list's width change (a window resized without being made again), the rows are made again at the new sizes.
 * [onEnd]: the last rows came on screen (a page that loads more asks for the next part).
 */
class ShelfList(
    val list: RecyclerView,
    private val listener: PageListener,
    val kit: ShelfKit,
    private val grid: Boolean = false,
    private val onEnd: () -> Unit = {},
) {
    var adapter: ShelfPageAdapter = ShelfPageAdapter(listener, kit, CardSizes.of(list))
        private set
    private val layout = SteadyGridLayoutManager(list.context, spansOf(adapter.sizes))
    private var items: List<PageItem> = emptyList()
    private var playing: Song? = null
    private var running = false

    init {
        layout.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = if (adapter.isFullWidth(position)) layout.spanCount else 1
        }
        list.dissolveAtEnds(underBar = true)
        BarOnScroll.on(list)
        list.layoutManager = layout
        list.adapter = adapter
        list.itemAnimator = null
        list.setHasFixedSize(true)
        if (grid) list.addItemDecoration(GridInsets { adapter })
        list.addItemDecoration(RankLines(list.context) { adapter })
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val last = layout.findLastVisibleItemPosition()
                if (last != RecyclerView.NO_POSITION && last >= adapter.itemCount - END_ROWS) onEnd()
            }
        })
        list.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft && right - left > 0) list.post { resize() }
        }
    }

    /** Shows [rows] (diffed against what is on screen; [done] once they show). */
    fun submit(rows: List<PageItem>, done: () -> Unit = {}) {
        val first = adapter.currentList.firstOrNull()?.id
        items = rows
        adapter.submitList(rows) {
            // At the top it stays there when rows come in over the first one (Explore's new releases, after its chart).
            if (first != null && rows.isNotEmpty() && rows[0].id != first && !list.canScrollVertically(-1)) layout.scrollToPositionWithOffset(0, 0)
            done()
            place?.takeIf { it[0] < rows.size && rows.size > PLACE_ROWS }?.let {
                place = null
                layout.scrollToPositionWithOffset(it[0], it[1])
            }
            // The list's end on screen as it comes (a short page): the next part at once.
            val last = layout.findLastVisibleItemPosition()
            if (rows.isNotEmpty() && last >= rows.size - END_ROWS) onEnd()
        }
    }

    fun setPlaying(song: Song?, running: Boolean) {
        playing = song
        this.running = running
        adapter.setPlaying(song, running)
    }

    /** The room left at the list's bottom (the mini player and the gesture bar). */
    fun setBottomRoom(room: Int) {
        if (list.paddingBottom != room) list.updatePadding(bottom = room)
    }

    /** The room left at the list's top (the main screen's header over it). The list stays where it is under it. */
    fun setTopRoom(room: Int) = layout.setTopRoom(list, room)

    /** Back to the first row. */
    fun scrollToTop() = list.glideToTop()

    fun saveState(out: Bundle) {
        adapter.rememberScrolls()
        kit.scrolls.save(out)
    }

    /** [saveState] with the list's own place, for a page that is made again whole (folding); null before it has rows. */
    fun savePlace(): Bundle? {
        val first = layout.findFirstVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION } ?: return null
        val top = (layout.findViewByPosition(first)?.top ?: 0) - list.paddingTop
        return Bundle().also {
            saveState(it)
            it.putIntArray(KEY_PLACE, intArrayOf(first, top))
        }
    }

    private var place: IntArray? = null

    /** Goes back to [savePlace]'s place once the rows are there. */
    fun restorePlace(from: Bundle?) {
        place = from?.getIntArray(KEY_PLACE)
    }

    private fun resize() {
        val sizes = CardSizes.of(list)
        if (sizes.viewportPx == adapter.sizes.viewportPx) return
        adapter.rememberScrolls()
        val next = ShelfPageAdapter(listener, kit, sizes)
        layout.spanCount = spansOf(sizes)
        adapter = next
        // A new adapter, not a swap: a swap keeps the rows made at the old sizes in the list's pool and binds them again.
        list.adapter = next
        // The rows on screen gave their cards back to the shared pool as they went: none made at the old sizes is reused.
        list.recycledViewPool.clear()
        kit.pool.clear()
        next.setPlaying(playing, running)
        next.submitList(items)
    }

    private fun spansOf(sizes: CardSizes) = if (grid) sizes.gridSpans else 1

    private companion object {
        /** Rows from the end at which more is asked for. */
        const val END_ROWS = 3

        const val KEY_PLACE = "shelves:place"

        /** Fewer rows than this are the page still loading. */
        const val PLACE_ROWS = 3
    }
}
