package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.client.PositionReading
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.lyrics.LyricsSync
import com.fahadali.onemusic.engine.lyrics.translate.translationLanguageName
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.share.LyricsPicker
import com.fahadali.onemusic.share.LyricsShareSheet
import com.fahadali.onemusic.ui.common.Haptics
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.player.lyrics.LyricsContent
import com.fahadali.onemusic.ui.player.lyrics.LyricsMotion
import com.fahadali.onemusic.ui.player.lyrics.LyricsNotice
import com.fahadali.onemusic.ui.player.lyrics.LyricsSourceSheet
import com.fahadali.onemusic.ui.player.lyrics.LyricsView
import com.fahadali.onemusic.ui.player.lyrics.LyricsViewModel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Lyrics in Now Playing, kept apart from the page itself (as Song / Video is): the page calls the few hooks marked "Lyrics" and owns
 * nothing of this.
 *
 *  - **Where:** one [LyricsView] in a slot of its own, never in the cover's box ([PlayerPlaces.lyrics]). In a column they stand under a
 *    row with the small cover and the song's name, and reach down behind the controls, cut a little over the seek bar, the lines near the
 *    cut fading line by line. With the cover beside the title they take the cover's side.
 *  - **Showing:** a tap on the cover, or the lyrics button. The cover goes to its corner ([CoverSwipe]) while the
 *    lyrics come in under it, and back from there. The sheet always opens on the cover; this runs only once the sheet has landed. As
 *    the sheet leaves its open place (a drag down, closing) the lyrics fade by the page's own openness and the cover flies from its
 *    corner; a drag that springs back brings them back. Lyrics stay through a
 *    rotation or fold (saved state) and end when the sheet folds into the mini player. Left open like that they come back the next
 *    time ([DeviceKeys.LYRICS_OPEN]), once the sheet has landed and the song turns out to have some: a song without keeps its cover.
 *    The button, or opening a phone's queue, is what puts them away for good.
 *  - **Full screen** (in a column only): reading on (a drag up of 20 dp) slides the controls away and lets the lyrics fill the page; a
 *    drag back, a tap on the lower half or a pause brings them back. Nothing is laid out again: the controls only move and fade, and
 *    the cut moves with them. During any sheet motion the controls belong to the panel again ([onPosed]).
 *  - **Beside the queue** of a large screen they stand over the controls. As that comes or goes their place changes: they are out of
 *    sight for the middle of its way, and take their new place there ([onPlaced]).
 *  - **Gestures:** a drag down inside the lyrics scrolls them while they can scroll ([claimsDownDrag]); at the top it closes the
 *    sheet. No swipe to another song inside the lyrics ([inLyrics]).
 *  - **Sharing:** a long press on a line (or More > Share lyrics) picks lines: the controls make way for the pick bar, following
 *    stops, a tap picks or drops a line (one card's worth at most: a line past it is refused, and says so). Share opens the share
 *    sheet with the picked lines; Cancel, a new song or leaving the lyrics ends picking.
 *  - **Translation:** More > Translate lyrics turns it on or off (the setting); a song already in that language says so.
 */
class NowPlayingLyrics(
    private val activity: AppCompatActivity,
    private val root: View,
    /** How far the lyrics have taken the cover's place, and that times how open the sheet is (0..1). */
    private val onCover: (taken: Float, covered: Float) -> Unit,
    private val controls: View,
    private val button: ImageButton,
    private val seekTo: (Long) -> Unit,
    /** The music video gives way: the song itself plays on. */
    private val onLeaveVideo: () -> Unit,
    /** A phone's queue is up: the cover is out of sight, and does not fly from its place for the lyrics. */
    private val overQueue: () -> Boolean,
) {
    private val slot: FrameLayout = root.findViewById(R.id.np_lyrics_slot)
    private val viewModel: LyricsViewModel = ViewModelProvider(activity, LyricsViewModel.Factory)[LyricsViewModel::class.java]

    /** Lyrics mode is on. */
    var on = false
        private set(value) {
            if (field == value) return
            field = value
            onChanged?.invoke()
        }

    /** Lyrics mode went on or off. */
    var onChanged: (() -> Unit)? = null

    /** The lyrics view (made the first time lyrics are asked for). */
    var view: LyricsView? = null
        private set

    private var settledOpen = false
    private var pageShown = false
    private var openness = 1f

    /** How far the lyrics have crossfaded in (0: the cover, 1: the lyrics). */
    private var amount = 0f
    private var crossfade: ValueAnimator? = null
    private val fade = PlaceFade()

    /** Waiting for the sheet to land before the crossfade in. */
    private var enterPending = false

    /** Left open last time: they come back as soon as the song the sheet was opened on ([returningFor]) turns out to have some. */
    private var returning = false
    private var returningFor: String? = null

    /** The controls are slid away (full screen), and how far (0..1). */
    var controlsHidden = false
        private set
    private var slide = 0f
    private var slideAnimator: ValueAnimator? = null
    private val clip = Rect()
    private var colors: NowPlayingPage.PageColors? = null
    private var videoShowing = false

    /** The playhead's last reading, handed to the lyrics view when it is made (a paused song sends no new one). */
    private var lastReading: PositionReading? = null

    /** Left alone this long over lyrics that are playing, the controls slide away. Declared before init, which uses it. */
    private val autoHide = Runnable {
        waiting = false
        if (mayHideAlone()) hideControls()
    }
    private var waiting = false

    /** The words the wait was last started for: the same ones told again don't start it over. */
    private var waitedFor: LyricsContent? = null

    /** Picking lines to share. */
    private val picker = viewModel.picker

    /** Whether lines are being picked (tests). */
    val picking: Boolean get() = picker.picking

    /** They stand in a column, over the controls (else at the cover's side, with nothing under them), and are cut off here (px). */
    private var inColumn = true
    private var cut = 0

    /** How much of them there is to see while a large screen's queue comes or goes beside them. */
    private var still = 1f

    init {
        (root as? PlayerGestureLayout)?.onTouching = { down -> if (down) root.removeCallbacks(autoHide) else waitToHide() }
        button.setOnClickListener {
            Haptics.tick(it)
            toggle()
        }
        val registry = activity.savedStateRegistry
        val restored = if (registry.isRestored) registry.consumeRestoredStateForKey(STATE_KEY) else null
        runCatching { registry.registerSavedStateProvider(STATE_KEY) { bundleOf(STATE_ON to on) } }
        if (restored?.getBoolean(STATE_ON) == true) {
            // Back from a rotation or fold with the sheet open: the lyrics as they were, no crossfade.
            on = true
            amount = 1f
            ensureView()
            viewModel.setActive(true)
            // The lines being picked too; the controls make way once the sheet rests open ([onPosed]).
            if (picker.picking) view?.setPicking(true, picker.picks)
        } else {
            picker.cancel()
        }
        renderButton()
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.ui.collect { ui ->
                        comeBack()
                        // Picks index into the lines shown: other lines (a new song, other lyrics) end picking.
                        if (picker.picking && (ui.content as? LyricsContent.Lines)?.lines !== viewModel.pickedLines) endPicking()
                        val v = view ?: return@collect
                        v.show(ui.content)
                        v.setOffsetMs(ui.offsetMs)
                        if (waitedFor != ui.content) {
                            waitedFor = ui.content
                            waitToHide()
                        }
                    }
                }
                launch {
                    viewModel.notices.collect { notice ->
                        if (notice is LyricsNotice.SameLanguage) {
                            val name = translationLanguageName(notice.languageCode, Locale.getDefault())
                            activity.snack(activity.getString(R.string.lyrics_already_in, name))
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- the page's hooks

    /** Lyrics hook: the page's colours changed. */
    fun applyColors(c: NowPlayingPage.PageColors) {
        colors = c
        view?.setColors(c.title)
        view?.setGlowColor(glowOf(c))
        view?.setPickColors(c.accent, c.onAccent, c.bottom)
        renderButton()
    }

    /** Lyrics hook: a new reading of the playhead. A pause brings the controls back. */
    fun setReading(reading: PositionReading) {
        val played = lastReading?.playing == true
        lastReading = reading
        if (played != reading.playing) waitToHide()
        val v = view ?: return
        v.setReading(reading)
        if (!reading.playing && controlsHidden && !picker.picking) showControls(animate = animate())
    }

    /** Lyrics hook: the page came on screen ([shown]) or left it. */
    fun onShown(shown: Boolean) {
        pageShown = shown
        syncShown()
        waitToHide()
    }

    /** Lyrics hook: the page was laid out. [queueShare]: how far a large screen's queue is on its way (0 and 1: at rest). */
    fun onPlaced(places: PlayerPlaces, queueShare: Float) {
        val column = places.headed > 0.5f
        cut = places.lyricsCut.roundToInt()
        still = kotlin.math.abs(2f * queueShare - 1f)
        if (inColumn != column) {
            // Out of sight now: the controls are back before the lyrics go to where there are none under them.
            if (!column) showControls(animate = false)
            inColumn = column
        }
        applyAlphas()
    }

    private fun setOpenness(value: Float) {
        if (openness == value) return
        openness = value
        applyAlphas()
    }

    /**
     * Lyrics hook, after the panel has posed the page for a frame: [expanded] is the sheet resting fully open. Off it, the controls are
     * the panel's (it fades them with the page), so a full-screen state is given up first; at rest the crossfade waiting for the
     * landing starts, and hidden controls stay hidden.
     */
    fun onPosed(expanded: Boolean, pageAlpha: Float) {
        setOpenness(if (expanded) 1f else pageAlpha)
        if (settledOpen != expanded) {
            settledOpen = expanded
            if (!expanded) handBackControls()
            syncShown()
            if (expanded && picker.picking) renderPicks()
            if (expanded && !on && !videoShowing && activity.graph.device[DeviceKeys.LYRICS_OPEN]) {
                returning = true
                returningFor = playing()?.videoId
                viewModel.setActive(true)
                comeBack()
            }
        }
        if (!expanded) {
            root.removeCallbacks(autoHide)
            waiting = false
            return
        }
        // Posed for many frames: only a wait that is not running starts here.
        if (!waiting) waitToHide()
        if (enterPending) {
            enterPending = false
            fadeTo(1f, animate())
        }
        if (controlsHidden && slideAnimator == null) applySlide(1f)
    }

    /** Lyrics hook: the sheet folded into the mini player. Lyrics mode ends; the next open shows the cover. */
    fun onCollapsed() {
        stopReturning()
        if (!on && amount == 0f) return
        endPicking()
        on = false
        enterPending = false
        crossfade?.cancel()
        amount = 0f
        handBackControls()
        viewModel.setActive(false)
        applyAlphas()
        renderButton()
        syncShown()
    }

    /** Lyrics hook (Song / Video): the music video shows in the cover's place, or no longer. Lyrics give way to it. */
    fun onVideoShown(showing: Boolean) {
        if (videoShowing == showing) return
        videoShowing = showing
        if (showing) stopReturning()
        if (showing && on) exit()
        renderButton()
    }

    /** Whether ([x], [y]) in the page's root is on the lyrics (no title swipe there). */
    fun inLyrics(x: Float, y: Float): Boolean {
        val v = view ?: return false
        if (!on || amount < 1f || v.visibility != View.VISIBLE) return false
        val r = lyricsRect() ?: return false
        return r.contains(x.toInt(), y.toInt())
    }

    /** Whether a drag down that began at ([x], [y]) is the lyrics list's to scroll back, not the sheet's to close. */
    fun claimsDownDrag(x: Float, y: Float): Boolean = inLyrics(x, y) && view?.list?.canScrollVertically(-1) == true

    /** Lyrics hook: the page is gone. */
    fun release() {
        crossfade?.cancel()
        slideAnimator?.cancel()
        runCatching { activity.savedStateRegistry.unregisterSavedStateProvider(STATE_KEY) }
    }

    // ---------------------------------------------------------------- lyrics mode

    /** The lyrics button: on, or back to the cover. */
    fun toggle() {
        activity.graph.device[DeviceKeys.LYRICS_OPEN] = !on
        if (on) exit() else enter()
    }

    private fun playing() = activity.graph.playbackClient.snapshot.value.current

    /** The lyrics left open last time come back, if the song has some. Not for a later song: the cover being looked at would go. */
    private fun comeBack() {
        if (!returning || !settledOpen) return
        val song = playing()
        when {
            song?.videoId != returningFor -> stopReturning()
            viewModel.has(song) -> enter()
        }
    }

    private fun stopReturning() {
        if (!returning) return
        returning = false
        if (!on) viewModel.setActive(false)
    }

    private fun enter() {
        // The music video has the cover's place: back to the song, with its lyrics.
        if (videoShowing) onLeaveVideo()
        returning = false
        val animate = animate() && !overQueue()
        on = true
        ensureView()
        viewModel.setActive(true)
        renderButton()
        if (settledOpen) fadeTo(1f, animate) else enterPending = true
        syncShown()
        waitToHide()
    }

    /** The queue takes the cover's place: the lyrics give way. */
    fun close() {
        activity.graph.device[DeviceKeys.LYRICS_OPEN] = false
        stopReturning()
        if (on) exit()
    }

    private fun exit() {
        root.removeCallbacks(autoHide)
        waiting = false
        endPicking()
        on = false
        enterPending = false
        viewModel.setActive(false)
        showControls(animate = animate())
        fadeTo(0f, animate())
        renderButton()
    }

    private fun fadeTo(target: Float, animate: Boolean) {
        crossfade?.cancel()
        if (!animate || amount == target) {
            amount = target
            applyAlphas()
            syncShown()
            return
        }
        crossfade = ValueAnimator.ofFloat(amount, target).apply {
            duration = LyricsMotion.TAKE_MS
            interpolator = LyricsMotion.taking()
            addUpdateListener {
                amount = it.animatedValue as Float
                applyAlphas()
            }
            doOnEnd {
                if (crossfade === it) crossfade = null
                syncShown()
            }
            start()
        }
        syncShown()
    }

    /** The cover's way to its corner and the lyrics' opacity, which fades as the sheet leaves its open place. */
    private fun applyAlphas() {
        if (view == null && amount == 0f) return
        val open = PlayerSheetPose.smoothstep(OPEN_FROM, 1f, openness)
        val shown = fade.at(amount, on) * open * still
        onCover(amount, amount * open)
        view?.let { v ->
            v.alpha = shown
            v.visibility = if (shown > 0f) View.VISIBLE else View.INVISIBLE
        }
        applySlide(slide)
    }

    /** The view's frame loop runs only with the lyrics on screen, the sheet at rest open, and the page shown. */
    private fun syncShown() {
        view?.shown = on && amount > 0f && settledOpen && pageShown
    }

    private fun ensureView() {
        if (view != null) return
        val v = LyricsView(activity)
        v.listener = object : LyricsView.Listener {
            override fun onSeekTo(positionMs: Long) = seekTo(positionMs)

            override fun onControlsWanted(shown: Boolean) {
                if (!inColumn || !settledOpen || picker.picking) return
                if (shown) showControls(animate()) else hideControls()
            }

            override fun onSearchOtherSources() {
                LyricsSourceSheet().show(activity.supportFragmentManager, LyricsSourceSheet.TAG)
            }

            override fun onTurnOffOfflineMode() {
                activity.graph.device[DeviceKeys.OFFLINE_MODE] = false
            }

            override fun onLineLongPress(index: Int): Boolean = pressLine(index)

            override fun onLinePicked(index: Int) {
                pressLine(index)
            }

            override fun onPickShare() = sharePicked()

            override fun onPickCancel() = endPicking()
        }
        v.visibility = View.INVISIBLE
        v.alpha = 0f
        slot.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        colors?.let {
            v.setColors(it.title)
            v.setGlowColor(glowOf(it))
            v.setPickColors(it.accent, it.onAccent, it.bottom)
        }
        lastReading?.let(v::setReading)
        viewModel.ui.value.let {
            v.show(it.content)
            v.setOffsetMs(it.offsetMs)
        }
        view = v
        applyAlphas()
    }

    // ---------------------------------------------------------------- sharing

    /** The lines shown, when they can be shared. */
    private fun shownLines(): LyricsContent.Lines? = (viewModel.ui.value.content as? LyricsContent.Lines)?.takeIf { lines ->
        lines.lines.any { !it.isGap && it.text.isNotBlank() }
    }

    /** More > Share lyrics: picking starts with nothing picked. */
    fun startPicking() {
        val lines = shownLines() ?: return
        if (!picker.picking) picker.begin()
        viewModel.pickedLines = lines.lines
        renderPicks()
    }

    /** A long press (or, picking, a tap) on line [index]: picks it or drops it; one past the card's room is refused. */
    private fun pressLine(index: Int): Boolean {
        val lines = shownLines() ?: return false
        viewModel.pickedLines = lines.lines
        when (picker.press(lines.lines, index)) {
            LyricsPicker.Outcome.REFUSED -> activity.snack(R.string.lyrics_pick_full)
            LyricsPicker.Outcome.IGNORED -> if (picker.count == 0 && view?.isPicking != true) {
                picker.cancel()
                return false
            }
            else -> view?.let(Haptics::tick)
        }
        renderPicks()
        return true
    }

    private fun renderPicks() {
        val v = view ?: return
        v.setPicking(picker.picking, picker.picks)
        // The pick bar sits where the controls were: they make way while picking.
        if (picker.picking && inColumn && settledOpen) hideControls()
    }

    /** Ends picking; the controls come back. */
    fun endPicking() {
        if (!picker.picking && view?.isPicking != true) return
        picker.cancel()
        viewModel.pickedLines = null
        view?.setPicking(false, emptySet())
        showControls(animate = animate())
    }

    private fun sharePicked() {
        val lines = shownLines() ?: return endPicking()
        val song = activity.graph.playbackClient.snapshot.value.current ?: return endPicking()
        val request = picker.request(song, song.thumbnailUrl, lines.lines, lines.subs, synced = lines.sync != LyricsSync.NONE) ?: return
        viewModel.shareRequest = request
        endPicking()
        LyricsShareSheet().show(activity.supportFragmentManager, LyricsShareSheet.TAG)
    }

    // ---------------------------------------------------------------- full screen

    private fun hideControls() {
        if (controlsHidden || !inColumn) return
        controlsHidden = true
        view?.controlsShown = false
        slideTo(1f, animate())
    }

    private fun showControls(animate: Boolean) {
        if (!controlsHidden) return
        controlsHidden = false
        view?.controlsShown = true
        slideTo(0f, animate)
        waitToHide()
    }

    /** Lyrics in a column, playing, on a page at rest that no screen reader is exploring. */
    private fun mayHideAlone() = on && inColumn && settledOpen && pageShown && !controlsHidden && !picker.picking &&
        lastReading?.playing == true && viewModel.ui.value.content is LyricsContent.Lines &&
        activity.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled != true

    /** Starts the wait for the controls to slide away over again. */
    private fun waitToHide() {
        root.removeCallbacks(autoHide)
        waiting = on
        if (on) root.postDelayed(autoHide, HIDE_AFTER_MS)
    }

    private fun slideTo(target: Float, animate: Boolean) {
        slideAnimator?.cancel()
        slideAnimator = null
        if (!animate) {
            applySlide(target)
            return
        }
        slideAnimator = ValueAnimator.ofFloat(slide, target).apply {
            duration = LyricsMotion.CONTROLS_SLIDE_MS
            interpolator = LyricsMotion.easing()
            addUpdateListener { applySlide(it.animatedValue as Float) }
            doOnEnd { if (slideAnimator === it) slideAnimator = null }
            start()
        }
    }

    /** The controls slid [f] of the way away, and the lyrics' cut with them. Only while the sheet rests open (the panel's otherwise). */
    private fun applySlide(f: Float) {
        slide = f
        val v = view ?: return
        if (!inColumn) {
            // The cover's side: no cut, the lines fading at both ends of it.
            v.clipBounds = null
            v.fadeEdge = v.height
            return
        }
        if (settledOpen && controls.height > 0) {
            controls.translationY = controls.height * f
            controls.alpha = 1f - f
        }
        val bottom = v.height.takeIf { it > 0 } ?: slot.height
        val edge = (cut + (bottom - cut) * f).roundToInt()
        clip.set(0, 0, v.width.takeIf { it > 0 } ?: slot.width, edge)
        v.clipBounds = clip
        v.fadeEdge = edge
    }

    /**
     * Before any sheet motion: the controls are given back. Off the sheet's rest the panel has already posed them this frame (they fade
     * with the page), so only the lyrics' cut is put back; at rest (lyrics turned off) they are put back here.
     */
    private fun handBackControls() {
        slideAnimator?.cancel()
        slideAnimator = null
        if (!controlsHidden && slide == 0f) return
        controlsHidden = false
        view?.controlsShown = true
        applySlide(0f)
    }

    /** The lyrics as drawn (to their cut), in the page root's coordinates. */
    private fun lyricsRect(): Rect? {
        val v = view ?: return null
        val at = IntArray(2)
        val mine = IntArray(2)
        v.getLocationInWindow(at)
        root.getLocationInWindow(mine)
        val left = at[0] - mine[0]
        val top = at[1] - mine[1]
        val bottom = v.clipBounds?.bottom ?: v.height
        return Rect(left, top, left + v.width, top + bottom)
    }

    // ---------------------------------------------------------------- the button

    private fun renderButton() {
        val c = colors
        button.isSelected = on
        val tint = when {
            c == null -> null
            on -> c.accent
            else -> c.icon
        }
        if (tint != null) button.imageTintList = ColorStateList.valueOf(tint)
        ViewCompat.setStateDescription(button, activity.getString(if (on) R.string.now_playing_lyrics_on else R.string.now_playing_lyrics_off))
    }

    private fun animate() = root.isAttachedToWindow && root.isShown && ValueAnimator.areAnimatorsEnabled()

    /** The More menu's lyrics group shows (lyrics on). */
    val menuShown: Boolean get() = on

    /** More > Share lyrics shows: there are lines to pick. */
    val canShare: Boolean get() = on && shownLines() != null

    /** More > Translate lyrics: on or off. */
    fun toggleTranslation() = viewModel.toggleTranslation()

    companion object {
        /** The lyrics give way to the cover as the page's openness falls below this (the sheet leaving its open place). */
        const val OPEN_FROM = 0.85f

        private const val HIDE_AFTER_MS = 5_000L

        /** Half: the letters stay clear of it. */
        private const val GLOW_ALPHA = 0x80

        private const val STATE_KEY = "now_playing_lyrics"
        private const val STATE_ON = "on"

        /** What the words being sung glow in: a breath of the accent; on a light page of a brighter tone of it, or nothing without a colour. */
        fun glowOf(c: NowPlayingPage.PageColors): Int {
            if (c.dark) return ColorUtils.setAlphaComponent(c.accent, GLOW_ALPHA)
            val hsl = ArtworkTint.toHsl(c.accent)
            if (hsl[1] < 0.2f) return 0
            return ColorUtils.setAlphaComponent(ArtworkTint.fromHsl(hsl[0], hsl[1].coerceAtLeast(0.7f), 0.56f), GLOW_ALPHA)
        }
    }
}
