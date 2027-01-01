package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.ui.spotify.PlayerSources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.common.GoToTop
import com.fahadali.onemusic.ui.common.dissolveAtEnds
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.fahadali.onemusic.ui.player.queue.QueueAdapter
import com.fahadali.onemusic.ui.player.queue.QueueItem
import com.fahadali.onemusic.ui.player.queue.QueueList
import com.fahadali.onemusic.ui.player.queue.QueuePage
import com.fahadali.onemusic.ui.player.queue.QueueViewModel
import com.fahadali.onemusic.ui.player.queue.RowPlace
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The queue in Now Playing, at its button (a long press opens the queue's own page). The rows are that page's ([QueueList]): play, move,
 * swipe away with Undo; it opens at the song playing now, with a line over the first row that says the songs' order and how far along
 * they are. The rows run under the page's bar, whose buttons get glass behind them while they do.
 *
 * - **On a phone** it has the cover's place, over all of the page above the controls: the cover fades out and the queue fades in, the
 *   song's name goes at once and comes back slowly. It gives way to the lyrics and to a music video, as they do to it, and ends as the
 *   player folds into the mini player; a turn with it open keeps it.
 * - **On a large screen** it stands open beside the player from the start, and moves in and out there ([PlayerPageLayout.queueShare]).
 *   Whether it does is kept for the next time ([DeviceKeys.QUEUE_BESIDE]).
 */
class NowPlayingQueue(
    private val activity: AppCompatActivity,
    private val root: View,
    private val page: PlayerPageLayout,
    private val button: ImageButton,
    /** A phone's queue took this much of the cover, and of the song's name (0..1). */
    private val onCover: (cover: Float, title: Float) -> Unit,
    /** It opens in the cover's place: the lyrics go. Whether they were there. */
    private val onOpen: () -> Boolean,
    /** The music video gives way: the song itself plays on. */
    private val onLeaveVideo: () -> Unit,
) {
    private val slot: FrameLayout = root.findViewById(R.id.np_queue_slot)
    private val plateStart: PagePlate = root.findViewById(R.id.np_plate_start)
    private val plateEnd: PagePlate = root.findViewById(R.id.np_plate_end)
    private val viewModel: QueueViewModel by lazy { ViewModelProvider(activity, QueueViewModel.Factory)[QueueViewModel::class.java] }
    private var view: View? = null
    private var head: View? = null
    private var queue: QueueList? = null
    private var colors: NowPlayingPage.PageColors? = null
    private var openness = 1f

    /** The player stands open: false until it first does ([openness] is 1 before the sheet is first moved). */
    private var open = false
    private var videoShowing = false

    /** It has a place of its own beside the player. As the page was made: folded, it is asked once more what to keep, on the new screen already. */
    private val beside: Boolean = page.large

    private val shown = Fade { apply() }
    private val coverGone = Fade { apply() }
    private val titleGone = Fade { apply() }
    private val share = Fade { page.queueShare = it }

    /** The queue shows. */
    var on = false
        private set

    private val headHeight = activity.resources.getDimensionPixelSize(R.dimen.player_queue_head)
    private val headAbove = activity.resources.getDimensionPixelSize(R.dimen.player_queue_head_above)
    private val headBelow = activity.resources.getDimensionPixelSize(R.dimen.player_queue_head_below)

    init {
        button.setOnClickListener {
            Haptics.tick(it)
            toggle()
        }
        button.setOnLongClickListener {
            if (PlayerSources.spotify.value != null) ConnectQueueSheet.show(activity) else QueueActivity.open(activity)
            true
        }
        val registry = activity.savedStateRegistry
        val restored = if (registry.isRestored) registry.consumeRestoredStateForKey(STATE_KEY) else null
        runCatching { registry.registerSavedStateProvider(STATE_KEY) { bundleOf(STATE_ON to (on && !beside)) } }
        if (beside) {
            on = activity.graph.device[DeviceKeys.QUEUE_BESIDE]
            share.to(if (on) 1f else 0f, ms = 0)
            // Its rows are made before they are asked for, but not while the app starts.
            if (on) root.postDelayed(::ensureView, MADE_AFTER_MS)
        } else if (restored?.getBoolean(STATE_ON) == true) {
            on = true
            for (fade in listOf(shown, coverGone, titleGone)) fade.to(1f, ms = 0)
            ensureView()
        }
        renderButton()
    }

    fun toggle() {
        if (PlayerSources.spotify.value != null) ConnectQueueSheet.show(activity)
        else if (on) close(animate()) else open()
    }

    /** Temporarily put away the local queue without changing its saved large-screen preference. */
    fun onSpotify(showing: Boolean) {
        if (showing) close(animate = false, remember = false)
        else if (beside && activity.graph.device[DeviceKeys.QUEUE_BESIDE] && !on) open()
    }

    private fun open() {
        val animate = animate()
        on = true
        ensureView()
        if (beside) {
            activity.graph.device[DeviceKeys.QUEUE_BESIDE] = true
            share.to(1f, if (animate) BESIDE_MS else 0)
        } else {
            val overLyrics = onOpen()
            // The music video has the cover's place: back to the song, with the queue.
            if (videoShowing) onLeaveVideo()
            toNow()
            shown.to(1f, if (animate) IN_MS else 0)
            // The small cover over the lyrics has nowhere to fade from: it is on its way back to its place.
            coverGone.to(1f, if (animate && !overLyrics) OUT_MS else 0)
            titleGone.to(1f, ms = 0)
        }
        renderButton()
        syncPlates(animate)
    }

    /** The queue goes; a phone's cover has its place back. An undo on offer stays. */
    fun close(animate: Boolean, remember: Boolean = true) {
        if (!on) return
        on = false
        if (beside) {
            if (remember) activity.graph.device[DeviceKeys.QUEUE_BESIDE] = false
            share.to(0f, if (animate) BESIDE_MS else 0)
        } else {
            shown.to(0f, if (animate) OUT_MS else 0)
            coverGone.to(0f, if (animate) OUT_MS else 0)
            titleGone.to(0f, if (animate) IN_MS else 0)
        }
        renderButton()
        syncPlates(animate)
    }

    /** The lyrics take the cover's place: a phone's queue gives way. */
    fun giveWay(animate: Boolean) {
        if (!beside) close(animate)
    }

    fun onVideoShown(showing: Boolean) {
        videoShowing = showing
        if (showing) giveWay(animate())
    }

    /** The page came on screen. */
    fun onShown() {
        if (!on) return
        ensureView()
        toNow()
    }

    /** The song playing now right under the bar, those before it a scroll up away. */
    private fun toNow() {
        val rows = queue ?: return
        val items = rows.adapter.shown
        val now = items.indexOfFirst { it is QueueItem.Row && it.place == RowPlace.NOW }
        if (items.take(now.coerceAtLeast(0)).any { it is QueueItem.Row }) (rows.list.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(now, 0)
    }

    /** The panel has posed the page: the queue goes with the page's own fade once the sheet leaves its open place. */
    fun onPosed(expanded: Boolean, pageAlpha: Float) {
        open = expanded
        val now = if (expanded) 1f else pageAlpha
        if (now == openness) return
        openness = now
        apply()
        syncPlates(animate = false)
    }

    fun onCollapsed() {
        queue?.showUndo(null)
        giveWay(animate = false)
    }

    fun applyColors(c: NowPlayingPage.PageColors) {
        colors = c
        paint()
        renderButton()
    }

    /** The page was laid out: the rows start under its bar, with room for the line over them. */
    fun onPlaced(places: PlayerPlaces) {
        apply()
        val list = queue?.list ?: return
        // Not from within the layout this is told of.
        if (list.paddingTop != above(places) || list.paddingBottom != below(places)) list.post {
            val more = above(places) - list.paddingTop
            leaveRoom(list, places)
            list.scrollBy(0, -more)
        }
        syncPlates(animate = false)
    }

    private fun above(places: PlayerPlaces) = places.bar.bottom.roundToInt() + headAbove + headHeight + headBelow

    /** A phone's upright queue ends over the seek bar; the others reach down to the screen's edge. */
    private fun below(places: PlayerPlaces) = if (places.queue.bottom < page.height) 0 else page.insets.bottom + headBelow

    private fun leaveRoom(list: RecyclerView, places: PlayerPlaces) = list.updatePadding(top = above(places), bottom = below(places))

    /** Whether ([x], [y]) in the page's root is on the queue. */
    fun contains(x: Float, y: Float): Boolean {
        val v = view ?: return false
        if (!on || v.visibility != View.VISIBLE) return false
        val at = IntArray(2).also(v::getLocationInWindow)
        val mine = IntArray(2).also(root::getLocationInWindow)
        return Rect(at[0] - mine[0], at[1] - mine[1], at[0] - mine[0] + v.width, at[1] - mine[1] + v.height).contains(x.toInt(), y.toInt())
    }

    /** Whether a drag down that began at ([x], [y]) scrolls the rows back rather than closing the player. */
    fun claimsDownDrag(x: Float, y: Float): Boolean = contains(x, y) && queue?.list?.canScrollVertically(-1) == true

    /** Everything after the song playing now goes, with an Undo. */
    fun clear() = viewModel.clearUpcoming()

    /** There is something to clear. */
    val canClear: Boolean get() = viewModel.page.value.tracks.upcoming.isNotEmpty()

    fun release() {
        for (fade in listOf(shown, coverGone, titleGone, share)) fade.cancel()
        runCatching { activity.savedStateRegistry.unregisterSavedStateProvider(STATE_KEY) }
    }

    private fun ensureView() {
        if (view != null || activity.isDestroyed) return
        val v = LayoutInflater.from(activity).inflate(R.layout.view_now_playing_queue, slot, false)
        val list = v.findViewById<RecyclerView>(R.id.np_queue_list)
        val rows = QueueList(activity, list, viewModel, topLine = false, divided = false)
        rows.undoOver = root.findViewById(R.id.np_controls)
        endSoftly(list)
        GoToTop.on(list)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = follow()
        })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> follow() }
        val head = v.findViewById<View>(R.id.np_queue_head)
        v.findViewById<View>(R.id.np_queue_order).apply {
            background = ThemeColors.roundedRipple(activity, ORDER_RADIUS_DP)
            setOnClickListener(::pickOrder)
        }
        slot.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view = v
        this.head = head
        queue = rows
        page.places?.let { leaveRoom(list, it) }
        paint()
        apply()
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.page.collect {
                        rows.show(it)
                        renderHead(it)
                    }
                }
                launch { activity.graph.playbackClient.snapshot.map { it.shuffle }.distinctUntilChanged().collect { renderHead(viewModel.page.value) } }
                // With the player down, the page under it offers the undo.
                launch { viewModel.undoNotice.collect { if ((on && open) || it == null) rows.showUndo(it) } }
            }
        }
    }

    /** The rows dissolve at both ends: the library's way where it does so without a colour of its own, Android's before that. */
    private fun endSoftly(list: RecyclerView) {
        if (Build.VERSION.SDK_INT >= DISSOLVES_FROM) {
            list.dissolveAtEnds(underBar = false)
            list.seslSetFadingEdgeColor(Color.TRANSPARENT)
        } else {
            list.isVerticalFadingEdgeEnabled = true
            list.setFadingEdgeLength(activity.resources.getDimensionPixelSize(R.dimen.space_xl))
        }
    }

    // The line over the first row: it is drawn over the list and goes where the first row goes.

    private fun renderHead(page: QueuePage) {
        val v = view ?: return
        val order = activity.getString(if (viewModel.shuffle) R.string.player_queue_shuffled else R.string.player_queue_in_order)
        v.findViewById<TextView>(R.id.np_queue_order_name).text = order
        v.findViewById<View>(R.id.np_queue_order).contentDescription = activity.getString(R.string.player_queue_order, order)
        val now = page.tracks.nowPlaying
        v.findViewById<TextView>(R.id.np_queue_count).apply {
            // Counted over the player's whole queue, those before the ones shown included.
            text = if (now == null) "" else activity.getString(R.string.player_queue_count, now.timelineIndex + 1, now.timelineIndex + page.songCount)
            contentDescription = if (now == null) null else activity.getString(R.string.player_queue_count_spoken, now.timelineIndex + 1, now.timelineIndex + page.songCount)
        }
        v.post(::follow)
    }

    private fun pickOrder(anchor: View) {
        val popup = PopupMenu(activity, anchor)
        val inOrder: MenuItem = popup.menu.add(0, 0, 0, R.string.player_queue_in_order)
        val shuffled: MenuItem = popup.menu.add(0, 1, 1, R.string.player_queue_shuffled)
        popup.menu.setGroupCheckable(0, true, true)
        (if (viewModel.shuffle) shuffled else inOrder).isChecked = true
        popup.setOnMenuItemClickListener {
            if ((it === shuffled) != viewModel.shuffle) viewModel.toggleShuffle()
            true
        }
        popup.show()
    }

    private fun follow() {
        val head = head ?: return
        val list = queue?.list ?: return
        val first = list.layoutManager?.findViewByPosition(0)
        val shows = first != null || list.childCount == 0
        head.visibility = if (shows) View.VISIBLE else View.INVISIBLE
        if (shows) head.translationY = (first?.top ?: list.paddingTop).toFloat() - headBelow - headHeight
        syncPlates(animate())
        plateStart.look()
        plateEnd.look()
    }

    /** Glass behind the bar's buttons that stand over the queue, while rows are under them. */
    private fun syncPlates(animate: Boolean) {
        val under = on && openness >= 1f && queue?.list?.canScrollVertically(-1) == true
        plateStart.show(under, animate)
        plateEnd.show(under && !beside && page.places?.headed == 1f, animate)
    }

    private fun paint() {
        val c = colors ?: return
        plateStart.setColors(c.top, c.dark)
        plateEnd.setColors(c.top, c.dark)
        val v = view ?: return
        v.findViewById<TextView>(R.id.np_queue_order_name).setTextColor(c.secondary)
        v.findViewById<ImageView>(R.id.np_queue_order_glyph).imageTintList = ColorStateList.valueOf(c.secondary)
        v.findViewById<TextView>(R.id.np_queue_count).setTextColor(c.title)
        queue?.adapter?.colours = QueueAdapter.Colours(c.title, c.secondary)
    }

    private fun apply() {
        val open = if (beside) openness else PlayerSheetPose.smoothstep(NowPlayingLyrics.OPEN_FROM, 1f, openness)
        if (!beside) onCover(coverGone.value * open, titleGone.value * open)
        view?.let { v ->
            v.alpha = if (beside) open else shown.value * open
            v.visibility = if (v.alpha > 0f && (!beside || page.queueShare > 0f)) View.VISIBLE else View.INVISIBLE
        }
    }

    /** The button wears another glyph while the queue shows, in the same colour. */
    private fun renderButton() {
        button.isSelected = on
        button.setImageResource(if (on) R.drawable.ic_queue_shown else dev.oneuiproject.oneui.R.drawable.ic_oui_list_audio)
        colors?.let { button.imageTintList = ColorStateList.valueOf(it.icon) }
        ViewCompat.setStateDescription(button, activity.getString(if (on) R.string.now_playing_queue_on else R.string.now_playing_queue_off))
    }

    private fun animate() = root.isAttachedToWindow && root.isShown && ValueAnimator.areAnimatorsEnabled()

    private companion object {
        const val STATE_KEY = "now_playing_queue"
        const val STATE_ON = "on"
        const val ORDER_RADIUS_DP = 14f

        /** One UI 9.5's times: the queue in, the queue out and the cover either way, and a large screen's page moving over for it. */
        const val IN_MS = 400L
        const val OUT_MS = 250L
        const val BESIDE_MS = 400L
        const val MADE_AFTER_MS = 600L

        /** Android 16. */
        const val DISSOLVES_FROM = 36
    }
}
