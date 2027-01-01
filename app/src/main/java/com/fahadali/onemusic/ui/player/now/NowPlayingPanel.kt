package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.RectF
import android.os.Build
import android.view.Choreographer
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedCallback
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fahadali.onemusic.ui.common.pageBars
import com.fahadali.onemusic.R
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.ThemeColors
import com.fahadali.onemusic.ui.player.BarTint
import com.fahadali.onemusic.ui.player.MiniPlayerPull
import com.fahadali.onemusic.ui.player.MiniPlayerView
import dev.oneuiproject.oneui.layout.ToolbarLayout
import com.fahadali.onemusic.ui.spotify.PlayerSources
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Now Playing inside the main screen's window: a sheet over the whole window that grows out of the mini player's pill and folds back
 * into it, drawn frame by frame from one progress ([PlayerSheetMotion], [PlayerSheetPose]). Nothing is laid out while it moves: the
 * sheet is laid out at full size all along (invisible while folded) and only its clip, alphas, translations and scales change.
 *
 * - **Open:** a tap on the mini player ([expand]), a pull up on it ([pull], following the finger) or the notification. The pill's
 *   bounds grow to the window, the mini player's row rides the top edge and fades on the way, the page comes in late, and the cover
 *   flies from the mini player's cover to its own place.
 * - **Close:** the close button and Back ([collapse]), predictive back (the player folds a little toward the pill as the gesture
 *   goes), or a drag down on the player (on release the speed and how far it went decide). The motion is the open's exact reverse, so
 *   the mini player's row and cover are back in place, bound, the moment the sheet lands.
 *
 * While the player is up the main screen under it takes no touches, keyboard focus or TalkBack focus, and the status and navigation
 * bar icons follow the page's colours. [isOpen] is what the host saves through rotation, folding and unfolding ([restore]).
 *
 * [onCover] says when the sheet comes over the mini player's pill and when it has folded back into it (the same frame the pill shows
 * alone again), so the pill's glass is left alone under the sheet and set up again on the page the moment it is back. The page's
 * backdrop drifts ([NowPlayingPage.setLiving]) only while the sheet is fully up and the screen started.
 */
class NowPlayingPanel(
    private val activity: AppCompatActivity,
    /** The window's content frame: the main screen is its first child; the panel adds its sheet over it. */
    private val host: FrameLayout,
    /** The main screen (taken out of touch, focus and TalkBack while the player is up). */
    private val main: ViewGroup,
    private val mini: MiniPlayerView,
    viewModel: NowPlayingViewModel,
    /** Whether the main screen wants dark bar icons (light bars). */
    private val mainLightBars: () -> Boolean,
) {
    val motion = PlayerSheetMotion()

    /** The sheet: the page's root. */
    val sheet: PlayerGestureLayout = LayoutInflater.from(activity).inflate(R.layout.view_now_playing, host, false) as PlayerGestureLayout
    val page: NowPlayingPage

    // Geometry, in the sheet's coordinates, measured when a motion starts (and after any layout).
    private val full = RectF()
    private val pill = RectF()
    private var pillRadius = 0f
    private val miniCover = RectF()
    private val miniCoverRadius = activity.resources.getDimension(R.dimen.mini_player_cover_radius)
    private var areaX = 0f
    private var areaY = 0f
    private var measured = false

    /** How far the finger takes the sheet all the way, in pixels. */
    private var travel = 1f

    // This frame's pose.
    private val bounds = RectF()
    private var radius = 0f
    private var miniAlpha = 0f
    private val own = RectF()
    private val fly = RectF()

    private var shown = false
    private var layered = false
    private var mainFocus = main.descendantFocusability
    private var barsOnPanel: Pair<Boolean, Boolean>? = null

    private val choreographer = Choreographer.getInstance()
    private var framePosted = false
    private var lastFrameNanos = 0L
    private val frame = Choreographer.FrameCallback { now -> onFrame(now) }

    /** The player is up or on its way up (what the host saves). */
    val isOpen: Boolean get() = motion.opening

    /** Whether a toolbar under the sheet is searching: the main screen's own, or an opened page's. */
    var searchesUnder: () -> Boolean = { (main as? ToolbarLayout)?.isSearchMode == true }

    /** A page made under the sheet has set the bars' icons for itself: they are the sheet's again where it covers them. */
    fun takeBarsBack() = updateBars(force = true)

    /** Called when the player has folded back into the mini player and the main screen shows again. */
    var onFolded: (() -> Unit)? = null

    /**
     * Called with true when the sheet comes over the mini player's pill (the first frame of an open), and with false in the frame it
     * has folded back into it, before that frame is drawn.
     */
    var onCover: ((Boolean) -> Unit)? = null

    private fun animationsOn() = ValueAnimator.areAnimatorsEnabled() && sheet.isAttachedToWindow && host.isShown

    /** Opens the player out of the mini player (only while it shows a song). */
    fun expand(animate: Boolean = animationsOn()) {
        if (mini.state.idle) return
        val canAnimate = animate && measure()
        motion.expand(canAnimate)
        start()
    }

    /** Folds the player back into the mini player. */
    fun collapse(animate: Boolean = animationsOn()) {
        val canAnimate = animate && measure()
        motion.collapse(canAnimate)
        start()
    }

    /** Back from a restore (rotation, folding, unfolding): up at once if it was up. */
    fun restore(open: Boolean) {
        if (!open) return
        motion.snap(1f)
        render()
    }

    private fun start() {
        render()
        if (motion.moving) postFrame() else settled()
    }

    private fun postFrame() {
        if (framePosted) return
        framePosted = true
        choreographer.postFrameCallback(frame)
    }

    /**
     * One frame: the sheet moves on by the time since the last frame. The first frame of a motion moves by one frame's time, so the
     * first frame drawn already shows the sheet on its way (no frame stands still).
     */
    private fun onFrame(now: Long) {
        framePosted = false
        val step = if (lastFrameNanos == 0L) frameNanos() else now - lastFrameNanos
        lastFrameNanos = now
        motion.advance((step / 1e9f).coerceIn(0f, MAX_STEP_S))
        render()
        if (motion.moving) postFrame() else settled()
    }

    private fun frameNanos(): Long {
        val rate = sheet.display?.refreshRate?.takeIf { it >= 30f } ?: 60f
        return (1e9f / rate).toLong()
    }

    private fun settled() {
        lastFrameNanos = 0L
        setLayers(false)
        if (motion.expanded) {
            main.alpha = 0f
        } else {
            onFolded?.invoke()
        }
    }

    // Geometry.

    private fun remeasure() {
        measured = false
        if (shown) {
            measure()
            render()
        }
    }

    /** Measures the two ends of the motion; false when either is not laid out yet (the motion then jumps). */
    private fun measure(): Boolean {
        if (sheet.width == 0 || sheet.height == 0 || !mini.isLaidOut || mini.width == 0) return false
        val origin = IntArray(2).also { sheet.getLocationInWindow(it) }
        val at = IntArray(2)
        full.set(0f, 0f, sheet.width.toFloat(), sheet.height.toFloat())
        mini.getLocationInWindow(at)
        pill.set(
            (at[0] - origin[0]).toFloat(), (at[1] - origin[1]).toFloat(),
            (at[0] - origin[0] + mini.width).toFloat(), (at[1] - origin[1] + mini.height).toFloat(),
        )
        pillRadius = pill.height() / 2f
        mini.cover.getLocationInWindow(at)
        miniCover.set(
            (at[0] - origin[0]).toFloat(), (at[1] - origin[1]).toFloat(),
            (at[0] - origin[0] + mini.cover.width).toFloat(), (at[1] - origin[1] + mini.cover.height).toFloat(),
        )
        // The cover's frame as laid out (its own move and scale are the motion's, so they are left out).
        var x = 0f
        var y = 0f
        var v: View = page.artArea
        while (v !== sheet) {
            x += v.left - v.scrollX
            y += v.top - v.scrollY
            v = v.parent as? View ?: return false
        }
        areaX = x
        areaY = y
        // As One UI 9.5 has it: from the pill to under the status bar and a bar of buttons.
        val status = ViewCompat.getRootWindowInsets(sheet)?.pageBars?.top ?: 0
        travel = (pill.top - status - page.barHeight).coerceAtLeast(1f)
        measured = true
        return true
    }

    /** The sheet's bounds and corners at [p], into [bounds] and [radius]. */
    private fun pose(p: Float) {
        full.set(0f, 0f, sheet.width.toFloat(), sheet.height.toFloat())
        if (p >= 1f || !measured) {
            bounds.set(full)
            radius = 0f
        } else {
            PlayerSheetPose.bounds(p, pill, full, bounds)
            radius = PlayerSheetPose.radius(p, pillRadius)
        }
    }

    // Drawing a frame.

    private fun render() {
        back.isEnabled = motion.opening
        if (motion.collapsed) {
            hide()
            return
        }
        show()
        val p = motion.progress
        page.setLiving(motion.expanded && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        setLayers(!motion.expanded)
        pose(p)
        sheet.invalidateOutline()
        page.backdropAlpha = (255 * PlayerSheetPose.backdropAlpha(p)).roundToInt()
        miniAlpha = if (measured) PlayerSheetPose.miniAlpha(p) else 0f
        val pageAlpha = PlayerSheetPose.pageAlpha(p)
        for (v in page.fading) {
            v.alpha = pageAlpha
            // The controls slid away under the lyrics are back in their place.
            v.translationY = 0f
        }
        page.onPosed(motion.expanded)
        placeCover(p)
        // Fully up the main screen is hidden under the sheet: it is not drawn at all then.
        main.alpha = if (motion.expanded) 0f else 1f
        sheet.invalidate()
        updateBars()
    }

    /** The cover between the mini player's cover and its own place, by moving and scaling its frame (pivot at its corner). */
    private fun placeCover(p: Float) {
        val area = page.artArea
        val box = page.artBox
        val w = box.width.toFloat()
        val h = box.height.toFloat()
        if (p >= 1f || !measured || w <= 0f || h <= 0f) {
            area.scaleX = 1f
            area.scaleY = 1f
            area.translationX = 0f
            area.translationY = 0f
            page.shapeCover(page.restRadius, box.scaleX)
            return
        }
        val shrink = box.scaleX.takeIf { it > 0f } ?: 1f
        // Where the cover is drawn at rest (its pause shrink and swipe lean included), in the frame's and the sheet's coordinates.
        val localLeft = box.left + w / 2f + box.translationX - w * shrink / 2f
        val localTop = box.top + h / 2f + box.translationY - h * shrink / 2f
        own.set(areaX + localLeft, areaY + localTop, areaX + localLeft + w * shrink, areaY + localTop + h * shrink)
        PlayerSheetPose.cover(p, miniCover, own, fly)
        val s = fly.width() / own.width()
        area.pivotX = 0f
        area.pivotY = 0f
        area.scaleX = s
        area.scaleY = s
        area.translationX = fly.left - areaX - s * localLeft
        area.translationY = fly.top - areaY - s * localTop
        page.shapeCover(PlayerSheetPose.lerp(miniCoverRadius, page.restRadius, p), s * shrink)
    }

    /** The pill as it was, grown to the sheet's size, under the page colour that comes in over it. */
    private fun drawGround(canvas: Canvas) {
        if (!shown || !measured || motion.expanded) return
        val alpha = (255 * PlayerSheetPose.groundAlpha(motion.progress)).roundToInt()
        if (alpha > 0) canvas.drawColor(ColorUtils.setAlphaComponent(BarTint.over(mini.tint.color, ThemeColors.card(activity)), alpha))
    }

    /** The mini player's row, on the sheet's top edge, fading: under the page, over the page colour. */
    private fun drawMini(canvas: Canvas) {
        val a = miniAlpha
        if (!shown || a <= 0f) return
        val left = bounds.centerX() - pill.width() / 2f
        val top = bounds.top
        val save = if (a >= 1f) canvas.save()
        else canvas.saveLayerAlpha(left, top, left + pill.width(), top + pill.height(), (a * 255).roundToInt())
        canvas.translate(left, top)
        mini.drawLent(canvas)
        canvas.restoreToCount(save)
    }

    private fun show() {
        if (shown) return
        shown = true
        if (!measured) measure()
        mini.lent = true
        // The flying cover stands in for the mini player's own.
        mini.cover.alpha = 0f
        sheet.visibility = View.VISIBLE
        main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        mainFocus = main.descendantFocusability
        main.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        // A keyboard up for the page under it would lie over the player.
        if (activity.currentFocus is EditText) {
            activity.currentFocus?.clearFocus()
            WindowCompat.getInsetsController(activity.window, sheet).hide(WindowInsetsCompat.Type.ime())
        }
        takeBackFirst()
        page.onShown()
        onCover?.invoke(true)
    }

    private fun hide() {
        if (!shown) return
        shown = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) backFirst.unregister()
        setLayers(false)
        sheet.visibility = View.INVISIBLE
        mini.cover.alpha = 1f
        mini.lent = false
        main.alpha = 1f
        main.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        main.descendantFocusability = mainFocus
        // The cover has its own place again before its frame is put back there.
        page.onCollapsed()
        placeCover(1f)
        page.stop()
        updateBars()
        onCover?.invoke(false)
    }

    /** While it moves, the page's fading blocks are drawn from layers, so their fade costs nothing to redraw. */
    private fun setLayers(on: Boolean) {
        if (layered == on) return
        layered = on
        val type = if (on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        for (v in page.fading) v.setLayerType(type, null)
    }

    /** The bar icons follow the page where the sheet covers the bar, the main screen elsewhere. */
    private fun updateBars(force: Boolean = false) {
        val insets = ViewCompat.getRootWindowInsets(sheet)
        val status = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
        val nav = insets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        val p = motion.progress
        val opaque = PlayerSheetPose.backdropAlpha(p) >= 0.5f
        val onStatus = shown && opaque && bounds.top < status.coerceAtLeast(1)
        val onNav = shown && opaque && bounds.bottom > sheet.height - nav.coerceAtLeast(1)
        val now = onStatus to onNav
        if (!force && now == barsOnPanel) return
        barsOnPanel = now
        val c = page.colors
        val mainLight = mainLightBars()
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            // Over the page the icons follow its scheme (dark text on a light frost), like the page's own text.
            isAppearanceLightStatusBars = if (onStatus) !c.dark else mainLight
            isAppearanceLightNavigationBars = if (onNav) !c.dark else mainLight
        }
    }

    // The finger.

    /** The pull up on the mini player: the sheet comes up with the finger, and on release goes on to whichever end it meant. */
    val pull: MiniPlayerPull = object : MiniPlayerPull {
        private var pulling = false
        private var from = 0f
        private var pulled = 0f

        override fun drag(delta: Float) {
            if (!pulling) {
                if (mini.state.idle || !measure()) return
                pulling = true
                from = motion.way
                pulled = 0f
            }
            pulled -= delta
            motion.hold(from + pulled / travel)
            render()
        }

        override fun release(velocity: Float) {
            if (!pulling) return
            pulling = false
            releaseAt(-velocity)
        }
    }

    /** Lets go of the sheet: [speed] in pixels a second, up (opening) positive. */
    private fun releaseAt(speed: Float) {
        val open = motion.release(speed)
        // With the phone's animations off it is there at once.
        if (!ValueAnimator.areAnimatorsEnabled()) motion.snap(if (open) 1f else 0f)
        start()
    }

    private val gestures = object : PlayerGestureLayout.Listener {
        private var dragging = false
        private var from = 0f

        override fun canSwipe(x: Float, y: Float) = page.canSwipe(x, y)
        override fun claimsDownDrag(x: Float, y: Float) = page.claimsDownDrag(x, y)
        override fun onSwipeStart() = page.onSwipeStart()
        override fun onSwipe(total: Float) = page.onSwipe(total)
        override fun onSwipeEnd(total: Float, velocity: Float, cancelled: Boolean) = page.onSwipeEnd(total, velocity, cancelled)

        override fun onDismissDrag(offset: Float) {
            if (!dragging) {
                if (!measure()) return
                dragging = true
                from = motion.way
            }
            motion.hold(from - offset / travel)
            render()
        }

        override fun onDismissEnd(velocity: Float) {
            if (!dragging) return
            dragging = false
            releaseAt(-velocity)
        }

        override fun betweenEnds() = !motion.expanded

        override fun takesTouch(x: Float, y: Float): Boolean {
            // On its way down the page under it is in reach again; the sheet itself can still be caught.
            if (!motion.closing) return true
            pose(motion.progress)
            return bounds.contains(x, y)
        }

        override fun onTapBetweenEnds() {
            // Tapped on its way down: back up from where it is.
            if (motion.closing) expand()
        }
    }

    // Back: the player closes once the gesture is done, and does not follow it, as in One UI 9.5.

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = collapse()
    }

    /**
     * The library's toolbar takes Back before everything else while it searches (a page's songs, or the main screen unfolded). With the
     * player over that page Back is the player's: asked for anew each time a search starts, since the last to ask is the first to get it.
     */
    fun takeBackFirst() {
        if (!shown || !searchesUnder()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backFirst.register()
        } else {
            back.remove()
            activity.onBackPressedDispatcher.addCallback(activity, back)
        }
    }

    @get:RequiresApi(Build.VERSION_CODES.TIRAMISU)
    @delegate:SuppressLint("NewApi")
    private val backFirst by lazy { BackFirst() }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private inner class BackFirst : OnBackInvokedCallback {
        private var registered = false

        fun register() {
            unregister()
            registered = true
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, this)
        }

        fun unregister() {
            if (!registered) return
            registered = false
            activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(this)
        }

        override fun onBackInvoked() = back.handleOnBackPressed()
    }

    init {
        sheet.visibility = View.INVISIBLE
        // The page keeps nothing in the window's saved views: the view model holds what must survive.
        sheet.isSaveFromParentEnabled = false
        ViewCompat.setAccessibilityPaneTitle(sheet, activity.getString(R.string.now_playing_pane))
        host.addView(sheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // Before Android 11 a child that consumed the insets kept them from its siblings: each child gets them here.
            ViewCompat.setOnApplyWindowInsetsListener(host) { v, insets ->
                for (i in 0 until (v as ViewGroup).childCount) ViewCompat.dispatchApplyWindowInsets(v.getChildAt(i), insets)
                WindowInsetsCompat.CONSUMED
            }
        }
        sheet.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                pose(motion.progress)
                outline.setRoundRect(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt(), radius)
            }
        }
        sheet.clipToOutline = true
        page = NowPlayingPage(activity, sheet, viewModel, onClose = { collapse() })
        page.onColors = { updateBars(force = true) }
        sheet.ground = ::drawGround
        sheet.underlay = ::drawMini
        sheet.listener = gestures
        sheet.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> remeasure() }
        mini.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> remeasure() }
        mini.gestures.liftsBar = false
        mini.gestures.pull = pull
        activity.onBackPressedDispatcher.addCallback(activity, back)

        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Nothing left to show once connected (the queue was cleared): back into the (now idle) mini player.
                combine(activity.graph.playbackClient.snapshot, PlayerSources.spotify) { local, spotify ->
                    local.connected && local.idle && spotify == null
                }.collect { empty -> if (empty && motion.opening) collapse() }
            }
        }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                // Off screen: whatever was moving is where it was going.
                if (motion.moving || motion.phase == PlayerSheetMotion.Phase.HELD) {
                    motion.snap(if (motion.opening) 1f else 0f)
                    render()
                }
                page.stop()
            }

            override fun onStart(owner: LifecycleOwner) {
                if (shown) {
                    page.onShown()
                    page.setLiving(motion.expanded)
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                if (framePosted) choreographer.removeFrameCallback(frame)
                page.release()
            }
        })
    }

    private companion object {
        /** The longest step one frame may take (a frame that came late does not throw the sheet). */
        const val MAX_STEP_S = 0.05f
    }
}
