package com.fahadali.onemusic.ui.library.list

import android.content.res.Configuration
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.model.ROW_ART_PX
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.shelf.ShelfTitleView
import dev.oneuiproject.oneui.R as OuiR

/** What only the opened pages have among their rows: a shelf's heading, an album's head, Most played's cards. */
private val RecyclerView.ViewHolder.library: LibraryListAdapter? get() = bindingAdapter as? LibraryListAdapter

/** The heading of a shelf of cards ([LibraryItem.ShelfTitle]). */
class ShelfTitleHolder(parent: ViewGroup) : RecyclerView.ViewHolder(ShelfTitleView(parent.context, listSide = parent.paddingStart)) {
    private var shown: LibraryItem.ShelfTitle? = null

    init {
        (itemView as ShelfTitleView).onMore = { shown?.let { library?.takeUnless(LibraryListAdapter::selecting)?.listener?.onShelfMore(it) } }
    }

    fun bind(item: LibraryItem.ShelfTitle) {
        shown = item
        (itemView as ShelfTitleView).bind(
            item.label, item.more, itemView.context.getString(R.string.ytm_show_all_description, item.label), first = bindingAdapterPosition == 0,
        )
    }
}

/** An album over its songs on its artist's page ([LibraryItem.AlbumHead]): a tap on the cover opens it. */
class AlbumHeadHolder(view: View) : RecyclerView.ViewHolder(view) {
    private val box: View = view.findViewById(R.id.head_art_box)
    private val art: ImageView = view.findViewById(R.id.head_art)
    private val words: View = view.findViewById(R.id.head_words)
    private val title: TextView = view.findViewById(R.id.head_title)
    private val line: TextView = view.findViewById(R.id.head_line)
    private var album: LibraryGroup? = null
    private var boundUri: String? = null

    init {
        Artwork.styleBox(box, view.resources.getDimension(R.dimen.track_art_radius), view.resources.getDimensionPixelSize(R.dimen.art_outline))
        Press.button(box)
        Chips.asButton(box)
        box.setOnClickListener { album?.let { library?.takeUnless(LibraryListAdapter::selecting)?.listener?.onGroup(it, box) } }
    }

    fun bind(item: LibraryItem.AlbumHead) {
        album = item.album
        val year = item.album.year?.toString()
        title.text = item.album.title
        line.text = year
        line.isVisible = year != null
        words.contentDescription = if (year == null) item.album.title else itemView.context.getString(R.string.row_description, item.album.title, year)
        box.contentDescription = itemView.context.getString(R.string.page_open_artist, item.album.title)
        val uri = item.album.artUri
        if (boundUri != uri || (uri != null && art.drawable == null)) {
            boundUri = uri
            art.setImageDrawable(null)
            Artwork.load(art, uri, sizePx = maxOf(ROW_ART_PX, itemView.resources.getDimensionPixelSize(R.dimen.album_head_art)))
        }
    }
}

/**
 * Most played's cards over its songs ([LibraryItem.TopCards]): whom the listener plays most, and which album, side by side. As wide as half a
 * phone's screen, a quarter of an unfolded one's, a fifth of it sideways, less the space round them. They stand back while songs are selected.
 */
class TopCardsHolder(private val parent: ViewGroup) : RecyclerView.ViewHolder(LinearLayout(parent.context)) {

    private val roomy = parent.resources.configuration.smallestScreenWidthDp >= ROOMY_FROM_DP
    private val outer = dp(if (roomy) 24f else 20f)
    private val inner = dp(if (roomy) 24f else 12f)
    private val cards: List<Card>

    init {
        val row = itemView as LinearLayout
        row.orientation = LinearLayout.HORIZONTAL
        row.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT).apply {
            topMargin = row.resources.getDimensionPixelSize(R.dimen.top_card_over)
            marginStart = outer - parent.paddingStart
            marginEnd = outer - parent.paddingEnd
        }
        val inflater = LayoutInflater.from(parent.context)
        cards = List(MOST) { i ->
            val view = inflater.inflate(R.layout.item_top_card, row, false)
            row.addView(view)
            if (i > 0) view.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = inner }
            Card(view)
        }
    }

    private fun dp(value: Float) = ThemeColors.dp(parent.context, value).toInt()

    fun bind(item: LibraryItem.TopCards, selecting: Boolean) {
        val width = cardWidth(parent.width.takeIf { it > 0 } ?: parent.resources.displayMetrics.widthPixels)
        cards.forEachIndexed { i, card ->
            card.view.updateLayoutParams { this.width = width }
            card.bind(item.cards.getOrNull(i), width)
        }
        bindSelecting(selecting)
    }

    private fun cardWidth(page: Int): Int {
        val now = parent.resources.configuration
        val count = if (now.smallestScreenWidthDp < LARGE_FROM_DP) 2 else if (now.orientation == Configuration.ORIENTATION_LANDSCAPE) 5 else 4
        return (page - 2 * outer - (count - 1) * inner) / count
    }

    fun bindSelecting(selecting: Boolean) {
        itemView.alpha = if (selecting) QUIET_ALPHA else 1f
        cards.forEach { it.view.isEnabled = !selecting }
    }

    private inner class Card(val view: View) {
        private val art: ImageView = view.findViewById(R.id.top_card_art)
        private val glyph: ImageView = view.findViewById(R.id.top_card_glyph)
        private val label: TextView = view.findViewById(R.id.top_card_label)
        private val name: TextView = view.findViewById(R.id.top_card_name)
        private var card: LibraryItem.TopCard? = null
        private var boundUri: String? = null

        init {
            val box = view.findViewById<View>(R.id.top_card_box)
            Artwork.styleBox(box, view.resources.getDimension(R.dimen.tile_radius), view.resources.getDimensionPixelSize(R.dimen.art_outline))
            view.foreground = ThemeColors.roundedRipple(view.context, PRESS_RADIUS_DP)
            Chips.asButton(view)
            view.setOnClickListener { from -> card?.let { library?.listener?.onTopCard(it, from) } }
        }

        fun bind(item: LibraryItem.TopCard?, width: Int) {
            card = item
            view.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
            if (item == null) return
            label.text = item.label
            name.text = item.name
            view.contentDescription = view.context.getString(R.string.row_description, item.label, item.name)
            glyph.setImageResource(if (item.kind == GroupKind.ARTIST) OuiR.drawable.ic_oui_contact_outline else R.drawable.ic_album_outline)
            if (boundUri != item.art || (item.art != null && art.drawable == null)) {
                boundUri = item.art
                art.setImageDrawable(null)
                Artwork.load(art, item.art, sizePx = width)
            }
        }
    }

    private companion object {
        const val MOST = 2
        const val ROOMY_FROM_DP = 500
        const val LARGE_FROM_DP = 600
        const val QUIET_ALPHA = 0.4f
        const val PRESS_RADIUS_DP = 12f
    }
}
