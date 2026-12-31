package com.fahadali.onemusic.ui.library.list

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.model.CARD_ART_PX
import com.fahadali.onemusic.engine.model.ROW_ART_PX
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.ListDiffer
import com.fahadali.onemusic.ui.common.DownloadRingDrawable
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.capTextScale
import com.fahadali.onemusic.ui.downloads.CollectionDownload
import com.fahadali.onemusic.ui.downloads.DownloadMark
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.PageDownloads
import com.fahadali.onemusic.ui.downloads.RowBadge
import com.fahadali.onemusic.ui.downloads.StorageBar
import com.fahadali.onemusic.ui.oneui95.Press
import com.fahadali.onemusic.ui.shelf.CarouselRowHolder
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardListener
import com.fahadali.onemusic.ui.shelf.CardSizes
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shelf.ShelfKit
import com.fahadali.onemusic.ui.shelf.ShelfRowHolder
import dev.oneuiproject.oneui.utils.SearchHighlighter
import dev.oneuiproject.oneui.design.R as DesignR
import dev.oneuiproject.oneui.R as OuiR

/**
 * The rows of a library list ([ListModel]). The model comes built (texts written, sections cut); the difference to what shows is
 * worked out off the main thread and only then applied, and rows have stable ids. The song playing now is set apart ([setPlaying])
 * and changes only the row it leaves and the row it reaches, never the whole list.
 *
 * Selection mode ([setSelection]) shows a check box on every row that can be selected; entering and leaving it slides the rows on
 * screen over (a payload, no new views) and binds the others as they come. Where rows can be reordered ([reorder]) they show a drag
 * handle; a drag moves rows here at once ([move]) and models that arrive meanwhile wait until the drag ends ([endDrag]).
 *
 * View holders work with whichever library adapter they are bound to, so the tabs can share one pool of them.
 */
class LibraryListAdapter(
    var listener: Listener,
    /** The rows are there to be picked (Add to playlist): names without More options or what stands at a row's end. */
    private val picker: Boolean = false,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    /** What the list's rows and buttons do. */
    interface Listener {
        /** A song row was tapped. */
        fun onSong(item: LibraryItem.SongRow)

        /** An album, artist or folder row or tile was tapped. */
        fun onGroup(group: LibraryGroup, view: View)

        /** A row's More options button was tapped (a shelf's tile: long-pressed). */
        fun onMore(item: LibraryItem, anchor: View)

        /** The sort button was tapped. */
        fun onSort(anchor: View)

        /** Shuffle ([shuffle]) or Play was tapped. */
        fun onPlayAll(shuffle: Boolean)

        /** A playlist row was tapped. */
        fun onPlaylist(row: LibraryItem.PlaylistRow) = Unit

        /** A folder on the way to the open one was tapped (its key null: all folders). */
        fun onPathPart(part: LibraryItem.PathBar.Part) = Unit

        /** New playlist was tapped. */
        fun onNewPlaylist() = Unit

        /** The queue or the favourites was tapped, among the places songs can go. */
        fun onPlace(place: LibraryItem.PlaceRow.Place) = Unit

        /** Add to playlist's New YouTube Music playlist was tapped. */
        fun onNewOnlinePlaylist(row: LibraryItem.NewOnlinePlaylistRow) = Unit

        /** A row was long-pressed: selection mode starts with it (true when taken). */
        fun onLongPress(item: LibraryItem, view: View): Boolean = false

        /** A row was tapped while selecting: it goes in or out of the selection. */
        fun onToggle(item: LibraryItem) = Unit

        /** A row's drag handle was touched. */
        fun onStartDrag(holder: RecyclerView.ViewHolder) = Unit

        /** A recent search was tapped. */
        fun onRecent(item: LibraryItem.Recent) = Unit

        /** A recent search's remove button was tapped. */
        fun onRemoveRecent(item: LibraryItem.Recent) = Unit

        /** The word or the arrow at a heading's end was tapped (Clear all). */
        fun onSectionAction(item: LibraryItem.SectionAction) = Unit

        /** A status line's button (the YouTube Music section's Retry). */
        fun onStatusAction(item: LibraryItem.Status) = Unit

        /** An online page's Play, Shuffle or Play radio. */
        fun onPageButton(button: PageButton) = Unit

        /** One of an online page's smaller actions ([anchor]: its view, for a menu). */
        fun onPageAction(action: PageAction, anchor: View) = Unit

        /** A shelf's card that is not the phone's own album or artist (a YouTube Music page or song). */
        fun onCard(card: ShelfCard, view: View) = Unit

        /** Such a card was long-pressed. */
        fun onCardMore(card: ShelfCard, anchor: View) = Unit

        /** A suggestion was tapped (searched for), or its arrow ([fill]: put in the field only). */
        fun onSuggestion(item: LibraryItem.Suggestion, fill: Boolean) = Unit

        /** A Browse row was tapped. */
        fun onLink(item: LibraryItem.Link) = Unit

        /** The heading of a shelf that has a page with all of it was tapped. */
        fun onShelfMore(item: LibraryItem.ShelfTitle) = Unit

        /** One of Most played's cards was tapped. */
        fun onTopCard(card: LibraryItem.TopCard, view: View) = Unit

        /** A YouTube Music album, artist or playlist row was tapped. */
        fun onOnline(row: LibraryItem.OnlineRow) = Unit

        /** The top result was tapped, or its Play ([play]). */
        fun onTopResult(item: LibraryItem.TopResult, play: Boolean) = Unit

        /** A download in progress: its ring was tapped (pause or resume; a failed one, retry), or long-pressed ([more]: its menu). */
        fun onTransfer(item: LibraryItem.SongRow, anchor: View, more: Boolean) = Unit

        /** The storage card's error row ([free]: open Android's storage page) or its Download settings row. */
        fun onStorageAction(free: Boolean) = Unit

        /** A header's Download button ([LibraryItem.Header.download]). */
        fun onHeaderDownload(header: LibraryItem.Header, anchor: View) = Unit
    }

    /** What the list's shelves share (the Activity's pool of cards, where each was scrolled to). */
    var shelfKit: ShelfKit = ShelfKit()

    /** The list as it shows now (its last diff applied). */
    var model: ListModel = ListModel.EMPTY
        private set

    /** The items in the order they show (a drag reorders them before the model follows). */
    var items: List<LibraryItem> = emptyList()
        private set

    /** The id ([com.fahadali.onemusic.engine.model.Song.videoId]) of the song playing now, if it is in the list. */
    var playingId: String? = null
        private set

    /** It plays now, not only stands there paused. */
    private var playingNow = false

    /** Selection mode is on. */
    var selecting = false
        private set

    /** The downloads' badges the rows show ([setDownloads]); none until the list follows them. */
    var downloads: DownloadMarks = DownloadMarks.EMPTY
        private set

    /** The selected rows' ids. */
    var selected: Set<Long> = emptySet()
        private set

    /** Rows show their drag handle while selecting. */
    var reorder = false
        private set

    /**
     * The words typed on the search page: rows mark them in their titles and lines (One UI's search mark). Null elsewhere. Set it
     * before the model it belongs to is submitted.
     */
    var highlight: String? = null

    private var shownHighlight: String? = null
    private var playingAt = RecyclerView.NO_POSITION
    private var generation = 0
    private var dragging = false
    private var waiting: Pair<ListModel, () -> Unit>? = null

    init {
        setHasStableIds(true)
    }

    /** Shows [next]; [done] runs once the list has taken it (its diff worked out off the main thread). */
    @SuppressLint("NotifyDataSetChanged")
    fun submit(next: ListModel, done: () -> Unit = {}) {
        if (dragging) {
            waiting = next to done
            return
        }
        waiting = null
        val gen = ++generation
        val old = items
        val new = next.items
        // A new sort, direction, view or filter reorders the whole list: a diff would find almost nothing in common and take
        // seconds on a big library. Stable ids keep taking it whole cheap.
        if (old.isEmpty() || new.isEmpty() || next.layoutKey != model.layoutKey) {
            take(next)
            shownHighlight = highlight
            notifyDataSetChanged()
            done()
            return
        }
        DIFFER.execute {
            // Moves are worth finding only in short lists (a playlist's own order); on long ones they cost more than they show.
            val result = DiffUtil.calculateDiff(Callback(old, new), old.size + new.size <= MOVES_UP_TO)
            MAIN.post {
                if (gen != generation || dragging) return@post
                take(next)
                result.dispatchUpdatesTo(this)
                // Rows the diff kept as they were still mark the words typed before.
                if (shownHighlight != highlight) {
                    shownHighlight = highlight
                    if (itemCount > 0) notifyItemRangeChanged(0, itemCount, HIGHLIGHT_CHANGED)
                }
                done()
            }
        }
    }

    private fun take(next: ListModel) {
        items = next.items
        model = next
        playingAt = playingId?.let { next.songPositions[it] } ?: RecyclerView.NO_POSITION
    }

    /** The song playing now changed: only its old and new rows are bound again. */
    fun setPlaying(id: String?, running: Boolean = false) {
        if (id == playingId && running == playingNow) return
        playingId = id
        playingNow = running
        val old = playingAt
        playingAt = id?.takeIf { !dragging }?.let { model.songPositions[it] } ?: RecyclerView.NO_POSITION
        if (old != RecyclerView.NO_POSITION && old != playingAt && old < itemCount) notifyItemChanged(old, PLAYING_CHANGED)
        if (playingAt != RecyclerView.NO_POSITION && playingAt < itemCount) notifyItemChanged(playingAt, PLAYING_CHANGED)
    }

    /**
     * Selection mode [on] or off, with [ids] selected and [reorder] (drag handles). Rows whose state changed are bound again with a
     * payload (no new views): all rows when the mode changes (they slide), the toggled ones otherwise.
     */
    fun setSelection(on: Boolean, ids: Set<Long>, reorder: Boolean) {
        val handles = reorder && on
        val modeChanged = on != selecting || handles != this.reorder
        val before = selected
        selecting = on
        selected = ids
        this.reorder = handles
        if (modeChanged) {
            if (itemCount > 0) notifyItemRangeChanged(0, itemCount, SELECTION_MODE)
            return
        }
        if (before == ids) return
        val changed = (before - ids) + (ids - before)
        items.forEachIndexed { i, item -> if (item.id in changed) notifyItemChanged(i, SELECTION_CHANGED) }
    }

    /**
     * The downloads changed: only the rows whose badge (a song's, an album's or playlist's) or Download button changed are bound again,
     * with a payload that touches the badge alone (no new views, no measuring).
     */
    fun setDownloads(marks: DownloadMarks) {
        if (marks === downloads) return
        val old = downloads
        downloads = marks
        if (dragging) return
        items.forEachIndexed { i, item ->
            val before = downloadState(item, old) ?: return@forEachIndexed
            if (before != downloadState(item, marks)) notifyItemChanged(i, DOWNLOAD_CHANGED)
        }
    }

    /** A row was moved without a drag: the new order is to be kept. */
    var onMoved: (() -> Unit)? = null

    /** A dragged row moved from [from] to [to], within its group only: true when it moved. */
    fun move(from: Int, to: Int): Boolean {
        if (from == to || from !in items.indices || to !in items.indices) return false
        val a = items[from]
        val b = items[to]
        val ok = (a is LibraryItem.SongRow && b is LibraryItem.SongRow) ||
            (a is LibraryItem.PlaylistRow && a.playlistId != null && b is LibraryItem.PlaylistRow && b.playlistId != null)
        if (!ok) return false
        dragging = true
        items = items.toMutableList().apply { add(to, removeAt(from)) }
        notifyItemMoved(from, to)
        return true
    }

    /** The drag ended: a model that came meanwhile is shown now (diffed against the dragged order). */
    fun endDrag() {
        if (!dragging) return
        dragging = false
        generation++
        waiting?.let { (next, done) -> submit(next, done) }
    }

    /** Whether the item at [position] is on the page colour between groups (the header, a heading, a shelf, the end gap). */
    fun isBetweenGroups(position: Int): Boolean {
        if (position !in items.indices) return false
        val item = items[position]
        return item is LibraryItem.Header || item is LibraryItem.Section || item === LibraryItem.End ||
            item is LibraryItem.Shelf || item is LibraryItem.Caption || item is LibraryItem.SectionAction ||
            item is LibraryItem.PageActions || item is LibraryItem.ShelfTitle || item is LibraryItem.AlbumHead || item is LibraryItem.TopCards ||
            item is LibraryItem.PathBar || item is LibraryItem.Cards || item is LibraryItem.Nothing
    }

    /** Whether a divider goes under the words at [position]: it starts where they do ([SearchFragment][com.fahadali.onemusic.ui.search.SearchFragment]). */
    fun wordsDividerBelow(position: Int): Boolean {
        val next = items.getOrNull(position + 1) ?: return false
        return items[position] is LibraryItem.Suggestion && isRow(next)
    }

    /** Whether a divider goes under the row at [position]: the next item is a row of the same group. Recent searches have none. */
    fun dividerBelow(position: Int): Boolean {
        if (position !in 0 until items.size - 1) return false
        val a = items[position]
        val b = items[position + 1]
        if (a is LibraryItem.Recent || a is LibraryItem.Suggestion) return false
        return (isRow(a) && isRow(b) && b !is LibraryItem.Spinner) || joinsStorage(a, b)
    }

    /** Whether the item at [position] spans the whole width of a grid (all but tiles). */
    fun isFullWidth(position: Int): Boolean = position !in items.indices || items[position] !is LibraryItem.Tile

    private fun isRow(item: LibraryItem) =
        item is LibraryItem.SongRow || item is LibraryItem.GroupRow || item is LibraryItem.PlaylistRow || item is LibraryItem.NewPlaylistRow ||
            item is LibraryItem.NewOnlinePlaylistRow || item is LibraryItem.PlaceRow ||
            item is LibraryItem.Recent || item is LibraryItem.Spinner || item is LibraryItem.Suggestion ||
            item is LibraryItem.Link || item is LibraryItem.OnlineRow

    fun getItem(position: Int): LibraryItem = items[position]

    /** The item at [position] draws on the group colour beside the storage card: hint rows under it share its group, with dividers. */
    private fun joinsStorage(a: LibraryItem, b: LibraryItem) =
        b is LibraryItem.Status && (a is LibraryItem.Storage || (a is LibraryItem.Status && model.items.any { it is LibraryItem.Storage }))

    override fun getItemCount(): Int = items.size

    override fun getItemId(position: Int): Long = items[position].id

    override fun getItemViewType(position: Int): Int = when (val item = items[position]) {
        is LibraryItem.Header -> TYPE_HEADER
        is LibraryItem.Section -> TYPE_SECTION
        is LibraryItem.SongRow -> when {
            item.transfer -> TYPE_TRANSFER
            item.number != null -> TYPE_NUMBERED_SONG
            else -> TYPE_SONG
        }
        is LibraryItem.Storage -> TYPE_STORAGE
        is LibraryItem.GroupRow -> when (item.group.kind) {
            GroupKind.ALBUM -> TYPE_ALBUM_ROW
            GroupKind.ARTIST -> TYPE_ARTIST_ROW
            GroupKind.FOLDER -> TYPE_FOLDER_ROW
            GroupKind.GENRE -> TYPE_GENRE_ROW
            GroupKind.COMPOSER -> TYPE_COMPOSER_ROW
        }
        is LibraryItem.Tile -> if (item.group.kind == GroupKind.ARTIST) TYPE_ARTIST_TILE else TYPE_ALBUM_TILE
        is LibraryItem.PlaylistRow -> if (item.count != null) TYPE_PLAYLIST_ROW else TYPE_COLLECTION_ROW
        LibraryItem.NewPlaylistRow -> TYPE_NEW_PLAYLIST
        is LibraryItem.PlaceRow -> if (item.place == LibraryItem.PlaceRow.Place.QUEUE) TYPE_QUEUE_PLACE else TYPE_FAVOURITES_PLACE
        is LibraryItem.NewOnlinePlaylistRow -> TYPE_NEW_ONLINE_PLAYLIST
        is LibraryItem.Shelf -> when (item.style) {
            CardKind.CIRCLE -> TYPE_SHELF_CIRCLE
            CardKind.WIDE -> TYPE_SHELF_WIDE
            else -> TYPE_SHELF
        }
        is LibraryItem.PageActions -> TYPE_PAGE_ACTIONS
        is LibraryItem.ShelfTitle -> TYPE_SHELF_TITLE
        is LibraryItem.AlbumHead -> TYPE_ALBUM_HEAD
        is LibraryItem.TopCards -> TYPE_TOP_CARDS
        is LibraryItem.Caption -> TYPE_CAPTION
        is LibraryItem.SectionAction -> TYPE_SECTION_ACTION
        is LibraryItem.Recent -> TYPE_RECENT
        is LibraryItem.Spinner -> TYPE_SPINNER
        is LibraryItem.Suggestion -> TYPE_SUGGESTION
        is LibraryItem.Link -> TYPE_LINK
        is LibraryItem.OnlineRow -> if (item.page.type == com.fahadali.onemusic.engine.youtube.model.BrowseType.ARTIST) TYPE_ONLINE_ARTIST_ROW else TYPE_ONLINE_ROW
        is LibraryItem.TopResult -> TYPE_TOP_RESULT
        is LibraryItem.Status -> TYPE_STATUS
        is LibraryItem.PathBar -> TYPE_PATH_BAR
        is LibraryItem.Cards -> TYPE_CARDS
        is LibraryItem.Nothing -> TYPE_NOTHING
        LibraryItem.End -> TYPE_END
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderHolder(inflater.inflate(R.layout.item_library_header, parent, false))
            TYPE_SECTION -> SectionHolder(inflater.inflate(R.layout.item_library_section, parent, false) as TextView)
            TYPE_SONG, TYPE_ALBUM_ROW, TYPE_ARTIST_ROW, TYPE_FOLDER_ROW, TYPE_GENRE_ROW, TYPE_COMPOSER_ROW, TYPE_COLLECTION_ROW, TYPE_ONLINE_ROW,
            TYPE_ONLINE_ARTIST_ROW -> RowHolder(inflater.inflate(R.layout.item_library_row, parent, false), viewType)
            TYPE_PLAYLIST_ROW, TYPE_NEW_PLAYLIST, TYPE_NEW_ONLINE_PLAYLIST, TYPE_QUEUE_PLACE, TYPE_FAVOURITES_PLACE ->
                RowHolder(inflater.inflate(R.layout.item_library_playlist_row, parent, false), viewType, picker)
            TYPE_NUMBERED_SONG -> RowHolder(inflater.inflate(R.layout.item_library_number_row, parent, false), viewType)
            TYPE_ALBUM_TILE -> TileHolder(inflater.inflate(R.layout.item_album_tile, parent, false), circle = false, CARD_ART_PX)
            TYPE_ARTIST_TILE -> TileHolder(inflater.inflate(R.layout.item_artist_tile, parent, false), circle = true, CARD_ART_PX)
            TYPE_SHELF -> ShelfHolder.create(parent, shelfKit, CardKind.SQUARE)
            TYPE_SHELF_CIRCLE -> ShelfHolder.create(parent, shelfKit, CardKind.CIRCLE)
            TYPE_SHELF_WIDE -> ShelfHolder.create(parent, shelfKit, CardKind.WIDE)
            TYPE_SHELF_TITLE -> ShelfTitleHolder(parent)
            TYPE_ALBUM_HEAD -> AlbumHeadHolder(inflater.inflate(R.layout.item_album_head, parent, false))
            TYPE_TOP_CARDS -> TopCardsHolder(parent)
            TYPE_PAGE_ACTIONS -> PageActionsHolder(inflater.inflate(R.layout.item_page_actions, parent, false))
            TYPE_CAPTION -> CaptionHolder(inflater.inflate(R.layout.item_library_caption, parent, false) as TextView)
            TYPE_SECTION_ACTION -> SectionActionHolder(inflater.inflate(R.layout.item_library_section_action, parent, false))
            TYPE_RECENT -> RecentHolder(inflater.inflate(R.layout.item_search_recent, parent, false))
            TYPE_SPINNER -> CardRowHolder(inflater.inflate(R.layout.item_search_spinner, parent, false))
            TYPE_SUGGESTION -> SuggestionHolder(inflater.inflate(R.layout.item_search_suggestion, parent, false))
            TYPE_LINK -> LinkHolder(inflater.inflate(R.layout.item_search_link, parent, false))
            TYPE_TOP_RESULT -> TopResultHolder(inflater.inflate(R.layout.item_search_top, parent, false))
            TYPE_STATUS -> StatusHolder(inflater.inflate(R.layout.item_search_status, parent, false))
            TYPE_PATH_BAR -> PathBarHolder(parent)
            TYPE_CARDS -> SmartCardsHolder(parent)
            TYPE_NOTHING -> NothingView.Holder(inflater.inflate(R.layout.item_library_nothing, parent, false))
            TYPE_TRANSFER -> TransferHolder(inflater.inflate(R.layout.item_download_row, parent, false))
            TYPE_STORAGE -> StorageBar.Holder(inflater.inflate(R.layout.downloads_storage_bar, parent, false)).also { holder ->
                holder.onAction = { free -> listenerOf(holder)?.onStorageAction(free) }
            }
            else -> EndHolder(
                View(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, resources.getDimensionPixelSize(R.dimen.space_l))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val item = items[position]
        when (holder) {
            is HeaderHolder -> holder.bind(item as LibraryItem.Header, selecting, downloads)
            is SectionHolder -> holder.bind(item as LibraryItem.Section)
            is RowHolder -> {
                holder.bind(item, playingId, highlight)
                holder.bindDownload(item, downloads)
                holder.bindSelection(this, item, animate = false)
            }
            is TransferHolder -> holder.bind(item as LibraryItem.SongRow)
            is StorageBar.Holder -> holder.bind((item as LibraryItem.Storage).card)
            is SectionActionHolder -> holder.bind(item as LibraryItem.SectionAction)
            is RecentHolder -> holder.bind(item as LibraryItem.Recent)
            is StatusHolder -> holder.bind(item as LibraryItem.Status)
            is SuggestionHolder -> holder.bind(item as LibraryItem.Suggestion, highlight)
            is LinkHolder -> holder.bind(item as LibraryItem.Link)
            is TopResultHolder -> holder.bind(item as LibraryItem.TopResult)
            is TileHolder -> {
                holder.bind(item as LibraryItem.Tile)
                holder.bindSelection(this, item)
            }
            is ShelfHolder -> holder.bind(item as LibraryItem.Shelf, this)
            is ShelfTitleHolder -> holder.bind(item as LibraryItem.ShelfTitle)
            is AlbumHeadHolder -> holder.bind(item as LibraryItem.AlbumHead)
            is TopCardsHolder -> holder.bind(item as LibraryItem.TopCards, selecting)
            is SmartCardsHolder -> holder.bind(item as LibraryItem.Cards, this)
            is PathBarHolder -> holder.bind(item as LibraryItem.PathBar, this)
            is NothingView.Holder -> holder.bind(item as LibraryItem.Nothing)
            is CaptionHolder -> holder.bind(item as LibraryItem.Caption)
            is PageActionsHolder -> {
                holder.bind(item as LibraryItem.PageActions, downloads)
                holder.bindSelecting(selecting)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty() ||
            payloads.any { it !== PLAYING_CHANGED && it !== SELECTION_CHANGED && it !== SELECTION_MODE && it !== DOWNLOAD_CHANGED }
        ) {
            return onBindViewHolder(holder, position)
        }
        val item = items[position]
        when (holder) {
            is RowHolder -> {
                if (PLAYING_CHANGED in payloads) holder.bindPlaying(item, playingId)
                if (DOWNLOAD_CHANGED in payloads) {
                    // A row's line changes with its download on the Downloads page only (its size once it lands).
                    if (item is LibraryItem.SongRow) holder.bindLine(item)
                    holder.bindDownload(item, downloads)
                }
                if (SELECTION_CHANGED in payloads || SELECTION_MODE in payloads) {
                    holder.bindSelection(this, item, animate = SELECTION_MODE in payloads)
                }
            }
            is TransferHolder -> if (DOWNLOAD_CHANGED in payloads) holder.bindProgress(item as LibraryItem.SongRow)
            is StorageBar.Holder -> holder.bind((item as LibraryItem.Storage).card)
            is PageActionsHolder -> {
                if (SELECTION_MODE in payloads) holder.bindSelecting(selecting)
                if (DOWNLOAD_CHANGED in payloads) holder.bindDownload(downloads)
            }
            is TileHolder -> holder.bindSelection(this, item)
            is TopCardsHolder -> if (SELECTION_MODE in payloads) holder.bindSelecting(selecting)
            is SmartCardsHolder -> if (SELECTION_MODE in payloads) holder.bindSelecting(selecting)
            is PathBarHolder -> if (SELECTION_MODE in payloads) holder.bindSelecting(selecting)
            is HeaderHolder -> {
                if (SELECTION_MODE in payloads) holder.bindSelecting(selecting)
                if (DOWNLOAD_CHANGED in payloads) holder.bindDownload(item as LibraryItem.Header, downloads)
            }
            else -> Unit
        }
    }

    /** A shelf leaves the page: it still has its cards, and so its place among them. */
    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        (holder as? CarouselRowHolder)?.rememberScroll()
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is SmartCardsHolder) holder.remember(shelfKit.scrolls)
    }

    /** The line above the list. */
    class HeaderHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val sort: View = view.findViewById(R.id.header_sort)
        private val sortIcon: View = view.findViewById(R.id.header_sort_icon)
        private val sortLabel: TextView = view.findViewById(R.id.header_sort_label)
        private val shuffle: ImageButton = view.findViewById(R.id.header_shuffle)
        private val play: ImageButton = view.findViewById(R.id.header_play)
        private val download: ImageButton = view.findViewById(R.id.header_download)
        private val ring = DownloadRingDrawable(view.context, DownloadRingDrawable.SIZE_ROW_DP)
        private var shownDownload: CollectionDownload? = null

        init {
            // The press shows on the words and as much round them as at their sides; the touch area is taller.
            val above = ((view.resources.getDimension(R.dimen.touch_min) - ThemeColors.dp(view.context, SORT_PRESS_DP)) / 2).toInt()
            sort.background = ThemeColors.roundedRipple(view.context, SORT_RADIUS_DP).apply { setLayerInset(0, 0, above, 0, above) }
            Press.button(sort)
            for (button in listOf(shuffle, play, download)) PageActionsHolder.circle(button)
            download.setOnClickListener { anchor ->
                (itemOf(this) as? LibraryItem.Header)?.let { listenerOf(this)?.onHeaderDownload(it, anchor) }
            }
            sort.setOnClickListener { listenerOf(this)?.onSort(it) }
            shuffle.setOnClickListener { listenerOf(this)?.onPlayAll(shuffle = true) }
            play.setOnClickListener { listenerOf(this)?.onPlayAll(shuffle = false) }
        }

        private var playable = false

        fun bind(header: LibraryItem.Header, selecting: Boolean, marks: DownloadMarks = DownloadMarks.EMPTY) {
            val ctx = itemView.context
            download.isVisible = header.download != null
            shownDownload = null
            bindDownload(header, marks)
            val label = header.sortLabel
            sort.isVisible = label != null
            if (label != null) {
                sortLabel.text = label
                // The glyph's arrow points the other way while the order is turned round.
                sortIcon.scaleY = if (header.reversed) -1f else 1f
                sort.contentDescription = ctx.getString(if (header.reversed) R.string.sort_by_reversed else R.string.sort_by, label)
            }
            shuffle.isVisible = header.buttons
            play.isVisible = header.buttons
            playable = header.songCount > 0
            shuffle.contentDescription = ctx.resources.getQuantityString(R.plurals.action_shuffle_count, header.songCount, header.songCount)
            bindSelecting(selecting)
        }

        /**
         * While selecting, the list-wide controls (sort, Shuffle, Play) are greyed out and take no taps: they would act
         * on the whole list and drop the selection. They come back when selection ends.
         */
        fun bindSelecting(selecting: Boolean) {
            val live = !selecting
            sort.isEnabled = live
            sort.alpha = if (live) 1f else DISABLED_ALPHA
            val canPlay = playable && live
            shuffle.isEnabled = canPlay
            play.isEnabled = canPlay
            shuffle.alpha = if (canPlay) 1f else DISABLED_ALPHA
            play.alpha = if (canPlay) 1f else DISABLED_ALPHA
            download.isEnabled = live
            download.alpha = if (live) 1f else DISABLED_ALPHA
        }

        /** The Download button as the page's songs stand: Download, the ring while they come in, filled once all are here. */
        fun bindDownload(header: LibraryItem.Header, marks: DownloadMarks) {
            val key = header.download ?: return
            val state = DownloadMarks.page(marks, key, header.downloadSongs)
            if (state == shownDownload) return
            shownDownload = state
            PageDownloads.bindIcon(download, ring, state, tintIdle = itemView.context.getColor(R.color.list_text))
            download.contentDescription = PageDownloads.label(itemView.context, state)
        }
    }

    /** A heading between groups. */
    class SectionHolder(private val label: TextView) : RecyclerView.ViewHolder(label) {
        init {
            // TalkBack: a long list (search results, a page's groups) can be skimmed by its section titles.
            ViewCompat.setAccessibilityHeading(label, true)
        }

        fun bind(section: LibraryItem.Section) {
            label.text = section.label
        }
    }

    /** A grey line on the page colour. */
    class CaptionHolder(private val text: TextView) : RecyclerView.ViewHolder(text) {
        private val side = text.paddingStart
        private val top = text.paddingTop
        private val bottom = text.paddingBottom
        private var alone = false

        fun bind(caption: LibraryItem.Caption) {
            text.text = caption.text
            if (caption.alone == alone) return
            alone = caption.alone
            TextViewCompat.setTextAppearance(text, if (alone) R.style.TextAppearance_OneMusic_SearchLine else R.style.TextAppearance_OneMusic_PageCaption)
            text.textAlignment = if (alone) View.TEXT_ALIGNMENT_CENTER else View.TEXT_ALIGNMENT_VIEW_START
            val over = if (alone) text.resources.getDimensionPixelSize(R.dimen.space_xxl) else 0
            text.setPaddingRelative(side, top + over, side, bottom + over)
        }
    }

    /**
     * A song, album, artist, folder, genre, composer or playlist row, or New playlist. Its kind ([viewType]) never changes, so the picture
     * box is styled once. Three layouts share it: the row of two lines, a playlist's one line, and a song on its album's page.
     */
    @SuppressLint("ClickableViewAccessibility")
    class RowHolder(view: View, private val viewType: Int, private val picker: Boolean = false) : RecyclerView.ViewHolder(view) {
        private val content: View = view.findViewById(R.id.row_content)
        private val check: CheckBox = view.findViewById(R.id.row_check)
        private val handle: ImageView = view.findViewById(R.id.row_handle)
        private val box: FrameLayout = view.findViewById(R.id.row_art_box)
        private val art: ImageView? = view.findViewById(R.id.row_art)
        private val tag: ImageView? = view.findViewById(R.id.row_tag)
        private val number: TextView? = view.findViewById(R.id.row_number)
        val title: TextView = view.findViewById(R.id.row_title)

        /** The line that goes when it has nothing to say (a song on its album's page). */
        private val line: View? = view.findViewById(R.id.row_line)
        private val subtitle: TextView? = view.findViewById(R.id.row_subtitle)

        /** What stands at the row's end: how many songs a playlist has, how long a song of an album is. */
        private val endText: TextView? = view.findViewById(R.id.row_end_text)
        private val badge: ImageView = view.findViewById(R.id.row_badge)
        private var badgeRing: DownloadRingDrawable? = null
        private var shownBadge: RowBadge = RowBadge.NONE
        private var description: String = ""
        private val more: ImageButton = view.findViewById(R.id.row_more)

        /** A row that is a place to go and no thing of its own: New playlist, the queue, the favourites. */
        private val fixed = viewType in FIXED_ROWS
        private val shift: Float =
            view.resources.getDimension(if (viewType == TYPE_NUMBERED_SONG) R.dimen.number_select_shift else R.dimen.row_select_shift)
        private val endBack: Float = view.resources.getDimension(R.dimen.row_end_text_back)
        private var boundUri: String? = null
        private var shownSelecting = false
        private var marker: SearchHighlighter? = null

        init {
            val ctx = view.context
            val res = view.resources
            // Rows paint the group's colour; the list rounds the group's ends.
            view.setBackgroundColor(ThemeColors.card(ctx))
            when (viewType) {
                TYPE_NUMBERED_SONG -> Unit
                in FIXED_ROWS -> styleFixed()
                // Only YouTube Music's artists are round, as on its shelves; the library's have a cover as a song has.
                TYPE_ONLINE_ARTIST_ROW -> {
                    Artwork.styleCircle(box, res.getDimensionPixelSize(R.dimen.art_outline))
                    view.findViewById<ImageView>(R.id.row_glyph).run {
                        setImageResource(OuiR.drawable.ic_oui_contact_outline)
                        imageTintList = ColorStateList.valueOf(ctx.getColor(R.color.list_text_second))
                    }
                }
                else -> Artwork.styleBox(box, res.getDimension(R.dimen.track_art_radius), res.getDimensionPixelSize(R.dimen.art_outline))
            }
            if (viewType == TYPE_FOLDER_ROW) {
                tag?.visibility = View.VISIBLE
                // A path says most at its two ends.
                subtitle?.ellipsize = TextUtils.TruncateAt.MIDDLE
            }
            if (endText != null && viewType != TYPE_NUMBERED_SONG) {
                title.capTextScale()
                endText.capTextScale()
            }
            more.background = ThemeColors.glyphRipple(ctx)
            if (picker) {
                more.visibility = View.GONE
                title.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginEnd = 0 }
                val side = res.getDimensionPixelSize(R.dimen.picker_row_side)
                content.updatePaddingRelative(start = side, end = side)
            }
            view.setOnClickListener {
                val adapter = adapterOf(this) ?: return@setOnClickListener
                val item = itemOf(this) ?: return@setOnClickListener
                if (adapter.selecting) {
                    if (LibraryItem.selectable(item)) adapter.listener.onToggle(item)
                    return@setOnClickListener
                }
                when (item) {
                    is LibraryItem.SongRow -> adapter.listener.onSong(item)
                    is LibraryItem.GroupRow -> adapter.listener.onGroup(item.group, it)
                    is LibraryItem.PlaylistRow -> adapter.listener.onPlaylist(item)
                    is LibraryItem.OnlineRow -> adapter.listener.onOnline(item)
                    LibraryItem.NewPlaylistRow -> adapter.listener.onNewPlaylist()
                    is LibraryItem.PlaceRow -> adapter.listener.onPlace(item.place)
                    is LibraryItem.NewOnlinePlaylistRow -> adapter.listener.onNewOnlinePlaylist(item)
                    else -> Unit
                }
            }
            view.setOnLongClickListener {
                val adapter = adapterOf(this) ?: return@setOnLongClickListener false
                val item = itemOf(this)?.takeIf(LibraryItem::selectable) ?: return@setOnLongClickListener false
                if (adapter.selecting) false else adapter.listener.onLongPress(item, it)
            }
            more.setOnClickListener { anchor -> itemOf(this)?.let { listenerOf(this)?.onMore(it, anchor) } }
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN && handle.visibility == View.VISIBLE) adapterOf(this)?.listener?.onStartDrag(this)
                false
            }
        }

        /** New playlist, the queue, the favourites: a glyph in an outlined tile a hair smaller than the covers under it, and plain words. */
        private fun styleFixed() {
            val ctx = itemView.context
            val (name, sign) = when (viewType) {
                TYPE_NEW_PLAYLIST -> R.string.playlists_new to OuiR.drawable.ic_oui_add
                TYPE_NEW_ONLINE_PLAYLIST -> R.string.playlists_new_online to OuiR.drawable.ic_oui_add
                TYPE_QUEUE_PLACE -> R.string.queue_title to OuiR.drawable.ic_oui_list_audio
                else -> R.string.tab_favorites to OuiR.drawable.ic_oui_heart_outline
            }
            val size = ctx.resources.getDimensionPixelSize(R.dimen.new_playlist_tile)
            box.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                marginEnd += width - size
                width = size
                height = size
            }
            box.background = GradientDrawable().apply {
                cornerRadius = ctx.resources.getDimension(R.dimen.new_playlist_radius)
                setStroke(ThemeColors.dp(ctx, 1f).toInt(), ctx.getColor(R.color.new_playlist_edge))
            }
            itemView.findViewById<ImageView>(R.id.row_glyph).run {
                setImageResource(sign)
                imageTintList = ColorStateList.valueOf(ctx.getColor(R.color.new_playlist_plus))
            }
            title.setText(name)
            // The two places' names alone do not say that a tap adds to them.
            itemView.contentDescription = ctx.getString(
                when (viewType) {
                    TYPE_QUEUE_PLACE -> R.string.menu_add_to_queue
                    TYPE_FAVOURITES_PLACE -> R.string.menu_add_to_favourites
                    else -> name
                },
            )
        }

        fun bind(item: LibraryItem, playingId: String?, highlight: String? = null) {
            val name: String
            var under = ""
            var end = ""
            val uri: String?
            var missing = false
            when (item) {
                is LibraryItem.SongRow -> {
                    name = item.song.title
                    under = item.subtitle
                    end = item.length.orEmpty()
                    uri = item.song.thumbnailUrl
                    missing = item.missing || item.unavailable
                    number?.let { bindNumber(it, item.number.orEmpty()) }
                }
                is LibraryItem.GroupRow -> {
                    name = item.group.title
                    under = item.subtitle
                    uri = item.group.artUri
                }
                is LibraryItem.PlaylistRow -> {
                    name = item.title
                    under = item.subtitle
                    end = item.count.orEmpty()
                    uri = item.arts.firstOrNull()
                    missing = item.unavailable
                    if (viewType == TYPE_PLAYLIST_ROW) tag?.isVisible = item.online != null
                }
                is LibraryItem.OnlineRow -> {
                    name = item.page.title
                    under = item.subtitle
                    uri = item.art
                }
                is LibraryItem.NewOnlinePlaylistRow -> {
                    content.alpha = if (item.enabled) 1f else MISSING_ALPHA
                    return
                }
                else -> return
            }
            if (highlight.isNullOrBlank()) {
                title.text = name
                subtitle?.text = under
            } else {
                val marker = marker ?: found(itemView.context).also { marker = it }
                title.text = marker(name, highlight)
                subtitle?.text = marked(item, under) { marker(it, highlight) }
            }
            endText?.text = end
            endText?.isVisible = end.isNotEmpty()
            line?.isVisible = under.isNotEmpty() || (number == null && badge.isVisible)
            content.alpha = if (missing) MISSING_ALPHA else 1f
            // A playlist's line says its songs already.
            describe(name, listOf(under, if (item is LibraryItem.SongRow) end else ""))
            more.contentDescription = itemView.context.getString(R.string.row_more, name)
            if (art != null && (boundUri != uri || (uri != null && art.drawable == null))) {
                boundUri = uri
                art.setImageDrawable(null)
                Artwork.load(art, uri, sizePx = ROW_ART_PX)
            }
            bindPlaying(item, playingId)
        }

        /** A track number of three digits is a size smaller: it stays inside its column. */
        private fun bindNumber(view: TextView, number: String) {
            view.text = number
            view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (number.length > 2) NUMBER_SMALL_DP else NUMBER_DP)
        }

        /** What TalkBack says of the row: its [name], then the [lines] that say something. */
        private fun describe(name: String, lines: List<String>) {
            description = lines.filter { it.isNotBlank() }.fold(name) { said, line -> itemView.context.getString(R.string.row_description, said, line) }
            itemView.contentDescription = PageDownloads.describe(itemView.context, description, shownBadge)
        }

        /**
         * [line] with what was typed marked, in what names something only: a song's artist and album. What a row is and how many songs it
         * has ("Playlist · 12 songs") was not what was searched for.
         */
        private inline fun marked(item: LibraryItem, line: String, mark: (String) -> CharSequence): CharSequence = when (item) {
            is LibraryItem.SongRow -> mark(line)
            is LibraryItem.GroupRow -> if (item.group.kind == GroupKind.ALBUM) mark(line) else line
            is LibraryItem.OnlineRow -> line.indexOf(SEPARATOR).let { at ->
                if (at < 0) line else TextUtils.concat(line.substring(0, at + SEPARATOR.length), mark(line.substring(at + SEPARATOR.length)))
            }
            else -> line
        }

        /** A song row's line alone (the Downloads page: a song that just landed shows its size). */
        fun bindLine(item: LibraryItem.SongRow) {
            val shown = subtitle ?: return
            if (shown.text.toString() == item.subtitle) return
            shown.text = item.subtitle
            describe(item.song.title, listOf(item.subtitle, item.length.orEmpty()))
        }

        /**
         * The badge before the line (before the number of songs on a playlist's row): downloaded (the filled download glyph in the accent),
         * the ring while it comes in, the clock while it waits, the error glyph when it failed; nothing otherwise. An album's or playlist's
         * row shows it once all of it is here (or its ring while it comes in). On an album's page it stands before the song's length. Only the
         * badge changes: the row keeps its size.
         */
        fun bindDownload(item: LibraryItem, marks: DownloadMarks) {
            val state = DownloadMarks.badgeOf(item, marks)
            if (state == shownBadge) return
            shownBadge = state
            PageDownloads.bindBadge(badge, state) { badgeRing ?: DownloadRingDrawable(itemView.context, DownloadRingDrawable.SIZE_BADGE_DP).also { badgeRing = it } }
            line?.let { it.isVisible = (number == null && badge.isVisible) || !subtitle?.text.isNullOrEmpty() }
            if (description.isNotEmpty()) itemView.contentDescription = PageDownloads.describe(itemView.context, description, state)
        }

        private val note: View? = view.findViewById(R.id.row_glyph)

        /** The cover's hairline, while the playing mark stands in its place. */
        private var edge: Drawable? = null

        fun bindPlaying(item: LibraryItem, playingId: String?) {
            if (fixed) return
            val playing = item is LibraryItem.SongRow && playingId != null && item.song.videoId == playingId
            if (playing) {
                val mark = box.foreground as? PlayingMark ?: PlayingMark(itemView.context, dim = viewType != TYPE_NUMBERED_SONG).also {
                    edge = box.foreground
                    box.foreground = it
                }
                mark.setPlaying(adapterOf(this)?.playingNow == true)
                // The dots alone: not over the note of a song without a cover.
                note?.alpha = 0f
            } else if (box.foreground is PlayingMark) {
                box.foreground = edge
                note?.alpha = 1f
            }
            number?.alpha = if (playing) 0f else 1f
            if (description.isNotEmpty()) {
                val said = PageDownloads.describe(itemView.context, description, shownBadge)
                itemView.contentDescription = if (playing) itemView.context.getString(R.string.queue_now_playing_row, said) else said
            }
        }

        private var moves = IntArray(0)

        /** TalkBack can't drag: a row with a handle offers Move up and Move down. */
        private fun bindMoves(offered: Boolean) {
            if (offered == moves.isNotEmpty()) return
            moves.forEach { ViewCompat.removeAccessibilityAction(itemView, it) }
            moves = if (!offered) IntArray(0) else intArrayOf(
                ViewCompat.addAccessibilityAction(itemView, itemView.context.getString(R.string.queue_move_up)) { _, _ -> moveBy(-1) },
                ViewCompat.addAccessibilityAction(itemView, itemView.context.getString(R.string.queue_move_down)) { _, _ -> moveBy(1) },
            )
        }

        private fun moveBy(by: Int): Boolean {
            val adapter = adapterOf(this) ?: return false
            val from = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return false
            if (!adapter.move(from, from + by)) return false
            adapter.onMoved?.invoke()
            return true
        }

        /** The check box, the content's place and More or the handle, as selection mode says; slid when [animate]. */
        fun bindSelection(adapter: LibraryListAdapter, item: LibraryItem, animate: Boolean) {
            val on = adapter.selecting && LibraryItem.selectable(item)
            check.isChecked = on && item.id in adapter.selected
            val dragHere = on && adapter.reorder && (item is LibraryItem.SongRow || item is LibraryItem.PlaylistRow)
            handle.visibility = if (dragHere) View.VISIBLE else View.INVISIBLE
            handle.contentDescription = if (dragHere) itemView.context.getString(R.string.queue_drag, title.text) else null
            bindMoves(dragHere)
            // The handle has the row's end to itself.
            endText?.alpha = if (dragHere) 0f else 1f
            if (!picker) more.visibility = if (adapter.selecting) View.INVISIBLE else View.VISIBLE
            itemView.isActivated = check.isChecked
            ViewCompat.setStateDescription(itemView, if (on) itemView.context.getString(if (check.isChecked) R.string.selected else R.string.not_selected) else null)
            if (on == shownSelecting) {
                if (!animate) place(on)
                return
            }
            if (!animate || !itemView.isAttachedToWindow) {
                place(on)
                return
            }
            shownSelecting = on
            growing?.cancel()
            check.visibility = View.VISIBLE
            // Coming, the check box grows as the row makes room and fades in ahead of that; going, it is gone at once.
            if (on) {
                check.alpha = 0f
                growing = ObjectAnimator.ofPropertyValuesHolder(
                    check, PropertyValuesHolder.ofFloat(View.SCALE_X, 0f, 1f), PropertyValuesHolder.ofFloat(View.SCALE_Y, 0f, 1f),
                ).setDuration(SLIDE_MS).apply {
                    interpolator = SLIDE
                    start()
                }
            }
            check.animate().alpha(if (on) 1f else 0f).setDuration(if (on) CHECK_IN_MS else CHECK_OUT_MS).setInterpolator(EVEN)
                .withEndAction { if (!shownSelecting) check.visibility = View.INVISIBLE }.start()
            content.animate().translationX(if (on) directed(shift) else 0f).setDuration(SLIDE_MS).setInterpolator(SLIDE).start()
            endText?.animate()?.translationX(if (on) -directed(endBack) else 0f)?.setDuration(SLIDE_MS)?.setInterpolator(SLIDE)?.start()
        }

        private var growing: Animator? = null

        private fun place(on: Boolean) {
            shownSelecting = on
            growing?.cancel()
            check.animate().cancel()
            content.animate().cancel()
            check.alpha = if (on) 1f else 0f
            check.scaleX = 1f
            check.scaleY = 1f
            check.visibility = if (on) View.VISIBLE else View.INVISIBLE
            content.translationX = if (on) directed(shift) else 0f
            endText?.run {
                animate().cancel()
                translationX = if (on) -directed(endBack) else 0f
            }
        }

        private fun directed(px: Float) = if (itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL) -px else px
    }

    /** An album or artist tile of a grid. Its cover is decoded at the grid's cell size ([artPx]). */
    class TileHolder(view: View, circle: Boolean, private val artPx: Int) : RecyclerView.ViewHolder(view) {
        private val art: ImageView = view.findViewById(R.id.tile_art)
        private val title: TextView = view.findViewById(R.id.tile_title)
        private val subtitle: TextView = view.findViewById(R.id.tile_subtitle)
        private val dot: View? = view.findViewById(R.id.tile_dot)
        private val count: TextView? = view.findViewById(R.id.tile_count)
        private val check: CheckBox = view.findViewById(R.id.tile_check)
        private var boundUri: String? = null
        private var tile: LibraryItem.Tile? = null

        init {
            val ctx = view.context
            val box: View = view.findViewById(R.id.tile_art_box)
            val outline = view.resources.getDimensionPixelSize(R.dimen.art_outline)
            if (circle) Artwork.styleCircle(box, outline) else Artwork.styleBox(box, view.resources.getDimension(R.dimen.tile_radius), outline)
            // The press shows on the cover alone, under its hairline.
            val press = RippleDrawable(ColorStateList.valueOf(ThemeColors.attr(ctx, androidx.appcompat.R.attr.colorControlHighlight)), null, ColorDrawable(Color.BLACK))
            box.foreground = LayerDrawable(arrayOf(press, box.foreground))
            view.setOnClickListener {
                val item = tile ?: return@setOnClickListener
                val adapter = adapterOf(this) ?: return@setOnClickListener
                if (adapter.selecting) adapter.listener.onToggle(item) else adapter.listener.onGroup(item.group, it)
            }
            view.setOnLongClickListener { anchor ->
                val item = tile ?: return@setOnLongClickListener false
                val adapter = adapterOf(this) ?: return@setOnLongClickListener false
                if (adapter.selecting) false else adapter.listener.onLongPress(item, anchor)
            }
        }

        fun bind(tile: LibraryItem.Tile) {
            this.tile = tile
            title.text = tile.group.title
            subtitle.text = tile.subtitle
            subtitle.isVisible = tile.subtitle.isNotEmpty()
            count?.text = tile.count
            dot?.isVisible = tile.subtitle.isNotEmpty() && tile.count.isNotEmpty()
            itemView.contentDescription = listOf(tile.subtitle, tile.count).filter { it.isNotEmpty() }
                .fold(tile.group.title) { said, line -> itemView.context.getString(R.string.row_description, said, line) }
            val uri = tile.group.artUri
            if (boundUri != uri || (uri != null && art.drawable == null)) {
                boundUri = uri
                art.setImageDrawable(null)
                Artwork.load(art, uri, sizePx = artPx)
            }
        }

        fun bindSelection(adapter: LibraryListAdapter, item: LibraryItem) {
            val on = adapter.selecting
            check.visibility = if (on) View.VISIBLE else View.INVISIBLE
            check.isChecked = on && item.id in adapter.selected
            ViewCompat.setStateDescription(itemView, if (on) itemView.context.getString(if (check.isChecked) R.string.selected else R.string.not_selected) else null)
        }
    }

    /**
     * A row of album cards that scrolls sideways (an artist's albums, "More by"): the shelf kit's carousel, its cards starting where
     * the page's headings do and running to the pane's edges. A tap opens the album; a long press, its menu.
     */
    class ShelfHolder private constructor(parent: ViewGroup, kit: ShelfKit, sizes: CardSizes, kind: CardKind, private val link: Link) :
        ShelfRowHolder(parent, kit, sizes, kind, link, bleedPx = parent.paddingStart, bleedEndPx = parent.paddingEnd) {

        fun bind(item: LibraryItem.Shelf, outer: LibraryListAdapter) {
            link.outer = outer
            bind(item.key, item.cards, interactive = true)
        }

        /** The adapter the shelf is bound to hears its cards. */
        private class Link : CardListener {
            var outer: LibraryListAdapter? = null

            override fun onCard(card: ShelfCard, view: View) {
                val listener = outer?.listener ?: return
                val group = (card.target as? CardTarget.Local)?.group ?: return listener.onCard(card, view)
                listener.onGroup(group, view)
            }

            override fun onCardMore(card: ShelfCard, anchor: View): Boolean {
                val outer = outer ?: return false
                val group = (card.target as? CardTarget.Local)?.group
                if (group == null) {
                    if (card.target is CardTarget.None) return false
                    outer.listener.onCardMore(card, anchor)
                    return true
                }
                outer.listener.onMore(LibraryItem.Tile(group, card.subtitle, LibraryItem.groupId(group.key)), anchor)
                return true
            }
        }

        companion object {
            fun create(parent: ViewGroup, kit: ShelfKit, kind: CardKind): ShelfHolder {
                return ShelfHolder(parent, kit, CardSizes.of(parent.context, parent.width), kind, Link())
            }
        }
    }

    /** A heading with a word at its end that does something ("Recent searches", "Clear all"), or an arrow to the rest of what it heads. */
    class SectionActionHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val label: TextView = view.findViewById(R.id.section_label)
        private val action: TextView = view.findViewById(R.id.section_action)
        private val more: ImageButton = view.findViewById(R.id.section_more)

        init {
            ViewCompat.setAccessibilityHeading(label, true)
            action.background = ThemeColors.roundedRipple(view.context, CIRCLE_DP)
            more.background = ThemeColors.roundedRipple(view.context, CIRCLE_DP)
            Press.button(action, more)
            if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) more.scaleX = -1f
            // The arrow in line with the words of the heading, which has more air over them than under them (a word stands on their line).
            more.translationY = (label.paddingTop - label.paddingBottom) / 2f
            for (end in listOf(action, more)) end.setOnClickListener {
                val item = itemOf(this) as? LibraryItem.SectionAction ?: return@setOnClickListener
                listenerOf(this)?.onSectionAction(item)
            }
        }

        fun bind(item: LibraryItem.SectionAction) {
            label.text = item.label
            action.text = item.action
            more.contentDescription = item.action
            val arrow = item.filter != null
            action.visibility = if (arrow) View.GONE else View.VISIBLE
            more.visibility = if (arrow) View.VISIBLE else View.GONE
            // -1: as the line has it, on the word's baseline.
            val place = if (arrow) Gravity.CENTER_VERTICAL else -1
            if ((label.layoutParams as LinearLayout.LayoutParams).gravity != place) label.updateLayoutParams<LinearLayout.LayoutParams> { gravity = place }
        }
    }

    /** A recent search: what was searched for (for a result its kind, and a YouTube Music one's picture), and a button that removes it. */
    class RecentHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.recent_title)
        private val subtitle: TextView = view.findViewById(R.id.recent_subtitle)
        private val remove: ImageButton = view.findViewById(R.id.recent_remove)
        private val box: FrameLayout = view.findViewById(R.id.recent_art_box)
        private val art: ImageView = view.findViewById(R.id.recent_art)
        private var boundUri: String? = null

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            Artwork.styleBox(box, view.resources.getDimension(R.dimen.track_art_radius), view.resources.getDimensionPixelSize(R.dimen.art_outline))
            Press.button(remove)
            view.setOnClickListener { (itemOf(this) as? LibraryItem.Recent)?.let { listenerOf(this)?.onRecent(it) } }
            remove.setOnClickListener { (itemOf(this) as? LibraryItem.Recent)?.let { listenerOf(this)?.onRemoveRecent(it) } }
        }

        fun bind(item: LibraryItem.Recent) {
            title.text = item.entry.title
            subtitle.text = item.subtitle
            subtitle.visibility = if (item.subtitle == null) View.GONE else View.VISIBLE
            val ctx = itemView.context
            itemView.contentDescription = if (item.subtitle == null) item.entry.title else ctx.getString(R.string.row_description, item.entry.title, item.subtitle)
            remove.contentDescription = ctx.getString(R.string.search_remove_recent, item.entry.title)
            val uri = item.art
            box.visibility = if (uri == null) View.GONE else View.VISIBLE
            if (boundUri != uri || (uri != null && art.drawable == null)) {
                boundUri = uri
                art.setImageDrawable(null)
                Artwork.load(art, uri, sizePx = ROW_ART_PX)
            }
        }
    }

    /** A row with nothing to bind (the spinner row): it paints the group's colour. */
    class CardRowHolder(view: View) : RecyclerView.ViewHolder(view) {
        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
        }
    }

    /** Words YouTube Music suggests: the typed part marked; a tap searches, the arrow fills the field. */
    class SuggestionHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val text: TextView = view.findViewById(R.id.suggestion_text)
        private val fill: ImageButton = view.findViewById(R.id.suggestion_fill)
        private var marker: SearchHighlighter? = null

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            fill.background = ThemeColors.roundedRipple(view.context, CIRCLE_DP)
            // The arrow points to the start of the field's words: up at the top of a large screen, down at the bottom of a phone's.
            val turn = if (view.resources.configuration.smallestScreenWidthDp < LARGE_SCREEN_DP) FILL_DOWN else FILL_UP
            fill.rotation = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -turn else turn
            view.setOnClickListener { (itemOf(this) as? LibraryItem.Suggestion)?.let { listenerOf(this)?.onSuggestion(it, fill = false) } }
            fill.setOnClickListener { (itemOf(this) as? LibraryItem.Suggestion)?.let { listenerOf(this)?.onSuggestion(it, fill = true) } }
        }

        fun bind(item: LibraryItem.Suggestion, highlight: String?) {
            text.text = if (highlight.isNullOrBlank()) item.text
            else (marker ?: found(itemView.context).also { marker = it })(item.text, highlight)
            itemView.contentDescription = item.text
            fill.contentDescription = itemView.context.getString(R.string.search_fill, item.text)
        }

        private companion object {
            const val LARGE_SCREEN_DP = 600
            const val FILL_UP = -45f
            const val FILL_DOWN = -135f
        }
    }

    /** A Browse row: its glyph, its name, a chevron. */
    class LinkHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val glyph: ImageView = view.findViewById(R.id.link_glyph)
        private val title: TextView = view.findViewById(R.id.link_title)
        private val chevron: View = view.findViewById(R.id.link_chevron)

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) chevron.scaleX = -1f
            view.setOnClickListener { (itemOf(this) as? LibraryItem.Link)?.let { listenerOf(this)?.onLink(it) } }
        }

        fun bind(item: LibraryItem.Link) {
            title.text = item.title
            itemView.contentDescription = item.title
            glyph.setImageResource(
                when (item.target) {
                    // Line glyphs that read at 24dp: a numbered list (the ranked charts), a face (moods).
                    "CHARTS" -> OuiR.drawable.ic_oui_text_numbering
                    "MOODS" -> OuiR.drawable.ic_oui_emoji
                    else -> R.drawable.ic_album_outline
                },
            )
        }
    }

    /** The top result: 64dp picture, title, its kind and artist, Play for a song or a chevron for a page. */
    class TopResultHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val box: FrameLayout = view.findViewById(R.id.top_art_box)
        private val art: ImageView = view.findViewById(R.id.top_art)
        private val title: TextView = view.findViewById(R.id.top_title)
        private val subtitle: TextView = view.findViewById(R.id.top_subtitle)
        private val play: ImageButton = view.findViewById(R.id.top_play)
        private val chevron: View = view.findViewById(R.id.top_chevron)
        private val artPx = view.resources.getDimensionPixelSize(R.dimen.search_top_art)
        private var boundUri: String? = null

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            Artwork.styleBox(box, view.resources.getDimension(R.dimen.track_art_radius), view.resources.getDimensionPixelSize(R.dimen.art_outline))
            containedCircle(play, primary = true)
            // The circle as large as the page buttons', the finger's place around it 48dp.
            val around = (view.resources.getDimensionPixelSize(R.dimen.touch_min) - view.resources.getDimensionPixelSize(R.dimen.library_header_button)) / 2
            play.background = InsetDrawable(play.background, around)
            (play.layoutParams as ViewGroup.MarginLayoutParams).marginEnd = -around
            if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) chevron.scaleX = -1f
            view.setOnClickListener { (itemOf(this) as? LibraryItem.TopResult)?.let { listenerOf(this)?.onTopResult(it, play = false) } }
            play.setOnClickListener { (itemOf(this) as? LibraryItem.TopResult)?.let { listenerOf(this)?.onTopResult(it, play = true) } }
        }

        fun bind(item: LibraryItem.TopResult) {
            title.text = item.title
            subtitle.text = item.subtitle
            val ctx = itemView.context
            itemView.contentDescription = ctx.getString(R.string.row_description, item.title, item.subtitle)
            play.contentDescription = ctx.getString(R.string.search_play, item.title)
            play.visibility = if (item.song != null) View.VISIBLE else View.GONE
            chevron.visibility = if (item.song == null) View.VISIBLE else View.GONE
            if (boundUri != item.art || art.drawable == null) {
                boundUri = item.art
                art.setImageDrawable(null)
                Artwork.load(art, item.art, sizePx = artPx)
            }
        }
    }

    /**
     * A download in progress (the Downloads page): its cover, title, progress line and ring button. Twice a second only the line's
     * text and the ring change ([bindProgress]); the line has a fixed height, so neither measures anything again.
     */
    class TransferHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val art: ImageView = view.findViewById(R.id.transfer_art)
        private val title: TextView = view.findViewById(R.id.transfer_title)
        private val line: TextView = view.findViewById(R.id.transfer_line)
        private val button: ImageButton = view.findViewById(R.id.transfer_ring)
        private val ring = DownloadRingDrawable(view.context, DownloadRingDrawable.SIZE_ROW_DP)
        private var boundUri: String? = null

        init {
            val ctx = view.context
            view.setBackgroundColor(ThemeColors.card(ctx))
            Artwork.styleBox(view.findViewById(R.id.transfer_art_box), view.resources.getDimension(R.dimen.track_art_radius), view.resources.getDimensionPixelSize(R.dimen.art_outline))
            button.background = ThemeColors.roundedRipple(ctx, CIRCLE_DP)
            button.setImageDrawable(ring)
            button.setOnClickListener { anchor -> (itemOf(this) as? LibraryItem.SongRow)?.let { listenerOf(this)?.onTransfer(it, anchor, more = false) } }
            button.setOnLongClickListener { anchor ->
                (itemOf(this) as? LibraryItem.SongRow)?.let { listenerOf(this)?.onTransfer(it, anchor, more = true) } != null
            }
            // The row: a failed download is tried again ("Tap to retry"); any other opens its menu.
            view.setOnClickListener {
                val item = itemOf(this) as? LibraryItem.SongRow ?: return@setOnClickListener
                listenerOf(this)?.onTransfer(item, button, more = item.download != DownloadMark.FAILED)
            }
        }

        fun bind(item: LibraryItem.SongRow) {
            title.text = item.song.title
            val uri = item.song.thumbnailUrl
            if (boundUri != uri || (uri != null && art.drawable == null)) {
                boundUri = uri
                art.setImageDrawable(null)
                Artwork.load(art, uri, sizePx = ROW_ART_PX)
            }
            bindProgress(item)
        }

        /** The line and the ring alone. */
        fun bindProgress(item: LibraryItem.SongRow) {
            if (line.text.toString() != item.subtitle) line.text = item.subtitle
            ring.set(item.fraction, paused = item.download == DownloadMark.PAUSED, failed = item.download == DownloadMark.FAILED)
            val ctx = itemView.context
            button.contentDescription = ctx.getString(
                when (item.download) {
                    DownloadMark.PAUSED -> R.string.downloads_resume
                    DownloadMark.FAILED -> R.string.downloads_retry
                    else -> R.string.downloads_pause
                },
            )
            itemView.contentDescription = ctx.getString(R.string.row_description, item.song.title, item.subtitle)
        }
    }

    /** Why a group holds nothing, with its button when it has one. */
    class StatusHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val text: TextView = view.findViewById(R.id.status_text)
        private val action: TextView = view.findViewById(R.id.status_action)

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            action.setOnClickListener { (itemOf(this) as? LibraryItem.Status)?.let { listenerOf(this)?.onStatusAction(it) } }
        }

        fun bind(item: LibraryItem.Status) {
            text.text = item.text
            action.text = item.action
            action.visibility = if (item.action == null) View.GONE else View.VISIBLE
        }
    }

    /** The gap under the last group. */
    class EndHolder(view: View) : RecyclerView.ViewHolder(view)

    private class Callback(private val old: List<LibraryItem>, private val new: List<LibraryItem>) : DiffUtil.Callback() {
        override fun getOldListSize() = old.size
        override fun getNewListSize() = new.size
        override fun areItemsTheSame(o: Int, n: Int) = old[o].id == new[n].id && old[o].javaClass == new[n].javaClass
        override fun areContentsTheSame(o: Int, n: Int) = old[o] == new[n]

        /**
         * A song row that changed only in its download (its line, ring or badge: the Downloads page's progress) is bound again with
         * the download payload, which touches nothing else; so is the storage card.
         */
        override fun getChangePayload(o: Int, n: Int): Any? {
            val a = old[o]
            val b = new[n]
            if (a is LibraryItem.Storage && b is LibraryItem.Storage) return DOWNLOAD_CHANGED
            if (a !is LibraryItem.SongRow || b !is LibraryItem.SongRow || a.transfer != b.transfer) return null
            return if (a.copy(subtitle = b.subtitle, download = b.download, fraction = b.fraction) == b) DOWNLOAD_CHANGED else null
        }
    }

    companion object {
        /** Lists up to this many rows (old and new together) have their moves worked out by the diff. */
        const val MOVES_UP_TO = 1_000

        const val TYPE_HEADER = 1
        const val TYPE_SECTION = 2
        const val TYPE_SONG = 3
        const val TYPE_ALBUM_ROW = 4
        const val TYPE_ARTIST_ROW = 5
        const val TYPE_FOLDER_ROW = 6
        const val TYPE_ALBUM_TILE = 7
        const val TYPE_ARTIST_TILE = 8
        const val TYPE_END = 9
        const val TYPE_NUMBERED_SONG = 10
        const val TYPE_PLAYLIST_ROW = 11
        const val TYPE_NEW_PLAYLIST = 12
        const val TYPE_SHELF = 13
        const val TYPE_CAPTION = 14
        const val TYPE_SECTION_ACTION = 15
        const val TYPE_RECENT = 16
        const val TYPE_SPINNER = 18
        const val TYPE_STATUS = 19
        const val TYPE_SHELF_CIRCLE = 20
        const val TYPE_SHELF_WIDE = 21
        const val TYPE_PAGE_ACTIONS = 22
        const val TYPE_SUGGESTION = 23
        const val TYPE_LINK = 24
        const val TYPE_ONLINE_ROW = 25
        const val TYPE_ONLINE_ARTIST_ROW = 26
        const val TYPE_TOP_RESULT = 27
        const val TYPE_NEW_ONLINE_PLAYLIST = 28
        const val TYPE_TRANSFER = 29
        const val TYPE_STORAGE = 30
        const val TYPE_GENRE_ROW = 31
        const val TYPE_COMPOSER_ROW = 32
        const val TYPE_COLLECTION_ROW = 33
        const val TYPE_PATH_BAR = 34
        const val TYPE_CARDS = 35
        const val TYPE_NOTHING = 36
        const val TYPE_QUEUE_PLACE = 37
        const val TYPE_FAVOURITES_PLACE = 38
        const val TYPE_SHELF_TITLE = 40
        const val TYPE_ALBUM_HEAD = 41
        const val TYPE_TOP_CARDS = 42

        private val FIXED_ROWS = setOf(TYPE_NEW_PLAYLIST, TYPE_NEW_ONLINE_PLAYLIST, TYPE_QUEUE_PLACE, TYPE_FAVOURITES_PLACE)

        private val PLAYING_CHANGED = Any()
        private val SELECTION_CHANGED = Any()
        private val SELECTION_MODE = Any()
        private val HIGHLIGHT_CHANGED = Any()

        /** A download's badge, ring or progress line changed (nothing else of the row). */
        val DOWNLOAD_CHANGED = Any()
        private const val SORT_RADIUS_DP = 6f
        private const val SORT_PRESS_DP = 36f
        private const val CIRCLE_DP = 24f
        private const val DISABLED_ALPHA = 0.4f
        private const val MISSING_ALPHA = 0.4f
        private const val NUMBER_DP = 17f
        private const val NUMBER_SMALL_DP = 15f
        private const val SEPARATOR = " · "

        /** Selection mode's rows moving over, One UI 9.5's: how long, on One UI's ease for things that move on screen. */
        internal const val SLIDE_MS = 400L
        internal val SLIDE = PathInterpolator(0.22f, 0.25f, 0f, 1f)

        /** The check boxes fading in and out meanwhile, evenly. */
        private const val CHECK_IN_MS = 150L
        private const val CHECK_OUT_MS = 50L
        private val EVEN = LinearInterpolator()

        /** One thread works out every list's differences, in order. */
        private val DIFFER = ListDiffer.executor
        private val MAIN = Handler(Looper.getMainLooper())

        /** Marks the letters that were typed, in One UI 9.5's blue for them. */
        private fun found(context: Context) = SearchHighlighter(null, context.getColor(R.color.search_found))

        private fun adapterOf(holder: RecyclerView.ViewHolder): LibraryListAdapter? = holder.bindingAdapter as? LibraryListAdapter

        /** What of [item] follows the downloads (to tell which rows a change touches); null: nothing. */
        private fun downloadState(item: LibraryItem, marks: DownloadMarks): Any? = when (item) {
            is LibraryItem.SongRow -> if (item.transfer || item.download != DownloadMark.NONE) null else DownloadMarks.badgeOf(item, marks)
            is LibraryItem.PlaylistRow, is LibraryItem.OnlineRow -> DownloadMarks.badgeOf(item, marks)
            is LibraryItem.PageActions -> item.actions.firstOrNull { it.kind == PageAction.Kind.DOWNLOAD }
                ?.let { DownloadMarks.page(marks, it.collection, it.songs) }
            is LibraryItem.Header -> item.download?.let { DownloadMarks.page(marks, it, item.downloadSongs) }
            else -> null
        }

        private fun listenerOf(holder: RecyclerView.ViewHolder): Listener? = adapterOf(holder)?.listener

        private fun itemOf(holder: RecyclerView.ViewHolder): LibraryItem? {
            val adapter = adapterOf(holder) ?: return null
            val position = holder.bindingAdapterPosition
            return if (position in 0 until adapter.itemCount) adapter.getItem(position) else null
        }

        /**
         * A 40dp icon circle in One UI's contained-button colours: the accent fill for the page's main action ([primary]), the
         * secondary tone otherwise, with a ripple clipped to the circle.
         */
        private fun containedCircle(button: ImageButton, primary: Boolean) {
            val ctx = button.context
            Press.button(button)
            val themed = ContextThemeWrapper(
                ctx,
                if (primary) DesignR.style.OneUI_ContainedPrimaryColorButtonTheme else DesignR.style.OneUI_ContainedButtonTheme,
            )
            val fill = ThemeColors.attr(themed, androidx.appcompat.R.attr.colorButtonNormal)
            val icon = if (primary) ContextCompat.getColorStateList(ctx, DesignR.color.oui_des_btn_contained_primary_text)
            else ColorStateList.valueOf(ThemeColors.textPrimary(ctx))
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(fill)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
            }
            button.background = RippleDrawable(
                ColorStateList.valueOf(ThemeColors.attr(ctx, androidx.appcompat.R.attr.colorControlHighlight)), circle, mask,
            )
            button.imageTintList = icon
        }
    }
}
