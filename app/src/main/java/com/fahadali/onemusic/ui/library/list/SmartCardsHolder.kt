package com.fahadali.onemusic.ui.library.list

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.CARD_ART_PX
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.shelf.NestedScrollGuard
import com.fahadali.onemusic.ui.shelf.ShelfScrollStates
import kotlin.math.roundToInt

/**
 * The smart playlists over the Playlists tab's rows: cards side by side in a row that scrolls sideways and runs to the screen's edges,
 * two of them and a little of the third to a phone's screen ([width], One UI 9.5's measure). A tap opens the playlist, a long press its
 * menu. While playlists are being selected the cards stand back.
 */
@SuppressLint("NotifyDataSetChanged")
class SmartCardsHolder(parent: ViewGroup) : RecyclerView.ViewHolder(NestedScrollGuard(parent.context)) {

    private val row = RecyclerView(parent.context)
    private val layout = object : LinearLayoutManager(parent.context, HORIZONTAL, false) {
        override fun canScrollHorizontally() = !quiet && super.canScrollHorizontally()
    }
    private val cards = Cards()
    private val density = parent.resources.displayMetrics.density
    private var owner: LibraryListAdapter? = null
    private var shown: List<LibraryItem.PlaylistRow> = emptyList()
    private var cardWidth = 0

    /** The row's width: its own is not known yet the first time its cards are placed. */
    private var rowWidth = parent.width
    private var quiet = false

    init {
        val guard = itemView as NestedScrollGuard
        guard.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT).apply {
            marginStart = -parent.paddingStart
            marginEnd = -parent.paddingEnd
        }
        guard.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        row.layoutManager = layout
        row.adapter = cards
        row.itemAnimator = null
        row.isNestedScrollingEnabled = false
        row.overScrollMode = View.OVER_SCROLL_NEVER
        row.addItemDecoration(Gaps())
        cardWidth = width(parent.width, density)
        row.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val now = width(right - left, density)
            if (rowWidth != right - left) {
                rowWidth = right - left
                row.post { row.invalidateItemDecorations() }
            }
            if (right - left != oldRight - oldLeft && now != cardWidth) row.post {
                cardWidth = now
                cards.notifyDataSetChanged()
            }
        }
    }

    fun bind(item: LibraryItem.Cards, owner: LibraryListAdapter) {
        this.owner = owner
        if (shown != item.rows) {
            shown = item.rows
            cards.notifyDataSetChanged()
            owner.shelfKit.scrolls.putBack(KEY, layout)
        }
        bindSelecting(owner.selecting)
    }

    /** Where the row stands, for when it comes back on screen. */
    fun remember(scrolls: ShelfScrollStates) = scrolls.remember(KEY, layout)

    fun bindSelecting(selecting: Boolean) {
        quiet = selecting
        itemView.alpha = if (selecting) QUIET_ALPHA else 1f
        itemView.importantForAccessibility = if (selecting) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private inner class Cards : RecyclerView.Adapter<Card>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Card(LayoutInflater.from(parent.context).inflate(R.layout.item_library_card, parent, false))

        override fun onBindViewHolder(holder: Card, position: Int) = holder.bind(shown[position])
    }

    private inner class Card(view: View) : RecyclerView.ViewHolder(view) {
        private val art: ImageView = view.findViewById(R.id.card_art)
        private val title: TextView = view.findViewById(R.id.card_title)
        private val count: TextView = view.findViewById(R.id.card_count)
        private var bound: LibraryItem.PlaylistRow? = null
        private var boundUri: String? = null

        init {
            val box: View = view.findViewById(R.id.card_art_box)
            Artwork.styleBox(box, view.resources.getDimension(R.dimen.tile_radius), view.resources.getDimensionPixelSize(R.dimen.art_outline))
            val highlight = ThemeColors.attr(view.context, androidx.appcompat.R.attr.colorControlHighlight)
            // The press shows on the cover alone, under its hairline.
            box.foreground = LayerDrawable(arrayOf(RippleDrawable(ColorStateList.valueOf(highlight), null, ColorDrawable(Color.BLACK)), box.foreground))
            view.setOnClickListener { bound?.takeUnless { quiet }?.let { owner?.listener?.onPlaylist(it) } }
            view.setOnLongClickListener { anchor ->
                val playlist = bound?.takeUnless { quiet } ?: return@setOnLongClickListener false
                owner?.listener?.onMore(playlist, anchor)
                true
            }
        }

        fun bind(playlist: LibraryItem.PlaylistRow) {
            bound = playlist
            if (itemView.layoutParams.width != cardWidth) itemView.layoutParams = itemView.layoutParams.apply { width = cardWidth }
            title.text = playlist.title
            count.text = playlist.count
            itemView.contentDescription = itemView.context.getString(R.string.row_description, playlist.title, playlist.count)
            val uri = playlist.arts.firstOrNull()
            if (boundUri != uri || (uri != null && art.drawable == null)) {
                boundUri = uri
                art.setImageDrawable(null)
                Artwork.load(art, uri, sizePx = CARD_ART_PX)
            }
        }
    }

    /** The first card's distance from the screen's edge, and from one card to the next. */
    private inner class Gaps : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            val at = parent.getChildAdapterPosition(view)
            if (at == RecyclerView.NO_POSITION) return
            val phone = GridSpans.phone((rowWidth / density).toInt())
            val side = px(if (phone) SIDE_DP else WIDE_SIDE_DP)
            val start = if (at == 0) side else px(if (phone) GAP_DP else WIDE_GAP_DP)
            val end = if (at == cards.itemCount - 1) side else 0
            if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) outRect.set(end, 0, start, 0) else outRect.set(start, 0, end, 0)
        }

        private fun px(dp: Int) = (dp * density).roundToInt()
    }

    companion object {
        private const val KEY = "smart playlists"
        private const val QUIET_ALPHA = 0.4f
        private const val SIDE_DP = 20
        private const val GAP_DP = 12
        private const val PEEK_DP = 32
        private const val WIDE_SIDE_DP = 24
        private const val WIDE_GAP_DP = 16

        /**
         * How wide a card is in a row [rowPx] wide: up to 480dp two to the screen with 32dp left at its end, for the next one to show in;
         * wider, as wide as an album of the grid there.
         */
        fun width(rowPx: Int, density: Float): Int {
            val row = rowPx / density
            val spans = GridSpans.albums(row.toInt())
            val free = if (GridSpans.phone(row.toInt())) row - SIDE_DP - PEEK_DP - (spans - 1) * GAP_DP else row - 2 * WIDE_SIDE_DP - (spans - 1) * WIDE_GAP_DP
            return (free / spans * density).toInt().coerceAtLeast(0)
        }
    }
}
