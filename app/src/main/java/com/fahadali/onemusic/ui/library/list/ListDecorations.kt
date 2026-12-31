package com.fahadali.onemusic.ui.library.list

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import androidx.annotation.DimenRes
import androidx.core.graphics.withTranslation
import androidx.core.view.children
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import dev.oneuiproject.oneui.utils.ItemDecorRule
import dev.oneuiproject.oneui.utils.SemItemDecoration
import kotlin.math.roundToInt

/**
 * A library list's dividers (between two rows of one group, from the row's text to 22dp before the screen's edge) and rounded group ends
 * (against the header, the headings and the end gap), drawn over the rows: each row paints the group colour, which hid dividers drawn
 * under it. Grids have no groups: their tiles stand on the page. [picker]: the rows start nearer the edge ([LibraryListAdapter]).
 */
class ListDividers(ctx: Context, private val adapter: LibraryListAdapter, picker: Boolean = false) : SemItemDecoration(
    ctx,
    dividerRule = ItemDecorRule.SELECTED { adapter.dividerBelow(it.bindingAdapterPosition) },
    subHeaderRule = ItemDecorRule.NONE,
) {
    private val res = ctx.resources
    private val margin = px(R.dimen.list_side_margin)

    /** Where a row's text begins, from the list's start: after its cover, or after an album song's number. */
    private val afterCover = px(if (picker) R.dimen.picker_row_side else R.dimen.track_row_padding_start) + px(R.dimen.track_art) + px(R.dimen.track_art_gap)
    private val afterNumber = px(R.dimen.number_column) + margin

    /** How far the rows have moved over for their check boxes: from 0, where they rest, to 1. */
    var over = 0f

    /** The list is [width] wide: its dividers stop 22dp from the screen's edge, in a very narrow one half as far. */
    fun fit(width: Int) {
        val inset = px(R.dimen.list_divider_side)
        setDividerInsetEnd((if (width <= NARROW_DP * res.displayMetrics.density) inset / 2 else inset) - margin)
    }

    override fun onDraw(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) = Unit

    override fun onDrawOver(canvas: Canvas, recyclerView: RecyclerView, state: RecyclerView.State) {
        var alike = true
        var start = -1
        for (row in recyclerView.children) {
            if (row.translationY != 0f || row.alpha < 1f) alike = false
            val holder = recyclerView.getChildViewHolder(row)
            if (!adapter.dividerBelow(holder.bindingAdapterPosition)) continue
            val own = startOf(holder)
            if (start >= 0 && own != start) alike = false
            start = own
        }
        if (start < 0) return
        if (alike) {
            setDividerInsetStart(start)
            return super.onDraw(canvas, recyclerView, state)
        }
        // The library draws every divider alike and where its row will be: while rows glide there or fade in, and where an album's songs
        // stand among others, each one's is drawn as its row is.
        for (row in recyclerView.children) {
            val end = row.bottom.toFloat()
            setDividerInsetStart(startOf(recyclerView.getChildViewHolder(row)))
            canvas.withTranslation(0f, row.translationY) {
                clipRect(0f, end, recyclerView.width.toFloat(), end + DIVIDER_ROOM)
                val layer = if (row.alpha < 1f) saveLayerAlpha(0f, end, recyclerView.width.toFloat(), end + DIVIDER_ROOM, (row.alpha * 255).toInt()) else -1
                super.onDraw(this, recyclerView, state)
                if (layer >= 0) restoreToCount(layer)
            }
        }
    }

    private fun startOf(holder: RecyclerView.ViewHolder): Int =
        if (holder.itemViewType == LibraryListAdapter.TYPE_NUMBERED_SONG) afterNumber + (over * px(R.dimen.number_select_shift)).toInt()
        else afterCover + (over * px(R.dimen.row_select_shift)).toInt()

    private fun px(@DimenRes id: Int) = res.getDimensionPixelSize(id)

    private companion object {
        /** More than a divider is high, less than any row. */
        const val DIVIDER_ROOM = 8f

        /** A list this wide or less is a narrow one. */
        const val NARROW_DP = 250
    }
}

/**
 * The space round grid tiles, One UI 9.5's for covers: on a list up to 480dp wide they keep 20dp from the screen's edges, 12 between two
 * and 30 under their words; on a wider one 24, 16 and 34. Every column is equally wide. Full-width items (the header, headings) get none.
 * [marginPx]: what the list keeps in from the edges by itself.
 */
class TileSpacing(private val density: Float, private val marginPx: Int) : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val lp = view.layoutParams as? GridLayoutManager.LayoutParams ?: return
        val spans = (parent.layoutManager as? GridLayoutManager)?.spanCount ?: return
        if (spans <= 1 || lp.spanSize != 1 || lp.spanIndex < 0) return
        val phone = GridSpans.phone((parent.width / density).toInt())
        val side = px(if (phone) 20 else 24) - marginPx
        val gap = px(if (phone) 12 else 16)
        // Every tile gives up the same width, so they stay equal: the gaps between them and the sides are shared out.
        val each = (2 * side + (spans - 1) * gap) / spans
        val start = side + lp.spanIndex * (gap - each)
        val end = each - start
        val under = px(if (phone) 30 else 34)
        if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) outRect.set(end, 0, start, under) else outRect.set(start, 0, end, under)
    }

    private fun px(dp: Int): Int = (dp * density).roundToInt()
}

/** How many grid columns a list [widthDp] wide has. */
object GridSpans {
    /** Whether a list that wide is laid out as a phone's. */
    fun phone(widthDp: Int): Boolean = widthDp <= 480

    /** Covers, as One UI 9.5's music has them. */
    fun albums(widthDp: Int): Int = when {
        phone(widthDp) -> 2
        widthDp < 960 -> 4
        else -> 6
    }

    /** Circles, which can be smaller. */
    fun artists(widthDp: Int): Int = when {
        widthDp >= 840 -> 6
        widthDp >= 600 -> 5
        widthDp >= 480 -> 4
        else -> 3
    }
}
