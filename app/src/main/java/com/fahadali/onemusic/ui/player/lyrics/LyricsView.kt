package com.fahadali.onemusic.ui.player.lyrics

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSync
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.LyricsSizes
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.BusySpinner
import com.fahadali.onemusic.ui.common.EmptyStateView
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.oneuiproject.oneui.R as OneUiR

/**
 * The lyrics, native: big tight type with the line being sung crisp and the rest falling out of focus the further it is from it,
 * the words lit by a sweep as they are sung, and the list following the song a beat ahead of it.
 *
 * - **Clock:** readings ([setReading]) steer a [LyricClock] that runs on the frames; the frame loop ([LyricsFrameLoop]) runs only while
 *   the lyrics are on screen and the song plays.
 * - **Focus:** brightness, scale and blur fall away from the line being sung ([LyricsFrame]); a hand-over moves every row and the
 *   list on one curve, with the rows below the new line setting off a little later each. It runs on the same one frame callback,
 *   which stays posted while a hand-over is in flight even when the song is paused.
 * - **Browsing:** a drag by hand flattens the stack to one brightness, clears the blur and stops following. Following comes back
 *   600 ms after the list stops when the line being sung is on screen, else after 5 s; never while paused.
 * - **Controls:** a drag of 20 dp up asks for the player's controls to hide, down to come back ([Listener.onControlsWanted]); with
 *   the controls hidden, a tap on the lower half brings them back.
 * - **Taps:** a line seeks to it (offset applied); a long press is passed on ([Listener.onLineLongPress]).
 * - **Sub lines:** a translation or pronunciation ([LyricsContent.Lines.subs]) opens under each line (its room grows, the words slide
 *   down from behind the line and fade up, 460 ms) and folds away (260 ms); built off the main thread like the lines.
 * - **Picking** ([setPicking]): following stops, every line steps back from its far edge for a check at its start, the picked ones
 *   lit; a tap picks or drops a line ([Listener.onLinePicked]) and a bar at the bottom says how many, with Cancel and Share.
 * - **States:** a spinner while looking, plain unsynced text, and One UI empty states for not found, offline and instrumental.
 *
 * Reduce motion (animator scale 0): no blur, no scale, no stagger and no swell; the list jumps, the sweep steps a word at a time.
 */
class LyricsView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs), LyricsFrameLoop.Target, LyricsAdapter.RowListener {

    /** What the view asks of its host. */
    interface Listener {
        /** Seek the song to [positionMs] (a line was tapped; the offset is already applied). */
        fun onSeekTo(positionMs: Long)

        /** A line was long-pressed (picking lines to share). True if it was taken. */
        fun onLineLongPress(index: Int): Boolean = false

        /** The reader scrolled on (hide the player's controls) or back (show them). */
        fun onControlsWanted(shown: Boolean) {}

        /** "Search other sources" on the not-found state. */
        fun onSearchOtherSources() {}

        /** "Turn off Offline mode" on the offline state. */
        fun onTurnOffOfflineMode() {}

        /** While picking, line [index] was tapped (pick it or drop it). */
        fun onLinePicked(index: Int) {}

        /** The pick bar's Share. */
        fun onPickShare() {}

        /** The pick bar's Cancel. */
        fun onPickCancel() {}
    }

    var listener: Listener? = null

    /** The time base (tests hand in their own). */
    var time: LyricsTime = LyricsTime.SYSTEM

    private val dm = resources.displayMetrics
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm)

    val frame = LyricsFrame(resources)
    private val playhead = LyricPlayhead()
    private var clock = LyricClock(0)
    private val loop = LyricsFrameLoop(this)
    private var needRestart = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val layouts = LyricsLayouts(scope, Dispatchers.Default).also { it.onReady = { onLayoutsReady() } }

    /** Where the StaticLayouts are built (tests hand in their own). */
    var worker: CoroutineDispatcher
        get() = layouts.worker
        set(value) {
            layouts.worker = value
        }
    private val gutterPx = resources.getDimensionPixelSize(R.dimen.now_playing_side)
    private val adapter = LyricsAdapter(frame, layouts, gutterPx, this)
    private val manager = LinearLayoutManager(context)
    val list: LyricsList = LyricsList(context).apply {
        layoutManager = manager
        adapter = this@LyricsView.adapter
        itemAnimator = null
        setHasFixedSize(true)
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
        visibility = GONE
    }

    private val spinner = BusySpinner(context).apply { isIndeterminate = true }
    private val finding = TextView(context).apply {
        setText(R.string.lyrics_finding)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, FINDING_SP)
        gravity = Gravity.CENTER
        visibility = INVISIBLE
    }
    private val loading = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(spinner, LinearLayout.LayoutParams(dp(SPINNER_DP).roundToInt(), dp(SPINNER_DP).roundToInt()))
        addView(finding, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12f).roundToInt()
        })
        visibility = GONE
    }
    private val empty = EmptyStateView(context).apply { visibility = GONE }

    /** The bar at the bottom while picking: "N selected", Cancel, Share. */
    val pickBar = LyricsPickBar(context).apply {
        visibility = GONE
        onCancel = { listener?.onPickCancel() }
        onShare = { listener?.onPickShare() }
    }
    private var pickAnimator: ValueAnimator? = null
    private var subAnimator: ValueAnimator? = null

    /** The sub lines being swapped: the layouts' next build is a sub-line change only (no placing afresh). */
    private var subsRebuild = false

    /** Sub lines are waiting for their layouts, to open once they are in. */
    private var openWhenBuilt = false
    private var content: LyricsContent? = null
    private var placed = false
    private var browsing = false
    private var userScrolling = false
    private var travel = 0
    private val controlsSlop = dp(LyricsMotion.CONTROLS_SCROLL_SLOP_DP)
    private val tapSlop = ViewConfiguration.get(context).scaledTouchSlop * LyricsMotion.TAP_SLOP_FACTOR
    private var lifecycleOwner: LifecycleOwner? = null
    private var settingsJob: Job? = null
    private var lighterLyrics = false
    private var lyricsSize = LyricsSizes.MEDIUM
    private var lyricsFace: android.graphics.Typeface? = null

    // The hand-over in flight: the rows' settle and the list's follow scroll, both read off one animator's time.
    /** When the running settle and scroll started (frame time, ms); [IDLE] when none, [NEXT_FRAME] until the next frame dates it. */
    private var settleFrom = IDLE
    private var scrollFrom = IDLE
    private var frameMs = 0L
    private var lastFrameMs = 0L
    private var frameStepMs = DEFAULT_FRAME_MS
    private var scrollMs = 0L
    private var scrollDistance = 0f
    private var scrollTarget = -1
    private var pendingFollow = -1
    private var activeCount = 0
    private val easing = LyricsMotion.easing()

    /** The lyrics are on screen and the sheet has settled (the host's call): frames run only then. */
    var shown: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) needRestart = true
            loop.shown = value
        }

    /** The player's controls are showing (with them hidden, a tap on the lower half asks for them back). */
    var controlsShown: Boolean = true

    /**
     * Where the lyrics are cut off below (px from this view's top; the top of the player's controls), or -1 for no cut. Lines within
     * [LyricsMotion.EDGE_FADE_DP] of it fade out line by line (and with a cut set, lines near the top too): no fading-edge layer.
     */
    var fadeEdge: Int = -1
        set(value) {
            if (field == value) return
            field = value
            applyEdge()
            placeStates()
        }
    private val edgeRamp = dp(LyricsMotion.EDGE_FADE_DP)

    /** The air under a row's last line, which may go over the cut. */
    private val edgeSlack = dp(EDGE_SLACK_DP)

    /** Each row's fade by its distance from [fadeEdge]. Rows are never made or measured here. */
    private fun applyEdge() {
        val edge = fadeEdge
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            val centre = (child.top + child.bottom) / 2f + child.translationY
            // Lines leaving under the top of the lyrics fade too, so neither end is a hard cut.
            val top = (centre / edgeRamp).coerceIn(0f, 1f)
            // Below by its last line: a row the cut would go through is gone by then.
            val below = ((edge - list.top) - (child.bottom + child.translationY) + edgeSlack) / edgeRamp
            val factor = if (edge < 0) 1f else minOf(top, below.coerceIn(0f, 1f))
            if (child is LyricRowView) child.edgeAlpha = factor else child.alpha = factor
        }
    }

    /** Whether the list is being browsed by hand (tests). */
    val isBrowsing: Boolean get() = browsing

    /** The frame loop (tests). */
    val frameLoop: LyricsFrameLoop get() = loop

    /** Where the lyrics are drawn now (song ms). */
    val positionMs: Long get() = frame.positionMs

    private val lifecycleObserver = LifecycleEventObserver { owner, _ ->
        val started = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (started && !loop.started) needRestart = true
        loop.started = started
    }

    private val resume = Runnable { endBrowsing() }
    private val showFinding = Runnable { finding.visibility = VISIBLE }

    init {
        clipChildren = false
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(loading, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(pickBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) = onListScrollState(newState)
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                onListScrolled(dy)
                applyEdge()
            }
        })
        list.laidOut = {
            applyEdge()
            afterListLayout()
        }
        setColors(0xFFFFFFFF.toInt())
    }

    // ---------------------------------------------------------------- what to show

    /** Shows [content]: the lyrics, or one of the states. */
    fun show(content: LyricsContent) {
        if (content == this.content) return
        val before = this.content
        this.content = content
        removeCallbacks(showFinding)
        when (content) {
            is LyricsContent.Lines -> {
                if (content.lines.isEmpty() || content.lines.all { it.isGap }) return showEmpty(LyricsContent.Instrumental)
                val previous = before as? LyricsContent.Lines
                if (previous != null && previous.key == content.key && previous.lines === content.lines && previous.sync == content.sync) {
                    // Only the lines under them changed.
                    applySubs(content.subs, animate = true)
                    return
                }
                loading.visibility = GONE
                empty.visibility = GONE
                val newSong = previous?.key != content.key
                // The same song in other letters, or spelled better: the words change where they stand.
                if (newSong || list.visibility != VISIBLE) comeOn(list)
                frame.synced = content.sync != LyricsSync.NONE
                frame.focus = LyricFocus(content.lines)
                if (newSong) {
                    clock = LyricClock(playhead.positionMs)
                    needRestart = true
                    placed = false
                    endBrowsingNow()
                    stopScroll()
                    frame.latest = -1
                    frame.scrollLine = -1
                    frame.focusLine = -1
                    activeCount = 0
                    cancelSubAnimation()
                    frame.subOpen = 0f
                    openWhenBuilt = false
                    subsRebuild = false
                }
                layouts.setLines(content.lines)
                if (content.subs != null) applySubs(content.subs, animate = false)
                requestLayouts()
                adapter.notifyDataSetChanged()
                syncLoop()
            }
            LyricsContent.Loading -> {
                list.visibility = GONE
                empty.visibility = GONE
                comeOn(loading)
                finding.visibility = INVISIBLE
                postDelayed(showFinding, LyricsMotion.FINDING_TEXT_DELAY_MS)
                syncLoop()
            }
            else -> showEmpty(content)
        }
    }

    /** [view] in the others' place: it fades in, so one song's words never cut to the next one's. */
    private fun comeOn(view: View) {
        view.visibility = VISIBLE
        view.animate().cancel()
        if (!shown || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
            view.alpha = 1f
            return
        }
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(COME_MS).start()
    }

    private fun showEmpty(content: LyricsContent) {
        list.visibility = GONE
        loading.visibility = GONE
        comeOn(empty)
        when (content) {
            is LyricsContent.Offline -> {
                empty.bind(
                    OneUiR.drawable.ic_oui_wifi_no_connection,
                    R.string.lyrics_offline_title,
                    if (content.offlineMode) R.string.lyrics_offline_mode_text else R.string.lyrics_offline_text,
                )
                if (content.offlineMode) {
                    empty.setAction(R.string.ytm_offline_turn_off, tonal = true) { listener?.onTurnOffOfflineMode() }
                } else {
                    empty.setAction(0)
                }
            }
            LyricsContent.Instrumental -> {
                empty.bind(R.drawable.ic_lyrics, R.string.lyrics_instrumental_title, R.string.lyrics_instrumental_text)
                empty.setAction(0)
            }
            else -> {
                empty.bind(R.drawable.ic_lyrics, R.string.lyrics_not_found_title, R.string.lyrics_not_found_text)
                empty.setAction(R.string.lyrics_search_other_sources, tonal = true) { listener?.onSearchOtherSources() }
            }
        }
        syncLoop()
    }

    // ---------------------------------------------------------------- the lines under the lines

    /** Hands the layouts [subs] (null: none): shown ones fold away first, new ones open once their layouts are built. */
    private fun applySubs(subs: List<LyricLine>?, animate: Boolean) {
        if (subs === layouts.wantedSubs && !(subs == null && frame.subOpen > 0f)) return
        val moving = animate && !frame.reduceMotion && ValueAnimator.areAnimatorsEnabled() && isAttachedToWindow
        if (layouts.shownSubs != null && frame.subOpen > 0f) {
            animateSubs(0f, moving) { swapSubs(subs, moving) }
        } else {
            swapSubs(subs, moving)
        }
    }

    private var openAnimated = true

    private fun swapSubs(subs: List<LyricLine>?, animate: Boolean) {
        openWhenBuilt = subs != null
        openAnimated = animate
        if (subs === layouts.shownSubs && layouts.current) {
            if (subs != null) animateSubs(1f, animate, null)
            return
        }
        subsRebuild = layouts.ready
        layouts.setSubs(subs)
    }

    private fun animateSubs(target: Float, animate: Boolean, end: (() -> Unit)?) {
        cancelSubAnimation()
        if (!animate || frame.subOpen == target) {
            setSubOpen(target)
            end?.invoke()
            return
        }
        val opening = target > frame.subOpen
        val animator = ValueAnimator.ofFloat(frame.subOpen, target)
        subAnimator = animator.apply {
            duration = if (opening) LyricsMotion.SUB_OPEN_MS else LyricsMotion.SUB_CLOSE_MS
            interpolator = if (opening) LyricsMotion.easing() else FastOutSlowInInterpolator()
            addUpdateListener { setSubOpen(it.animatedValue as Float) }
            doOnEnd {
                if (subAnimator !== it) return@doOnEnd
                subAnimator = null
                end?.invoke()
            }
            start()
        }
    }

    private fun cancelSubAnimation() {
        val running = subAnimator
        subAnimator = null
        running?.cancel()
    }

    private fun setSubOpen(open: Float) {
        frame.subOpen = open
        for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricLineView)?.onSubOpen()
        applyEdge()
    }

    /** How far open the lines under the lyrics are (tests). */
    val subOpen: Float get() = frame.subOpen

    // ---------------------------------------------------------------- picking lines to share

    /** Whether lines are being picked (tests). */
    val isPicking: Boolean get() = frame.picking

    /**
     * Picking lines to share ([picking]) with [picks] chosen: following stops and the lines show checks; ended, following comes back
     * (while playing). A change of [picks] alone relights the lines.
     */
    fun setPicking(picking: Boolean, picks: Set<Int>) {
        val was = frame.picking
        frame.picks = picks.toSet()
        pickBar.setCount(picks.size)
        if (picking == was) {
            for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricLineView)?.onPickChanged()
            retarget(animate = true)
            return
        }
        frame.picking = picking
        if (picking) {
            removeCallbacks(resume)
            stopScroll()
            pickBar.visibility = VISIBLE
        } else if (!browsing) {
            follow(frame.focusLine, frame.focus.scrollLead(frame.positionMs))
        } else {
            scheduleResume()
        }
        retarget(animate = true)
        animatePick(if (picking) 1f else 0f)
    }

    private fun animatePick(target: Float) {
        val running = pickAnimator
        pickAnimator = null
        running?.cancel()
        val moving = !frame.reduceMotion && ValueAnimator.areAnimatorsEnabled() && isAttachedToWindow
        if (!moving) return setPickAmount(target)
        val animator = ValueAnimator.ofFloat(frame.pickAmount, target)
        pickAnimator = animator.apply {
            duration = LyricsMotion.PICK_MS
            interpolator = LyricsMotion.easing()
            addUpdateListener { setPickAmount(it.animatedValue as Float) }
            doOnEnd { if (pickAnimator === it) pickAnimator = null }
            start()
        }
    }

    private fun setPickAmount(amount: Float) {
        frame.pickAmount = amount
        pickBar.alpha = amount
        pickBar.translationY = pickBar.height * (1f - amount) * 0.5f
        if (amount == 0f && !frame.picking) pickBar.visibility = GONE
        for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricLineView)?.onPickChanged()
    }

    /** A picked line's check: its fill (the page's accent) and its tick (the colour on the accent); [surface]: the page under the bar. */
    fun setPickColors(fill: Int, tick: Int, surface: Int) {
        frame.checkFill = fill
        // The tick must read on the fill whatever the page hands over (a near-black accent on a light page comes with a dark
        // colour "on" it): too little contrast and it is drawn white or black, whichever the fill is further from.
        frame.checkTick = if (ColorUtils.calculateContrast(tick, ColorUtils.setAlphaComponent(fill, 0xFF)) >= MIN_TICK_CONTRAST) {
            tick
        } else if (ColorUtils.calculateLuminance(fill) > 0.4) {
            android.graphics.Color.BLACK
        } else {
            android.graphics.Color.WHITE
        }
        pickBar.setColors(frame.color, surface)
        list.invalidate()
    }

    /** The colour the words being sung glow in: the cover's own. */
    fun setGlowColor(color: Int) {
        if (frame.glowColor == color) return
        frame.glowColor = color
        if (frame.glowOn) adapter.repaint(list)
    }

    /** The text colour of the page under the lyrics (white on a dark frost, near-black on a light one). */
    fun setColors(text: Int) {
        frame.color = text
        frame.painter.setColor(text)
        spinner.tint(text)
        val secondary = ColorUtils.setAlphaComponent(text, SECONDARY_ALPHA)
        finding.setTextColor(secondary)
        empty.tint(secondary, text, secondary)
        empty.tintTonal(ColorUtils.setAlphaComponent(text, TONAL_FILL_ALPHA), text)
        pickBar.setColors(text)
        adapter.repaint(list)
        list.invalidate()
    }

    // ---------------------------------------------------------------- the clock

    /** A new reading of the playhead. */
    fun setReading(reading: PositionReading) {
        val wasPlaying = playhead.isPlaying
        playhead.set(reading)
        if (reading.playing && !wasPlaying) needRestart = true
        if (!reading.playing) removeCallbacks(resume)
        syncLoop()
        takeReadingNow()
        if (reading.playing && !wasPlaying && browsing && !userScrolling) scheduleResume()
    }

    /** The lyrics offset (ms; a positive offset shows each line later). */
    fun setOffsetMs(offsetMs: Int) {
        if (offsetMs == playhead.offsetMs) return
        playhead.setOffset(offsetMs)
        takeReadingNow()
    }

    /** Outside a running frame loop a reading is taken at once (a paused seek lands; a hidden list keeps up with the song). */
    private fun takeReadingNow() {
        if (loop.posted && playhead.isPlaying) return
        val active = isAttachedToWindow && shown && loop.started
        val p = clock.observe(playhead.positionMs, playhead.sampledAtMs, playhead.discontinuity, playhead.isPlaying, time.nowMs(), active)
        if (p != LyricClock.RUNNING) renderAt(p)
    }

    private fun syncLoop() {
        val lines = content as? LyricsContent.Lines
        loop.playing = playhead.isPlaying && lines != null && frame.synced
    }

    override fun onLyricsFrame(frameTimeNanos: Long) {
        if (needRestart) {
            clock.restart()
            needRestart = false
        }
        val ms = frameTimeNanos / 1_000_000L
        val step = ms - lastFrameMs
        frameStepMs = if (lastFrameMs > 0L && step in 1L..MAX_FRAME_MS) step else DEFAULT_FRAME_MS
        lastFrameMs = ms
        frameMs = ms
        val now = time.elapsedMs(frameTimeNanos)
        renderAt(clock.frame(now, playhead.positionMs, playhead.sampledAtMs, playhead.discontinuity))
        stepMotion()
    }

    /** Draws the lyrics at song position [positionMs]: the rows redraw what moved, and a new line starts a hand-over. */
    private fun renderAt(positionMs: Long) {
        frame.positionMs = positionMs
        if (!layouts.ready || !frame.synced) return
        val focus = frame.focus
        val latest = focus.latestAt(positionMs)
        val scrollLine = focus.firstActive(positionMs)
        var count = 0
        if (scrollLine >= 0) for (i in scrollLine..latest) if (focus.isActive(i, positionMs, latest)) count++
        val leadLine = focus.firstActive(positionMs + focus.scrollLead(positionMs))
        val focusLine = if (leadLine >= 0) leadLine else scrollLine
        val focusChanged = latest != frame.latest || scrollLine != frame.scrollLine || count != activeCount
        val headingChanged = focusLine != frame.focusLine
        frame.latest = latest
        frame.scrollLine = scrollLine
        frame.focusLine = focusLine
        activeCount = count
        frame.reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        if (focusChanged) retarget(animate = placed)
        if (headingChanged && placed && !browsing && !frame.picking) follow(focusLine, focus.scrollLead(positionMs))
        if (headingChanged && browsing && !frame.picking) maybeResumeSooner()
        for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricRowView)?.onFrame()
    }

    // ---------------------------------------------------------------- focus and follow

    /** Every row takes its new targets; with [animate] they move there on the settle curve. */
    private fun retarget(animate: Boolean) {
        val animated = animate && !frame.reduceMotion
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i) as? LyricRowView ?: continue
            row.aim(animated)
            row.invalidate()
        }
        if (animated) {
            settleFrom = startMotion()
        }
    }

    /** Heads the list for line [index] (a beat ahead of the song), over [leadMs]. */
    private fun follow(index: Int, leadMs: Long) {
        if (index < 0 || list.height == 0) return
        val position = adapter.positionOf(index)
        val view = manager.findViewByPosition(position)
        if (frame.reduceMotion) {
            manager.scrollToPositionWithOffset(position, offsetFor(index))
            return
        }
        if (view == null) {
            // Somewhere off screen (a seek, a long break scrolled past): jump near it, then move the last stretch once it is laid out.
            val first = manager.findFirstVisibleItemPosition()
            val below = first == RecyclerView.NO_POSITION || position > first
            val near = (list.height * NEAR_SHARE).roundToInt()
            manager.scrollToPositionWithOffset(position, offsetFor(index) + if (below) near else -near)
            pendingFollow = index
            scrollMs = leadMs
            return
        }
        val distance = (view.top - anchorTop(view.height)).toFloat()
        if (abs(distance) < 1f) return
        scrollTarget = index
        scrollDistance = distance
        scrollMs = leadMs.coerceAtLeast(1L)
        scrollFrom = startMotion()
    }

    /** A settle or scroll starts: dated by the next frame, which the frame loop is kept running for. */
    private fun startMotion(): Long {
        loop.settling = true
        return NEXT_FRAME
    }

    /** One frame of the hand-over. A part started since the last frame counts as one frame in, so its first frame already moves. */
    private fun stepMotion() {
        if (settleFrom == NEXT_FRAME) settleFrom = frameMs - frameStepMs
        if (scrollFrom == NEXT_FRAME) scrollFrom = frameMs - frameStepMs
        val total = frameMs
        var running = false
        if (settleFrom != IDLE) {
            val t = ((total - settleFrom).toFloat() / LyricsMotion.SETTLE_MS).coerceIn(0f, 1f)
            val f = easing.getInterpolation(t)
            for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricRowView)?.settle(f)
            if (t >= 1f) settleFrom = IDLE else running = true
        }
        if (scrollFrom != IDLE) {
            val elapsed = (total - scrollFrom).toFloat()
            val t = (elapsed / scrollMs).coerceIn(0f, 1f)
            val e = easing.getInterpolation(t)
            val target = manager.findViewByPosition(adapter.positionOf(scrollTarget))
            if (target != null) {
                // Measured against where the line is now, so a break closing above it does not throw the scroll off.
                val now = target.top - anchorTop(target.height)
                val dy = (now - scrollDistance * (1f - e)).roundToInt()
                if (dy != 0) list.scrollBy(0, dy)
            }
            stagger(elapsed, e)
            if (elapsed >= scrollMs * (1f + LyricsMotion.STAGGER_FRACTION * LyricsMotion.STAGGER_STEPS)) {
                scrollFrom = IDLE
                clearTrails()
            } else {
                running = true
            }
        }
        loop.settling = running
        if (fadeEdge >= 0 && scrollFrom != IDLE) applyEdge()
    }

    /** The rows past the line being scrolled to trail the list a little each, and catch up as it lands. */
    private fun stagger(elapsed: Float, listEase: Float) {
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i) as? LyricRowView ?: continue
            val index = row.index
            val behind = if (scrollDistance >= 0f) index - scrollTarget else scrollTarget - index
            if (behind <= 0) {
                row.trail = 0f
                continue
            }
            val delay = (if (behind > LyricsMotion.STAGGER_STEPS) LyricsMotion.STAGGER_STEPS else behind) * LyricsMotion.STAGGER_FRACTION * scrollMs
            val rowEase = easing.getInterpolation(((elapsed - delay) / scrollMs).coerceIn(0f, 1f))
            row.trail = scrollDistance * (listEase - rowEase)
        }
    }

    private fun clearTrails() {
        for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricRowView)?.trail = 0f
    }

    private fun stopScroll() {
        scrollFrom = IDLE
        pendingFollow = -1
        clearTrails()
        if (settleFrom == IDLE) loop.settling = false
    }

    /** Drops any hand-over in flight, the rows put straight at their targets (detached). */
    private fun stopMotion() {
        if (settleFrom != IDLE) for (i in 0 until list.childCount) (list.getChildAt(i) as? LyricRowView)?.settle(1f)
        settleFrom = IDLE
        stopScroll()
        lastFrameMs = 0L
    }

    /** Where a row [height] tall sits when it is the line being read: on the top padding, or centred in a wide pane. */
    private fun anchorTop(height: Int): Int = if (centred) list.height / 2 - height / 2 else list.paddingTop

    /** [LinearLayoutManager.scrollToPositionWithOffset]'s offset that puts line [index] where it is read. */
    private fun offsetFor(index: Int): Int = if (centred) -(rowHeight(index) / 2) else 0

    private fun rowHeight(index: Int): Int = layouts.at(index)?.height ?: 0

    private val centred: Boolean get() = frame.wide && frame.synced

    private fun afterListLayout() {
        if (!layouts.ready) return
        if (!placed) {
            // The list had no height when the rows came in: placed after this pass.
            list.post { if (!placed) place() }
            return
        }
        val pending = pendingFollow
        if (pending >= 0) {
            pendingFollow = -1
            // After the pass, not inside it: a scroll asked for during a layout pass is lost.
            list.post { follow(pending, scrollMs) }
        }
    }

    /** The first placement for a song: the line being sung put where it is read, at once. */
    private fun place() {
        if (list.height == 0 || adapter.itemCount == 0) return
        placed = true
        val index = if (frame.synced) frame.focusLine.coerceAtLeast(0) else 0
        val position = if (frame.synced) adapter.positionOf(index) else 0
        manager.scrollToPositionWithOffset(position, if (frame.synced) offsetFor(index) else 0)
        list.post { retarget(animate = false) }
    }

    // ---------------------------------------------------------------- browsing by hand

    private fun onListScrollState(state: Int) {
        when (state) {
            RecyclerView.SCROLL_STATE_DRAGGING -> {
                userScrolling = true
                travel = 0
                removeCallbacks(resume)
                if (!browsing && frame.synced) {
                    browsing = true
                    frame.browsing = true
                    stopScroll()
                    retarget(animate = true)
                }
            }
            RecyclerView.SCROLL_STATE_IDLE -> if (userScrolling) {
                userScrolling = false
                scheduleResume()
            }
        }
    }

    private fun onListScrolled(dy: Int) {
        if (!userScrolling || dy == 0 || frame.picking) return
        if (travel != 0 && (travel > 0) != (dy > 0)) travel = 0
        travel += dy
        // The list going forward (finger up) is reading on: the controls make way. Back the other way brings them.
        if (travel >= controlsSlop) {
            travel = 0
            listener?.onControlsWanted(false)
        } else if (travel <= -controlsSlop) {
            travel = 0
            listener?.onControlsWanted(true)
        }
    }

    private fun scheduleResume() {
        removeCallbacks(resume)
        if (!browsing || !playhead.isPlaying || userScrolling || frame.picking) return
        postDelayed(resume, if (headingOnScreen()) LyricsMotion.RESUME_ON_SCREEN_MS else LyricsMotion.RESUME_OFF_SCREEN_MS)
    }

    /** The line came into view while browsing: following comes back on the shorter wait. */
    private fun maybeResumeSooner() {
        if (!userScrolling && playhead.isPlaying && headingOnScreen()) {
            removeCallbacks(resume)
            postDelayed(resume, LyricsMotion.RESUME_ON_SCREEN_MS)
        }
    }

    private fun headingOnScreen(): Boolean {
        val index = if (frame.focusLine >= 0) frame.focusLine else frame.scrollLine
        if (index < 0) return false
        val view = manager.findViewByPosition(adapter.positionOf(index)) ?: return false
        return view.bottom > 0 && view.top < list.height
    }

    private fun endBrowsing() {
        if (!browsing || frame.picking) return
        endBrowsingNow()
        retarget(animate = true)
        follow(frame.focusLine, frame.focus.scrollLead(frame.positionMs))
    }

    private fun endBrowsingNow() {
        removeCallbacks(resume)
        browsing = false
        frame.browsing = false
    }

    // ---------------------------------------------------------------- taps

    override fun onLineTap(index: Int) {
        if (frame.picking) {
            if (index in 0 until layouts.size) listener?.onLinePicked(index)
            return
        }
        if (!frame.synced || index !in 0 until layouts.size) return
        val line = layouts.lineAt(index)
        // A break seeks to the line it leads into.
        val at = if (line.isGap && index + 1 < layouts.size) layouts.lineAt(index + 1).timeMs else line.timeMs
        listener?.onSeekTo(adjustedLyricsSeekTarget(at, playhead.offsetMs))
    }

    override fun onLineLongPress(index: Int): Boolean {
        if (frame.picking) {
            listener?.onLinePicked(index)
            return true
        }
        return listener?.onLineLongPress(index) ?: false
    }

    private var tapDown = false
    private var downX = 0f
    private var downY = 0f

    /** With the controls hidden, a tap on the lower half brings them back (and does not seek). */
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (controlsShown || frame.picking || list.visibility != VISIBLE) {
            tapDown = false
            return false
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapDown = ev.y >= height / 2f
                downX = ev.x
                downY = ev.y
            }
            MotionEvent.ACTION_MOVE -> if (tapDown && (abs(ev.x - downX) > tapSlop || abs(ev.y - downY) > tapSlop)) tapDown = false
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tapDown = false
            MotionEvent.ACTION_UP -> if (tapDown) {
                tapDown = false
                listener?.onControlsWanted(true)
                return true
            }
        }
        return false
    }

    // ---------------------------------------------------------------- size, layouts, lifecycle

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        frame.wide = w / dm.density >= LyricsMotion.CENTRED_FROM_DP
        requestLayouts()
        placeStates()
    }

    /**
     * The spinner and the empty states sit in the middle of what shows above [fadeEdge], not of the whole view: the view runs on under
     * the title and the controls, and centred in all of it they landed behind the title.
     */
    private fun placeStates() {
        val shift = if (fadeEdge in 1 until height) (fadeEdge - height) / 2f else 0f
        loading.translationY = shift
        empty.translationY = shift
    }

    private fun requestLayouts() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val top = if (centred) h / 2 else dp(LyricsMotion.PHONE_TOP_DP).roundToInt()
        val bottom = (h * LyricsMotion.BOTTOM_SHARE).roundToInt()
        if (list.paddingTop != top || list.paddingBottom != bottom) list.setPadding(0, top, 0, bottom)
        if (layouts.size > 0) layouts.request(w, LyricsStyle.of(resources, frame.synced, gutterPx, lighterLyrics, lyricsSize).copy(face = lyricsFace))
    }

    private fun onLayoutsReady() {
        frame.reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        if (subsRebuild) {
            // Only the lines under the lines changed: rows take their new layouts where they are (nothing placed afresh), then open.
            subsRebuild = false
            adapter.notifyItemRangeChanged(0, adapter.itemCount)
            if (openWhenBuilt && layouts.shownSubs != null) {
                openWhenBuilt = false
                animateSubs(1f, openAnimated) { if (!browsing && !frame.picking) follow(frame.focusLine, frame.focus.scrollLead(frame.positionMs)) }
            }
            return
        }
        if (openWhenBuilt && layouts.shownSubs != null) {
            // A new song or width built with its sub lines: shown open at once.
            openWhenBuilt = false
            frame.subOpen = 1f
        }
        // A new width or song: the line being read is put where it is read as the new rows are laid out (never from inside a layout
        // pass, where a scroll asked for is lost).
        placed = false
        frame.reduceMotion = !ValueAnimator.areAnimatorsEnabled()
        adapter.notifyDataSetChanged()
        renderAt(frame.positionMs)
        place()
        list.requestLayout()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        needRestart = true
        loop.attached = true
        val owner = findViewTreeLifecycleOwner()
        lifecycleOwner = owner
        if (owner != null) {
            owner.lifecycle.addObserver(lifecycleObserver)
        } else {
            loop.started = true
        }
        layouts.retry()
        settingsJob = scope.launch {
            val settings = context.graph.settings
            launch {
                settings.flow(Keys.PLAYER_ROUNDED).collect { lighter ->
                    if (lighter != lighterLyrics) {
                        lighterLyrics = lighter
                        requestLayouts()
                    }
                }
            }
            launch {
                settings.flow(Keys.LYRICS_SIZE).collect { size ->
                    if (size != lyricsSize) {
                        lyricsSize = size
                        requestLayouts()
                    }
                }
            }
            launch {
                settings.flow(Keys.LYRICS_FLEX).collectLatest { on ->
                    val face = if (on) LyricsFont.load(context) else null
                    if (face != lyricsFace) {
                        lyricsFace = face
                        requestLayouts()
                    }
                }
            }
            launch {
                settings.flow(Keys.LYRICS_CURRENT_WORD_ONLY).collect { on ->
                    frame.currentWordOnly = on
                    for (i in 0 until list.childCount) list.getChildAt(i).invalidate()
                }
            }
            launch {
                settings.flow(Keys.LYRICS_GLOW).collect { on ->
                    frame.glowOn = on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    for (i in 0 until list.childCount) list.getChildAt(i).invalidate()
                }
            }
            settings.flow(Keys.LYRICS_BLUR).collect { on ->
                frame.blurOn = on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                retarget(animate = false)
            }
        }
    }

    override fun onDetachedFromWindow() {
        loop.attached = false
        loop.stop()
        lifecycleOwner?.lifecycle?.removeObserver(lifecycleObserver)
        lifecycleOwner = null
        stopMotion()
        // Running reveals end where they were going (a fold waiting to swap the lines under the lines still swaps them).
        pickAnimator?.end()
        subAnimator?.end()
        removeCallbacks(resume)
        removeCallbacks(showFinding)
        scope.coroutineContext.cancelChildren()
        super.onDetachedFromWindow()
    }

    /** The list, reporting each layout pass so a follow waiting on one can go on. */
    class LyricsList(context: Context) : RecyclerView(context) {
        var laidOut: (() -> Unit)? = null

        init {
            // A glowing line shines past its own row.
            clipChildren = false
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            laidOut?.invoke()
        }
    }

    private companion object {
        /** The next song's words come on over this long. */
        private const val COME_MS = 220L
        private const val EDGE_SLACK_DP = 8f
        /** WCAG's large-graphics contrast for the tick on a picked line's check. */
        const val MIN_TICK_CONTRAST = 3.0
        const val SPINNER_DP = 48f
        const val FINDING_SP = 15f
        const val SECONDARY_ALPHA = 0xB3

        /** The empty states' tonal button on the frost: a veil of the text colour, as the section pills. */
        const val TONAL_FILL_ALPHA = 0x24

        /** An off-screen line is first jumped to this share of the list's height from where it is read. */
        const val NEAR_SHARE = 0.35f

        const val IDLE = Long.MIN_VALUE
        const val NEXT_FRAME = Long.MIN_VALUE + 1
        const val DEFAULT_FRAME_MS = 16L

        /** A longer gap between frames is a pause or a hidden spell, not a frame: the next part starts as if one frame in. */
        const val MAX_FRAME_MS = 50L
    }
}
