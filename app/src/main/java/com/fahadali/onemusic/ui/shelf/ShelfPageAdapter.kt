package com.fahadali.onemusic.ui.shelf

import android.animation.ValueAnimator
import android.os.SystemClock
import com.fahadali.onemusic.ui.common.CanvasBlur
import com.fahadali.onemusic.ui.common.LoadingView
import com.fahadali.onemusic.widget.ListeningWidgets
import dev.oneuiproject.oneui.R as OneUiR
import androidx.core.content.ContextCompat
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.AsyncDifferConfig
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.account.AccountAvatar
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.ui.common.BusySpinner
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ListDiffer
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.listening.BriefBars
import java.time.LocalDateTime

/** What a page of shelves' rows do. */
interface PageListener : CardListener {
    fun onShowAll(header: PageItem.Header) = Unit
    fun onAccount() = Unit
    fun onSignIn() = Unit
    fun onChip(chip: ShelfChip) = Unit

    /** A mood's chip: the feed for it; [chosen] already, the whole feed again. */
    fun onMood(mood: MoodGenre, chosen: Boolean) = Unit
    fun onOfflineRow() = Unit

    /** The card of Your listening. */
    fun onListening() = Unit

    /** Explore's Charts heading: its country button ([anchor], for the menu of countries). */
    fun onCountry(anchor: View) = Unit

    /** Explore's Charts heading: Show all (the Charts page). */
    fun onCharts() = Unit

    /** The failed next part's Try again. */
    fun onRetryMore() = Unit
}

/**
 * The rows of a page of shelves ([PageItem]): the account row or the sign-in card, the chips, headings, carousels, grid cells and
 * spinners. A new list is diffed off the main thread ([ListDiffer]); rows have stable ids, and a shelf's row is rebound (its cards
 * resubmitted and diffed), never made again. The song playing now lights its card on every shelf on screen, by payload.
 *
 * [sizes] are fixed before the first row is made (the page sets them from its list's width). Carousels share [kit]'s pool of cards.
 */
class ShelfPageAdapter(
    private val listener: PageListener,
    private val kit: ShelfKit,
    var sizes: CardSizes,
) : ListAdapter<PageItem, RecyclerView.ViewHolder>(CONFIG) {

    private val carousels = LinkedHashSet<CarouselRowHolder>()
    private val ranks = LinkedHashSet<RankHolder>()
    private val cells = LinkedHashSet<CardHolder>()
    private var playing: Song? = null
    private var running = false

    init {
        setHasStableIds(true)
    }

    /** The song playing now: the carousels on screen light its card; the others when they are bound. */
    fun setPlaying(song: Song?, running: Boolean) {
        if (song == playing && running == this.running) return
        playing = song
        this.running = running
        carousels.forEach { it.setPlaying(song, running) }
        ranks.forEach { it.setPlaying(song, running) }
        cells.forEach { it.setPlaying(song, running) }
    }

    /** Keeps where every shelf on screen is scrolled to (before the page's state is saved). */
    fun rememberScrolls() = carousels.forEach(CarouselRowHolder::rememberScroll)

    /** Whether the row at [position] spans the grid (all but cells). */
    fun isFullWidth(position: Int): Boolean =
        position !in 0 until itemCount || getItem(position).let { it !is PageItem.Cell && it !is PageItem.Tile }

    /** Whether the row at [position] is a mood's tile: its name is on it, and nothing stands under it. */
    fun isTile(position: Int): Boolean = position in 0 until itemCount && getItem(position) is PageItem.Tile

    override fun getItemId(position: Int): Long = getItem(position).id

    override fun getItemViewType(position: Int): Int = when (val item = getItem(position)) {
        is PageItem.Banner -> TYPE_BANNER
        is PageItem.Expired -> TYPE_ACCOUNT
        PageItem.SignIn -> TYPE_SIGN_IN
        is PageItem.Chips -> TYPE_CHIPS
        is PageItem.Moods -> TYPE_MOODS
        PageItem.OfflineRow -> TYPE_OFFLINE
        is PageItem.Listening -> TYPE_LISTENING
        is PageItem.Header -> TYPE_HEADER
        is PageItem.Shelf -> when (item.kind) {
            CardKind.SQUARE -> TYPE_SHELF_SQUARE
            CardKind.CIRCLE -> TYPE_SHELF_CIRCLE
            CardKind.WIDE -> TYPE_SHELF_WIDE
            CardKind.ROW -> quickPicksType(item.rows)
        }
        is PageItem.Cell -> if (item.card.kind == CardKind.CIRCLE) TYPE_CELL_CIRCLE else if (item.card.kind == CardKind.WIDE) TYPE_CELL_WIDE else TYPE_CELL_SQUARE
        PageItem.Loading -> TYPE_LOADING
        PageItem.More -> TYPE_MORE
        PageItem.MoreFailed -> TYPE_MORE_FAILED
        is PageItem.Rank -> TYPE_RANK
        is PageItem.ChartsHeader -> TYPE_CHARTS_HEADER
        is PageItem.Tile -> TYPE_TILE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        val bleed = parent.paddingStart.coerceAtLeast(parent.paddingEnd)
        return when (viewType) {
            TYPE_BANNER -> BannerHolder(parent, sizes, listener)
            TYPE_ACCOUNT -> AccountHolder(inflater.inflate(R.layout.item_online_account, parent, false), sizes, listener)
            TYPE_SIGN_IN -> SignInHolder(inflater.inflate(R.layout.item_online_sign_in, parent, false), sizes, listener)
            TYPE_CHIPS -> ChipsHolder(inflater.inflate(R.layout.item_online_chips, parent, false), sizes, listener)
            TYPE_MOODS -> MoodsHolder(inflater.inflate(R.layout.item_online_chips, parent, false), sizes, listener)
            TYPE_OFFLINE -> OfflineHolder(inflater.inflate(R.layout.item_online_offline, parent, false), sizes, listener)
            TYPE_LISTENING -> ListeningHolder(inflater.inflate(R.layout.item_online_listening, parent, false), sizes, listener)
            TYPE_HEADER -> HeaderHolder(parent, listener)
            TYPE_SHELF_SQUARE -> ShelfRowHolder(parent, kit, sizes, CardKind.SQUARE, listener, bleed)
            TYPE_SHELF_CIRCLE -> ShelfRowHolder(parent, kit, sizes, CardKind.CIRCLE, listener, bleed)
            TYPE_SHELF_WIDE -> ShelfRowHolder(parent, kit, sizes, CardKind.WIDE, listener, bleed)
            TYPE_QUICK_PICKS, TYPE_QUICK_PICKS_1, TYPE_QUICK_PICKS_2, TYPE_QUICK_PICKS_3 ->
                QuickPicksRowHolder(parent, kit, sizes, listener, bleed, rowsOf(viewType))
            TYPE_CELL_SQUARE -> CardHolder.create(parent, CardKind.SQUARE, sizes, sizes.gridCell)
            TYPE_CELL_CIRCLE -> CardHolder.create(parent, CardKind.CIRCLE, sizes, sizes.gridCell)
            TYPE_CELL_WIDE -> CardHolder.create(parent, CardKind.WIDE, sizes, sizes.gridCell)
            TYPE_LOADING -> SpinnerHolder(parent, large = true)
            TYPE_RANK -> RankHolder(parent, sizes, listener)
            TYPE_CHARTS_HEADER -> ChartsHeaderHolder(parent, listener)
            TYPE_TILE -> TileHolder(parent, sizes, listener)
            TYPE_MORE_FAILED -> MoreFailedHolder(parent, sizes, listener)
            else -> SpinnerHolder(parent, large = false)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is PageItem.Banner -> (holder as BannerHolder).bind(item)
            is PageItem.Expired -> (holder as AccountHolder).bind(item)
            is PageItem.Listening -> (holder as ListeningHolder).bind(item)
            is PageItem.Header -> (holder as HeaderHolder).bind(item)
            is PageItem.Chips -> (holder as ChipsHolder).bind(item)
            is PageItem.Moods -> (holder as MoodsHolder).bind(item)
            is PageItem.Shelf -> {
                when (holder) {
                    is ShelfRowHolder -> holder.bind(item.key, item.cards, item.interactive)
                    is QuickPicksRowHolder -> holder.bind(item.key, item.columns, item.interactive)
                }
                val row = holder as CarouselRowHolder
                carousels += row
                row.setPlaying(playing, running)
            }
            is PageItem.Cell -> (holder as CardHolder).apply {
                listener = this@ShelfPageAdapter.listener
                bind(item.card, CardState(item.interactive, playing = item.card.song?.videoId != null && item.card.song?.videoId == playing?.videoId, running = running))
                cells += this
            }
            is PageItem.Rank -> (holder as RankHolder).let {
                it.bind(item, playing, running)
                ranks += it
            }
            is PageItem.ChartsHeader -> (holder as ChartsHeaderHolder).bind(item)
            is PageItem.Tile -> (holder as TileHolder).bind(item)
            else -> Unit
        }
    }

    /** When the page's first tiles came. */
    private var tilesAt = 0L

    /** The first time a page of genres fills, its tiles fade in one after another, from the first corner on, as in One UI 9.5. */
    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        if (holder !is TileHolder) return
        val now = SystemClock.uptimeMillis()
        if (tilesAt == 0L) tilesAt = now
        if (now - tilesAt > TILES_TOGETHER_MS || !ValueAnimator.areAnimatorsEnabled()) return
        val place = holder.itemView.layoutParams as? GridLayoutManager.LayoutParams ?: return
        val span = place.spanSize.coerceAtLeast(1)
        val columns = (sizes.gridSpans / span).coerceAtLeast(1)
        val before = (0 until holder.bindingAdapterPosition.coerceAtLeast(0)).count(::isTile)
        val view = holder.itemView
        view.alpha = 0f
        view.animate().alpha(1f).setStartDelay(TILE_AFTER_MS * (place.spanIndex / span + before / columns)).setDuration(TILE_MS).start()
    }

    /** A shelf leaves the page: it still has its cards, and so its place among them. */
    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        (holder as? CarouselRowHolder)?.rememberScroll()
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is TileHolder) {
            holder.itemView.animate().cancel()
            holder.itemView.alpha = 1f
        }
        when (holder) {
            is RankHolder -> {
                holder.recycle()
                ranks -= holder
            }
            is TileHolder -> holder.recycle()
            is CarouselRowHolder -> {
                holder.rememberScroll()
                carousels -= holder
            }
            is CardHolder -> {
                holder.recycle()
                cells -= holder
            }
        }
    }

    /** A shelf's heading ([ShelfTitleView]), and the way to all of the shelf where there is more of it. */
    class HeaderHolder(parent: ViewGroup, private val listener: PageListener) : RecyclerView.ViewHolder(ShelfTitleView(parent.context)) {
        private var item: PageItem.Header? = null

        init {
            (itemView as ShelfTitleView).onMore = { item?.let(listener::onShowAll) }
        }

        fun bind(header: PageItem.Header) {
            item = header
            (itemView as ShelfTitleView).bind(header.title, header.showAll, header.showAllDescription, first = bindingAdapterPosition == 0 || header.afterShortcuts)
        }
    }

    /** The account signed out by YouTube: the reason, and Sign in again. */
    class AccountHolder(view: View, sizes: CardSizes, private val listener: PageListener) : RecyclerView.ViewHolder(view) {
        private val avatar: ImageView = view.findViewById(R.id.account_avatar)
        private val name: TextView = view.findViewById(R.id.account_name)
        private val line: TextView = view.findViewById(R.id.account_line)
        private val action: TextView = view.findViewById(R.id.account_action)
        private val chevron: View = view.findViewById(R.id.account_chevron)
        private var shownAvatar: String? = "\u0000"

        init {
            cardRow(view, sizes)
            action.setText(R.string.account_sign_in_again)
            action.background = ThemeColors.roundedRipple(view.context, ACTION_RADIUS_DP)
            action.setOnClickListener { listener.onSignIn() }
        }

        fun bind(item: PageItem.Expired) {
            name.text = item.name
            line.text = item.line
            action.visibility = View.VISIBLE
            chevron.visibility = View.GONE
            itemView.contentDescription = null
            itemView.setOnClickListener { listener.onAccount() }
            showAvatar(item.avatar)
        }

        private fun showAvatar(url: String?) {
            if (url == shownAvatar) return
            shownAvatar = url
            AccountAvatar.show(avatar, url)
        }
    }

    /** The sign-in card. */
    class SignInHolder(view: View, sizes: CardSizes, listener: PageListener) : RecyclerView.ViewHolder(view) {
        init {
            cardRow(view, sizes, ripple = false)
            view.findViewById<Button>(R.id.sign_in_button).setOnClickListener { listener.onSignIn() }
        }
    }

    private class BannerHolder(parent: ViewGroup, sizes: CardSizes, private val listener: PageListener) :
        RecyclerView.ViewHolder(LinearLayout(parent.context)) {
        private val root = itemView as LinearLayout
        private val message = TextView(parent.context)
        private val action = TextView(parent.context)

        init {
            val context = root.context
            val pad = context.resources.getDimensionPixelSize(R.dimen.space_m)
            root.layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                setMargins(sizes.startInset, sizes.gap, sizes.startInset, sizes.gap)
            }
            root.gravity = Gravity.CENTER_VERTICAL
            root.minimumHeight = context.resources.getDimensionPixelSize(R.dimen.touch_min)
            root.setPadding(pad, pad, pad, pad)
            root.background = ThemeColors.roundedRect(context, ThemeColors.inset(context), 20f)
            root.foreground = ThemeColors.roundedRipple(context, 20f)
            root.isFocusable = true
            message.setTextColor(ThemeColors.textPrimary(context))
            message.textSize = 15f
            action.setTextColor(ThemeColors.attr(context, android.R.attr.colorAccent))
            action.setTypeface(action.typeface, android.graphics.Typeface.BOLD)
            root.addView(message, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = pad })
            root.addView(action)
        }

        fun bind(item: PageItem.Banner) {
            message.text = item.message
            action.setText(item.action.labelRes)
            root.setOnClickListener { listener.onChip(item.action) }
        }
    }

    /** The chips, made once (they never change). */
    class ChipsHolder(view: View, sizes: CardSizes, private val listener: PageListener) : RecyclerView.ViewHolder(view) {
        private val row = view.findViewById<LinearLayout>(R.id.chips_row)
        init {
            val scroll = view.findViewById<View>(R.id.chips_scroll)
            scroll.updatePaddingRelative(start = sizes.startInset, end = sizes.startInset)
        }

        fun bind(item: PageItem.Chips) {
            row.removeAllViews()
            val res = row.resources
            val gap = res.getDimensionPixelSize(R.dimen.online_chip_gap)
            item.chips.forEachIndexed { i, chip ->
                val label = TextView(row.context)
                TextViewCompat.setTextAppearance(label, R.style.TextAppearance_OneMusic_PageChip)
                label.setText(chip.labelRes)
                label.gravity = Gravity.CENTER
                label.maxLines = 1
                val pad = res.getDimensionPixelSize(R.dimen.online_chip_padding)
                label.updatePaddingRelative(start = pad, end = pad)
                Chips.outline(label)
                label.setOnClickListener { listener.onChip(chip) }
                row.addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.touch_min)).apply {
                    if (i > 0) marginStart = gap
                })
            }
        }
    }

    /** The moods: outlined as the ways to other pages are, the one chosen filled with the accent. */
    class MoodsHolder(view: View, sizes: CardSizes, private val listener: PageListener) : RecyclerView.ViewHolder(view) {
        private val row: LinearLayout = view.findViewById(R.id.chips_row)
        private var moods: List<MoodGenre> = emptyList()
        private var chosen: String? = null

        init {
            val scroll = view.findViewById<View>(R.id.chips_scroll)
            scroll.updatePaddingRelative(start = sizes.startInset, top = 0, end = sizes.startInset)
        }

        fun bind(item: PageItem.Moods) {
            chosen = item.chosen
            if (item.moods != moods) {
                moods = item.moods
                row.removeAllViews()
                val res = row.resources
                moods.forEachIndexed { i, mood ->
                    val chip = Chips.make(row.context, mood.title) { listener.onMood(mood, chosen = mood.title == chosen) }
                    row.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.touch_min)).apply {
                        if (i > 0) marginStart = res.getDimensionPixelSize(R.dimen.online_chip_gap)
                    })
                }
            }
            moods.forEachIndexed { i, mood ->
                val chip = row.getChildAt(i) as TextView
                val on = mood.title == chosen
                Chips.mark(chip, on, outlined = true)
                // The one chosen has a way back to the whole feed.
                val size = (CLEAR_DP * row.resources.displayMetrics.density).toInt()
                val clear = if (on) ContextCompat.getDrawable(row.context, OneUiR.drawable.ic_oui_close)?.mutate()?.apply { setBounds(0, 0, size, size); setTint(chip.currentTextColor) } else null
                chip.setCompoundDrawablesRelative(null, null, clear, null)
                chip.compoundDrawablePadding = size / 3
                chip.contentDescription = if (on) row.context.getString(R.string.ytm_mood_clear, mood.title) else null
            }
        }
    }

    /** Offline, in the chips' place. */
    class OfflineHolder(view: View, sizes: CardSizes, listener: PageListener) : RecyclerView.ViewHolder(view) {
        init {
            view.updatePaddingRelative(start = sizes.startInset, end = sizes.startInset)
            val capsule = view.findViewById<View>(R.id.offline_capsule)
            Chips.outline(capsule)
            capsule.setOnClickListener { listener.onOfflineRow() }
        }
    }

    /** Your listening in a line, on its page's light. */
    class ListeningHolder(view: View, sizes: CardSizes, listener: PageListener) : RecyclerView.ViewHolder(view) {
        private val line: TextView = view.findViewById(R.id.listening_line)
        private val bars: View = view.findViewById(R.id.listening_bars)

        init {
            cardRow(view, sizes)
            view.clipToOutline = true
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.resources.getDimension(R.dimen.online_card_radius))
            }
            Chips.asButton(view)
            view.setOnClickListener { listener.onListening() }
        }

        fun bind(item: PageItem.Listening) {
            val context = itemView.context
            // The widget's own ground, for this time of day, by day or by night; the card's corners are its outline's.
            val ground = context.getDrawable(ListeningWidgets.ground(LocalDateTime.now(), dark = CanvasBlur.night(context)))!!.mutate().apply { (this as? GradientDrawable)?.cornerRadius = 0f }
            itemView.background = LayerDrawable(arrayOf(ground, context.getDrawable(R.drawable.brief_home_card)))
            line.text = item.line
            bars.background = BriefBars(item.bars, item.now, context.getColor(R.color.brief_text), context.resources.displayMetrics.density)
            itemView.contentDescription = context.getString(R.string.listening_title) + ". " + item.line
        }
    }

    /** The first load's spinner, or the small one at the end while more comes. */
    class SpinnerHolder(parent: ViewGroup, large: Boolean) : RecyclerView.ViewHolder(FrameLayout(parent.context)) {
        init {
            val res = parent.resources
            val frame = itemView as FrameLayout
            frame.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
            val pad = res.getDimensionPixelSize(if (large) R.dimen.space_xxl else R.dimen.space_l)
            frame.setPadding(0, pad, 0, pad)
            if (large) {
                // The page's own, in the middle of what is free under the rows over it.
                frame.addView(LoadingView(parent.context), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                frame.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                    val list = frame.parent as? RecyclerView ?: return@addOnLayoutChangeListener
                    val free = list.height - list.paddingBottom - top
                    if (free > bottom - top) frame.post { if (frame.minimumHeight != free) frame.minimumHeight = free }
                }
            } else {
                val size = res.getDimensionPixelSize(R.dimen.button_spinner)
                val spinner = BusySpinner(parent.context).apply {
                    isIndeterminate = true
                    contentDescription = res.getString(R.string.ytm_loading_more)
                }
                frame.addView(spinner, FrameLayout.LayoutParams(size, size, Gravity.CENTER_HORIZONTAL))
            }
        }
    }

    /** The next part failed: the line, and Try again at its end in the accent. */
    class MoreFailedHolder(parent: ViewGroup, sizes: CardSizes, listener: PageListener) :
        RecyclerView.ViewHolder(LinearLayout(parent.context)) {
        init {
            val res = parent.resources
            val row = itemView as LinearLayout
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
            row.minimumHeight = res.getDimensionPixelSize(R.dimen.touch_min)
            val pad = res.getDimensionPixelSize(R.dimen.space_m)
            row.updatePaddingRelative(start = sizes.startInset, end = (sizes.startInset - pad).coerceAtLeast(0), top = pad, bottom = pad)
            val line = TextView(parent.context)
            TextViewCompat.setTextAppearance(line, R.style.TextAppearance_OneMusic_RowSubtitle)
            line.setText(R.string.ytm_more_failed)
            line.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            row.addView(line, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val retry = TextView(parent.context)
            TextViewCompat.setTextAppearance(retry, R.style.TextAppearance_OneMusic_HeaderAction)
            retry.setText(R.string.ytm_try_again)
            retry.gravity = Gravity.CENTER
            retry.minWidth = res.getDimensionPixelSize(R.dimen.touch_min)
            retry.updatePaddingRelative(start = pad, end = pad)
            retry.background = ThemeColors.roundedRipple(row.context, ACTION_RADIUS_DP)
            retry.setOnClickListener { listener.onRetryMore() }
            row.addView(retry, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, res.getDimensionPixelSize(R.dimen.touch_min)))
        }
    }

    companion object {
        const val TYPE_ACCOUNT = 1
        const val TYPE_SIGN_IN = 2
        const val TYPE_CHIPS = 3
        private const val CLEAR_DP = 14
        const val TYPE_MOODS = 21

        /** A tile fades in over this, each column and each row this much after the one before; tiles that come within this are the first. */
        private const val TILE_MS = 500L
        private const val TILE_AFTER_MS = 125L
        private const val TILES_TOGETHER_MS = 100L
        const val TYPE_OFFLINE = 4
        const val TYPE_HEADER = 5
        const val TYPE_SHELF_SQUARE = 6
        const val TYPE_SHELF_CIRCLE = 7
        const val TYPE_SHELF_WIDE = 8
        const val TYPE_QUICK_PICKS = 9
        const val TYPE_CELL_SQUARE = 10
        const val TYPE_CELL_CIRCLE = 11
        const val TYPE_CELL_WIDE = 12
        const val TYPE_LOADING = 13
        const val TYPE_MORE = 14
        const val TYPE_RANK = 15
        const val TYPE_CHARTS_HEADER = 16
        const val TYPE_TILE = 17
        const val TYPE_MORE_FAILED = 22
        const val TYPE_LISTENING = 23
        const val TYPE_BANNER = 24

        /** Quick-picks shelves one, two and three rows high ([TYPE_QUICK_PICKS] is four): a holder keeps its height. */
        const val TYPE_QUICK_PICKS_1 = 18
        const val TYPE_QUICK_PICKS_2 = 19
        const val TYPE_QUICK_PICKS_3 = 20

        fun quickPicksType(rows: Int): Int = when (rows) {
            1 -> TYPE_QUICK_PICKS_1
            2 -> TYPE_QUICK_PICKS_2
            3 -> TYPE_QUICK_PICKS_3
            else -> TYPE_QUICK_PICKS
        }

        private fun rowsOf(type: Int): Int = when (type) {
            TYPE_QUICK_PICKS_1 -> 1
            TYPE_QUICK_PICKS_2 -> 2
            TYPE_QUICK_PICKS_3 -> 3
            else -> CardSizes.ROWS_PER_COLUMN
        }

        private const val ACTION_RADIUS_DP = 24f

        private val DIFF = object : DiffUtil.ItemCallback<PageItem>() {
            override fun areItemsTheSame(oldItem: PageItem, newItem: PageItem) = oldItem.id == newItem.id && oldItem.javaClass == newItem.javaClass
            override fun areContentsTheSame(oldItem: PageItem, newItem: PageItem) = oldItem == newItem
        }
        private val CONFIG = AsyncDifferConfig.Builder(DIFF).setBackgroundThreadExecutor(ListDiffer.executor).build()

        /** A card-coloured rounded row with side margins that line its content up under the shelves' start. */
        internal fun cardRow(view: View, sizes: CardSizes, ripple: Boolean = true) {
            val ctx = view.context
            val res = view.resources
            val radius = res.getDimension(R.dimen.online_card_radius)
            view.background = GradientDrawable().apply {
                setColor(ThemeColors.card(ctx))
                cornerRadius = radius
            }
            if (ripple) view.foreground = ThemeColors.roundedRipple(ctx, radius / res.displayMetrics.density)
            val margin = (sizes.startInset - res.getDimensionPixelSize(R.dimen.online_card_padding))
                .coerceAtLeast(res.getDimensionPixelSize(R.dimen.list_side_margin))
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                marginStart = margin
                marginEnd = margin
            }
        }
    }
}

/**
 * The gaps of a grid of cards (Show all): the page's start inset at both sides and the card gap between columns, every column equally
 * wide ([CardSizes.gridCell]), the row gap under each row, and at the top of a page that begins with them as much as at its sides. Rows that
 * span the grid get none.
 */
class GridInsets(private val adapter: () -> ShelfPageAdapter) : RecyclerView.ItemDecoration() {
    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val lp = view.layoutParams as? GridLayoutManager.LayoutParams ?: return
        val spans = (parent.layoutManager as? GridLayoutManager)?.spanCount ?: return
        if (lp.spanSize != 1 || lp.spanIndex < 0 || spans <= 1) return
        val sizes = adapter().sizes
        val width = parent.width - parent.paddingLeft - parent.paddingRight
        val span = width / spans
        val column = lp.spanIndex
        val start = sizes.startInset + column * (sizes.gridCell + sizes.gap) - column * span
        val end = span - sizes.gridCell - start
        if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) outRect.set(end, 0, start, 0) else outRect.set(start, 0, end, 0)
        outRect.bottom = if (adapter().isTile(parent.getChildAdapterPosition(view))) sizes.gap else sizes.rowGap
        if (parent.getChildAdapterPosition(view) in 0 until spans && !adapter().isFullWidth(0)) outRect.top = sizes.startInset
    }
}
