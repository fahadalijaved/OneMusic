package com.fahadali.onemusic.ui.shelf

import android.view.ViewGroup
import androidx.recyclerview.widget.AsyncDifferConfig
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.common.ListDiffer

/**
 * One carousel's cards. A new list is diffed off the main thread ([ListDiffer]) and only its changes are bound; ids are stable (a
 * hash of each card's key). The song playing now lights one card ([PlayingCard]): when it changes, only the card it leaves and the
 * card it reaches are bound again, with a payload. [interactive] off (a page showing its kept copy while it loads) leaves the cards
 * on screen without taking taps.
 */
class CardAdapter(private val listener: CardListener, var sizes: CardSizes) : ListAdapter<ShelfCard, CardHolder>(CONFIG) {

    private var playing: Song? = null
    private var running = false
    private var playingAt = RecyclerView.NO_POSITION

    /** Whether the cards take taps. */
    var interactive: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (itemCount > 0) notifyItemRangeChanged(0, itemCount, STATE)
        }

    init {
        setHasStableIds(true)
    }

    /** The song playing now ([running]: the music is running), or none: only the cards whose mark changes are bound again. */
    fun setPlaying(song: Song?, running: Boolean) {
        val runningChanged = running != this.running
        playing = song
        this.running = running
        val old = playingAt
        playingAt = PlayingCard.index(currentList, song).takeIf { it >= 0 } ?: RecyclerView.NO_POSITION
        if (old != RecyclerView.NO_POSITION && old != playingAt && old < itemCount) notifyItemChanged(old, STATE)
        if (playingAt != RecyclerView.NO_POSITION && (playingAt != old || runningChanged)) notifyItemChanged(playingAt, STATE)
    }

    /** The position of the card that shows as playing (for tests), or [RecyclerView.NO_POSITION]. */
    val playingPosition: Int get() = playingAt

    override fun onCurrentListChanged(previousList: MutableList<ShelfCard>, currentList: MutableList<ShelfCard>) {
        val old = playingAt
        playingAt = PlayingCard.index(currentList, playing).takeIf { it >= 0 } ?: RecyclerView.NO_POSITION
        // A card the diff kept as it was keeps its mark: the ones whose mark changed are bound again.
        if (old != playingAt) {
            if (old != RecyclerView.NO_POSITION && old < itemCount) notifyItemChanged(old, STATE)
            if (playingAt != RecyclerView.NO_POSITION) notifyItemChanged(playingAt, STATE)
        }
    }

    override fun getItemId(position: Int): Long = getItem(position).id

    override fun getItemViewType(position: Int): Int = typeOf(getItem(position).kind)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder =
        CardHolder.create(parent, kindOf(viewType), sizes)

    override fun onBindViewHolder(holder: CardHolder, position: Int) {
        holder.applySizes(sizes)
        holder.listener = listener
        holder.bind(getItem(position), stateAt(position))
    }

    override fun onBindViewHolder(holder: CardHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === STATE }) holder.bindState(stateAt(position))
        else onBindViewHolder(holder, position)
    }

    override fun onViewRecycled(holder: CardHolder) = holder.recycle()

    private fun stateAt(position: Int) = CardState(interactive, playing = position == playingAt, running = running)

    companion object {
        /** View types of the cards, apart from every other list's (they share an Activity's pool of carousel cards). */
        const val TYPE_SQUARE = 1001
        const val TYPE_CIRCLE = 1002
        const val TYPE_WIDE = 1003
        const val TYPE_QUICK_COLUMN = 1004
        val TYPES = intArrayOf(TYPE_SQUARE, TYPE_CIRCLE, TYPE_WIDE, TYPE_QUICK_COLUMN)

        /** How many of each kind an Activity's pool keeps. */
        const val POOLED = 24

        internal val STATE = Any()

        fun typeOf(kind: CardKind): Int = when (kind) {
            CardKind.SQUARE -> TYPE_SQUARE
            CardKind.CIRCLE -> TYPE_CIRCLE
            CardKind.WIDE -> TYPE_WIDE
            CardKind.ROW -> TYPE_QUICK_COLUMN
        }

        fun kindOf(type: Int): CardKind = when (type) {
            TYPE_CIRCLE -> CardKind.CIRCLE
            TYPE_WIDE -> CardKind.WIDE
            TYPE_QUICK_COLUMN -> CardKind.ROW
            else -> CardKind.SQUARE
        }

        /** An Activity's pool of carousel cards, [POOLED] of each kind. */
        fun newPool(): RecyclerView.RecycledViewPool = RecyclerView.RecycledViewPool().apply {
            TYPES.forEach { setMaxRecycledViews(it, POOLED) }
        }

        private val DIFF = object : DiffUtil.ItemCallback<ShelfCard>() {
            override fun areItemsTheSame(oldItem: ShelfCard, newItem: ShelfCard) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: ShelfCard, newItem: ShelfCard) = oldItem == newItem
        }

        private val CONFIG = AsyncDifferConfig.Builder(DIFF).setBackgroundThreadExecutor(ListDiffer.executor).build()
    }
}

/** A quick-picks column: up to four cards, keyed by its first. */
data class QuickColumn(val key: String, val cards: List<ShelfCard>) {
    val id: Long = ShelfIds.of("column:$key")

    companion object {
        /** [cards] four to a column, in order. */
        fun of(cards: List<ShelfCard>): List<QuickColumn> =
            cards.chunked(CardSizes.ROWS_PER_COLUMN).map { QuickColumn(it.first().key, it) }
    }
}

/** A quick-picks shelf's columns, as [CardAdapter] does for cards (diffed off the main thread, stable ids, the playing row by payload). */
class QuickPicksAdapter(private val listener: CardListener, var sizes: CardSizes) : ListAdapter<QuickColumn, QuickColumnHolder>(CONFIG) {

    private var playing: Song? = null
    private var running = false
    private var playingAt = RecyclerView.NO_POSITION to -1

    var interactive: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (itemCount > 0) notifyItemRangeChanged(0, itemCount, CardAdapter.STATE)
        }

    init {
        setHasStableIds(true)
    }

    fun setPlaying(song: Song?, running: Boolean) {
        playing = song
        this.running = running
        val old = playingAt
        playingAt = find(currentList)
        if (old.first != RecyclerView.NO_POSITION && old.first < itemCount) notifyItemChanged(old.first, CardAdapter.STATE)
        if (playingAt.first != RecyclerView.NO_POSITION && playingAt.first != old.first) notifyItemChanged(playingAt.first, CardAdapter.STATE)
    }

    override fun onCurrentListChanged(previousList: MutableList<QuickColumn>, currentList: MutableList<QuickColumn>) {
        val old = playingAt
        playingAt = find(currentList)
        if (old != playingAt) {
            if (old.first != RecyclerView.NO_POSITION && old.first < itemCount) notifyItemChanged(old.first, CardAdapter.STATE)
            if (playingAt.first != RecyclerView.NO_POSITION) notifyItemChanged(playingAt.first, CardAdapter.STATE)
        }
    }

    /** The column and the row in it of the playing song. */
    private fun find(columns: List<QuickColumn>): Pair<Int, Int> {
        val all = columns.flatMap { it.cards }
        val at = PlayingCard.index(all, playing)
        if (at < 0) return RecyclerView.NO_POSITION to -1
        return at / CardSizes.ROWS_PER_COLUMN to at % CardSizes.ROWS_PER_COLUMN
    }

    override fun getItemId(position: Int): Long = getItem(position).id

    override fun getItemViewType(position: Int): Int = CardAdapter.TYPE_QUICK_COLUMN

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = QuickColumnHolder.create(parent, sizes)

    override fun onBindViewHolder(holder: QuickColumnHolder, position: Int) {
        holder.bind(getItem(position).cards, { row -> stateAt(position, row) }, listener)
    }

    override fun onBindViewHolder(holder: QuickColumnHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === CardAdapter.STATE }) {
            holder.rows.forEachIndexed { row, view -> if (view.card != null) view.bindState(stateAt(position, row)) }
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onViewRecycled(holder: QuickColumnHolder) = holder.recycle()

    private fun stateAt(position: Int, row: Int) =
        CardState(interactive, playing = playingAt.first == position && playingAt.second == row, running = running)

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<QuickColumn>() {
            override fun areItemsTheSame(oldItem: QuickColumn, newItem: QuickColumn) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: QuickColumn, newItem: QuickColumn) = oldItem == newItem
        }
        val CONFIG = AsyncDifferConfig.Builder(DIFF).setBackgroundThreadExecutor(ListDiffer.executor).build()
    }
}
