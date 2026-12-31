package com.fahadali.onemusic.ui.player.queue

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Artwork
import com.fahadali.onemusic.ui.common.Chips
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.library.list.PlayingMark
import kotlin.math.roundToInt

/**
 * The queue's list: the line over it and the songs under that, one after another. The order shown can run ahead of the player's while a
 * row is dragged ([move]); the page sends the move when the row is dropped and holds new rows back meanwhile.
 *
 * At a row's end stands More options. While the queue is edited ([picked]) there is a check box at the start instead and, on the rows
 * that can be moved, the handle.
 */
class QueueAdapter(private val listener: Listener) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    interface Listener {
        fun onTap(row: QueueItem.Row)

        /** More options on a row ([view]): what can be done with its song. */
        fun onMenu(row: QueueItem.Row, view: View)

        /** A row was long-pressed. */
        fun onLongPress(row: QueueItem.Row, view: View)

        /** The handle of [holder] was touched: start dragging it. */
        fun onStartDrag(holder: RecyclerView.ViewHolder)

        /** TalkBack's Remove on a row (a swipe does the same). */
        fun onRemove(row: QueueItem.Row)

        /** TalkBack's Move up / Move down: the row moved [by] one within its group. */
        fun onMovedByAction(row: QueueItem.Row, before: List<QueueTrack>)

        /** TalkBack's Play next / Add to queue on a row of the list or autoplay (a swipe towards the end does the same). */
        fun onMoveToUserQueue(row: QueueItem.Row)

        /** Whether a row moved into the user's queue plays next (else it goes to the end of it): the action's name. */
        fun swipePlaysNext(): Boolean

        /** The order over the list was tapped ([view]). */
        fun onOrder(top: QueueItem.Top, view: View)
    }

    /** The rows' colours where they lie on a page of its own colour (Now Playing); null: the theme's, on the list's own surface. */
    data class Colours(val title: Int, val secondary: Int)

    var colours: Colours? = null
        set(value) {
            if (field == value) return
            field = value
            if (value != null) painted.forEach { it.paint() }
        }

    /** The rows picked while the queue is edited, by their keys; null: it is not edited. The rows on screen follow in a movement. */
    var picked: Set<String>? = null
        set(value) {
            if (field == value) return
            field = value
            painted.forEach { if (it is RowHolder) it.bindEditing(animate = true) else it.paint() }
        }

    /** The rows on screen, repainted in place when the page's colour moves (every frame of a crossfade): nothing is bound again. */
    private val painted = LinkedHashSet<Painted>()

    private interface Painted {
        fun paint()
    }

    private var items: MutableList<QueueItem> = ArrayList()
    private val ids = HashMap<String, Long>()
    private var nextId = FIRST_ROW_ID

    init {
        setHasStableIds(true)
    }

    val shown: List<QueueItem> get() = items

    fun item(position: Int): QueueItem? = items.getOrNull(position)

    fun submit(new: List<QueueItem>) {
        val old = items
        val diff = DiffUtil.calculateDiff(Diff(old, new))
        items = new.toMutableList()
        diff.dispatchUpdatesTo(this)
    }

    /** The rows of [place] in the order shown. */
    fun rowsOf(place: RowPlace): List<QueueTrack> =
        items.mapNotNull { (it as? QueueItem.Row)?.takeIf { row -> row.place == place }?.track }

    /** A row dragged from [from] onto [to], in the same group: true when it moved. */
    fun move(from: Int, to: Int): Boolean {
        val a = item(from) as? QueueItem.Row ?: return false
        val b = item(to) as? QueueItem.Row ?: return false
        if (from == to || a.place != b.place || !a.place.draggable) return false
        items.add(to, items.removeAt(from))
        notifyItemMoved(from, to)
        return true
    }

    /** Whether the divider under the item at [position] is drawn: between songs only. */
    fun dividerBelow(position: Int): Boolean {
        val here = item(position)
        return here != null && here !is QueueItem.Top && item(position + 1) != null
    }

    override fun getItemCount() = items.size

    override fun getItemViewType(position: Int) = when (items[position]) {
        is QueueItem.Top -> TYPE_TOP
        is QueueItem.Row -> TYPE_ROW
        QueueItem.NothingNext -> TYPE_NOTE
    }

    override fun getItemId(position: Int): Long = when (val item = items[position]) {
        is QueueItem.Top -> TOP_ID
        is QueueItem.Row -> ids.getOrPut(item.track.key) { nextId++ }
        QueueItem.NothingNext -> NOTE_ID
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_TOP -> TopHolder(inflater.inflate(R.layout.item_queue_top, parent, false))
            TYPE_ROW -> RowHolder(inflater.inflate(R.layout.item_queue_track, parent, false))
            else -> PlainHolder(inflater.inflate(R.layout.item_queue_note, parent, false).apply {
                setBackgroundColor(ThemeColors.card(context))
            })
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is TopHolder -> holder.bind(items[position] as QueueItem.Top)
            is PlainHolder -> colours?.let {
                holder.itemView.background = null
                (holder.itemView as? TextView)?.setTextColor(it.secondary)
            }
            is RowHolder -> holder.bind(items[position] as QueueItem.Row)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (holder is RowHolder && payloads.isNotEmpty() && payloads.all { it == PLAYING_CHANGED }) {
            holder.bindPlaying(items[position] as QueueItem.Row)
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        if (holder !is Painted) return
        painted += holder
        holder.paint()
        // Kept ready off screen, it did not hear the editing begin or end.
        (holder as? RowHolder)?.bindEditing(animate = false)
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is Painted) painted -= holder
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is RowHolder) holder.stopMark()
    }

    class PlainHolder(view: View) : RecyclerView.ViewHolder(view)

    /** The line over the songs. */
    inner class TopHolder(view: View) : RecyclerView.ViewHolder(view), Painted {
        private val order: View = view.findViewById(R.id.queue_order)
        private val icon: ImageView = view.findViewById(R.id.queue_order_icon)
        private val label: TextView = view.findViewById(R.id.queue_order_label)
        private val count: TextView = view.findViewById(R.id.queue_count)
        private var top: QueueItem.Top? = null

        init {
            order.background = ThemeColors.roundedRipple(view.context, ORDER_RIPPLE_DP)
            Chips.asButton(order)
            order.setOnClickListener { v -> top?.let { listener.onOrder(it, v) } }
        }

        fun bind(top: QueueItem.Top) {
            this.top = top
            val ctx = itemView.context
            label.setText(if (top.shuffled) R.string.queue_order_shuffled else R.string.queue_order_own)
            order.contentDescription = "${ctx.getString(R.string.queue_order)}, ${label.text}"
            count.text = ctx.getString(R.string.queue_count, top.position, top.count)
            count.contentDescription = ctx.getString(R.string.queue_count_say, top.position, top.count)
            paint()
        }

        override fun paint() {
            // While songs are picked their order is not up for a change.
            order.isEnabled = picked == null
            order.alpha = if (picked == null) 1f else DEAD_ALPHA
            val c = colours ?: return
            icon.imageTintList = ColorStateList.valueOf(c.secondary)
            label.setTextColor(c.secondary)
            count.setTextColor(c.title)
        }
    }

    // The handle only starts the drag (TalkBack moves rows with the row's actions instead).
    @SuppressLint("ClickableViewAccessibility")
    inner class RowHolder(view: View) : RecyclerView.ViewHolder(view), Painted {
        private val content: View = view.findViewById(R.id.queue_content)
        private val check: CheckBox = view.findViewById(R.id.queue_check)
        private val art: ImageView = view.findViewById(R.id.queue_art)
        private val artBox: View = view.findViewById(R.id.queue_art_box)
        private val glyph: ImageView = view.findViewById(R.id.queue_art_glyph)
        private val words: View = view.findViewById(R.id.queue_words)
        val title: TextView = view.findViewById(R.id.queue_title)
        private val subtitle: TextView = view.findViewById(R.id.queue_subtitle)
        private val more: ImageButton = view.findViewById(R.id.queue_more)
        private val handle: ImageView = view.findViewById(R.id.queue_handle)
        private val shift = view.resources.getDimension(R.dimen.row_select_shift)
        private var boundUri: String? = null
        private var actions = IntArray(0)
        private var shownEditing = false

        /** The cover's thin outline, while the playing mark stands in its place. */
        private var edge: Drawable? = null
        var row: QueueItem.Row? = null
            private set

        init {
            view.setBackgroundColor(ThemeColors.card(view.context))
            val res = view.resources
            Artwork.styleBox(artBox, res.getDimension(R.dimen.track_art_radius), res.getDimensionPixelSize(R.dimen.art_outline))
            view.setOnClickListener { row?.let(listener::onTap) }
            view.setOnLongClickListener {
                val row = row ?: return@setOnLongClickListener false
                listener.onLongPress(row, it)
                true
            }
            // Pressed, it is as wide as its glyph, in the middle of what takes the touch.
            val over = ((res.getDimension(R.dimen.touch_min) - res.getDimension(R.dimen.row_icon)) / 2).roundToInt()
            more.background = ThemeColors.roundedRipple(view.context, MORE_RIPPLE_DP).apply { setLayerInset(0, over, over, over, over) }
            more.setOnClickListener { v -> row?.let { listener.onMenu(it, v) } }
            // The touch is the handle's alone: the row under it would take a handle held still for a long press.
            handle.setOnTouchListener { _, e ->
                val down = e.actionMasked == MotionEvent.ACTION_DOWN
                if (down) listener.onStartDrag(this)
                down
            }
        }

        fun bind(row: QueueItem.Row) {
            this.row = row
            val ctx = itemView.context
            val song = row.track.song
            title.text = song.title
            subtitle.text = if (row.unavailable) ctx.getString(R.string.ytm_not_available_offline) else song.artist
            // Offline, a song that needs the network is dimmed (the player passes over it).
            // (its parts, not the row: the swipe handling sets the row's own alpha back)
            val dim = if (row.unavailable) DEAD_ALPHA else 1f
            title.alpha = dim
            subtitle.alpha = dim
            art.alpha = dim
            if (boundUri != song.thumbnailUrl || art.drawable == null) {
                boundUri = song.thumbnailUrl
                art.setImageDrawable(null)
                Artwork.load(art, song.thumbnailUrl)
            }
            more.contentDescription = ctx.getString(R.string.row_more, song.title)
            handle.contentDescription = ctx.getString(R.string.queue_drag, song.title)
            bindEditing(animate = false)
            bindPlaying(row)
            bindActions(row)
        }

        fun bindPlaying(row: QueueItem.Row) {
            this.row = row
            val ctx = itemView.context
            val now = row.place == RowPlace.NOW
            if (now) {
                val mark = artBox.foreground as? PlayingMark ?: PlayingMark(ctx, dim = true).also {
                    edge = artBox.foreground
                    artBox.foreground = it
                }
                mark.setPlaying(row.playing)
                glyph.alpha = 0f
            } else if (artBox.foreground is PlayingMark) {
                stopMark()
                artBox.foreground = edge
                glyph.alpha = 1f
            }
            paint()
            val said = "${row.track.song.title}, ${subtitle.text}"
            itemView.contentDescription = if (now) ctx.getString(R.string.queue_now_playing_row, said) else said
        }

        /**
         * The check box, the place of what is beside it, and More or the handle, as editing says; in a movement when [animate]. The song
         * playing now cannot be taken out from under itself: it moves over with the others, and has no box.
         */
        fun bindEditing(animate: Boolean) {
            val row = row ?: return
            val on = picked != null
            val pickable = on && row.place != RowPlace.NOW
            val chosen = pickable && row.track.key in picked.orEmpty()
            check.isChecked = chosen
            itemView.isActivated = chosen
            ViewCompat.setStateDescription(itemView, if (pickable) itemView.context.getString(if (chosen) R.string.selected else R.string.not_selected) else null)
            val movable = row.place.draggable && on
            handle.visibility = if (movable) View.VISIBLE else View.INVISIBLE
            more.visibility = if (on) View.INVISIBLE else View.VISIBLE
            // The words end where the handle begins, though they have moved over.
            val room = if (on) shift.roundToInt() else 0
            if (words.paddingEnd != room) words.setPaddingRelative(words.paddingStart, words.paddingTop, room, words.paddingBottom)
            val stays = on == shownEditing
            shownEditing = on
            // Another row was picked: this one stands, or is on its way, where it should be.
            if (animate && stays) return
            val moves = animate && itemView.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()
            val to = if (!on) 0f else if (itemView.layoutDirection == View.LAYOUT_DIRECTION_RTL) -shift else shift
            if (!moves) {
                content.animate().cancel()
                check.animate().cancel()
                content.translationX = to
                check.alpha = if (pickable) 1f else 0f
                check.visibility = if (pickable) View.VISIBLE else View.INVISIBLE
                return
            }
            content.animate().translationX(to).setDuration(SLIDE_MS).setInterpolator(SLIDE).start()
            check.animate().cancel()
            // The check box fades over the whole of the words' way, both ways; it does not grow (the queue is not like the lists here).
            if (pickable && check.visibility != View.VISIBLE) {
                check.visibility = View.VISIBLE
                check.alpha = 0f
            }
            check.animate().alpha(if (pickable) 1f else 0f).setDuration(SLIDE_MS).setInterpolator(SLIDE)
                .withEndAction { if (!pickable) check.visibility = View.INVISIBLE }.start()
        }

        override fun paint() {
            val c = colours ?: return
            title.setTextColor(c.title)
            subtitle.setTextColor(c.secondary)
            val secondary = ColorStateList.valueOf(c.secondary)
            handle.imageTintList = secondary
            more.imageTintList = secondary
            // A song with no cover: a faint box of the page's own text colour, not the theme's grey.
            (artBox.background as? GradientDrawable)?.setColor(ColorUtils.setAlphaComponent(c.title, BOX_ALPHA))
            glyph.imageTintList = secondary
            if (itemView.background != null) {
                itemView.background = null
                itemView.foreground = ThemeColors.roundedRipple(itemView.context, ROW_RIPPLE_DP)
            }
        }

        fun stopMark() {
            (artBox.foreground as? PlayingMark)?.setPlaying(false)
        }

        /**
         * TalkBack cannot swipe or drag: the row offers what the swipes do (Remove, and Play next or Add to queue on a row of the list
         * or autoplay), and Move up and Move down.
         */
        private fun bindActions(row: QueueItem.Row) {
            actions.forEach { ViewCompat.removeAccessibilityAction(itemView, it) }
            val ctx = itemView.context
            val added = ArrayList<Int>()
            if (row.place.removable) {
                added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.queue_swipe_remove)) { _, _ ->
                    listener.onRemove(row); true
                }
            }
            if (row.place.queueable) {
                val label = if (listener.swipePlaysNext()) R.string.queue_swipe_play_next else R.string.queue_swipe_add_to_queue
                added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(label)) { _, _ ->
                    listener.onMoveToUserQueue(row); true
                }
            }
            if (row.place.draggable) {
                added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.queue_move_up)) { _, _ -> moveByAction(-1) }
                added += ViewCompat.addAccessibilityAction(itemView, ctx.getString(R.string.queue_move_down)) { _, _ -> moveByAction(1) }
            }
            actions = added.toIntArray()
        }

        private fun moveByAction(by: Int): Boolean {
            val row = row ?: return false
            val from = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return false
            val before = rowsOf(row.place)
            if (!move(from, from + by)) return false
            listener.onMovedByAction(row, before)
            return true
        }
    }

    private class Diff(private val old: List<QueueItem>, private val new: List<QueueItem>) : DiffUtil.Callback() {
        override fun getOldListSize() = old.size
        override fun getNewListSize() = new.size

        override fun areItemsTheSame(o: Int, n: Int): Boolean {
            val a = old[o]
            val b = new[n]
            return when {
                a is QueueItem.Top && b is QueueItem.Top -> true
                a is QueueItem.Row && b is QueueItem.Row -> a.track.key == b.track.key
                else -> a == b
            }
        }

        override fun areContentsTheSame(o: Int, n: Int) = old[o] == new[n]

        override fun getChangePayload(o: Int, n: Int): Any? {
            val a = old[o]
            val b = new[n]
            return if (a is QueueItem.Row && b is QueueItem.Row && a.copy(playing = b.playing) == b) PLAYING_CHANGED else null
        }
    }

    companion object {
        private const val TYPE_TOP = 0
        private const val TYPE_ROW = 1
        private const val TYPE_NOTE = 2
        private const val NOTE_ID = -100L
        private const val TOP_ID = -101L
        private const val FIRST_ROW_ID = 1L
        private val PLAYING_CHANGED = Any()

        /** A song that can't play, and the order while songs are picked. */
        private const val DEAD_ALPHA = 0.4f
        private const val BOX_ALPHA = 0x1F
        private const val ROW_RIPPLE_DP = 14f
        private const val MORE_RIPPLE_DP = 12f
        private const val ORDER_RIPPLE_DP = 6f

        /** Editing begins and ends, as One UI 9.5's lists do it: the rows move over as the boxes grow; the boxes come in, and go, sooner. */
        const val SLIDE_MS = 300L
        val SLIDE = PathInterpolator(0.33f, 0f, 0.3f, 1f)
    }
}
