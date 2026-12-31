package com.fahadali.onemusic.ui.common

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.oneui.floatingactioncontainer.FloatingGroupLayout

/**
 * Keeps the floating bar's frosted pill (the mini player's, or the selection actions') showing what is behind it now.
 *
 * The library's floating container draws the pill: its blur is Samsung's canvas blur on the container's projection background views.
 * That blur samples what is behind a view only when the view itself is redrawn. The container redraws them when the pill moves or
 * resizes, and when a list registered with it scrolls; OneMusic registers none (the pages sit in a pager, with carousels in them), and a
 * list scrolling in another part of the window does not redraw the pill. So the glass kept the picture of the moment it last drew.
 *
 * Here, while the window moves, the pill is redrawn every frame. A scroll anywhere in the window (lists, carousels and the pager report
 * theirs through the view tree), a layout, an app bar it [follow]s collapsing (a detail page's large title; the main screen's toolbar
 * is fixed and needs none) or [kick] opens a short window, and before each frame drawn in that window the pill is redrawn. Nothing
 * more is drawn while nothing moves. What changes in the page without either (a cover that has loaded, a playing row) is heard through
 * the page's root ([GlassGround]): if it lies behind the pill, the pill is redrawn in that same frame.
 *
 * When the page under the pill changes ([settle]: another tab, the search page, Now Playing folding back), the blur is also cleared and
 * set up again a little later, as the library first set it up, so the glass does not keep the old page's picture.
 *
 * When the screen comes back ([wake]: from another app, from another page) it is only redrawn. Taking the glass off and on there, twice
 * within half a second while the window still slid in, made the bar flicker.
 *
 * Only the pill's own views are redrawn, and nothing is allocated per frame. Everything is unhooked when the container leaves the
 * window.
 *
 * While Now Playing covers the pill ([cover]) nothing here touches it: no redraw and no setting up again. The blur keeps the picture
 * it took of the page under it until something sets it up again, and set up (or redrawn) under the sheet it took the sheet: the pill
 * came back from Now Playing in the frost's colour and turned grey only when the delayed set-up ran, 120 ms after the sheet had
 * landed. Now nothing is set up while the sheet is over it, and the moment the sheet has folded back into it (the same frame) the
 * blur is set up again on the page, then twice more as after any [settle].
 *
 * The glass is the one every floating bar of One UI 9.5's own apps has ([PILL_LIGHT], [PILL_DARK]), and the pill keeps the library's own
 * shadow, as theirs do. What floats over a page's top is clearer ([CLEAR_LIGHT], [CLEAR_DARK]).
 *
 * Whether the pill is glass is written once to the log, at warning level under [CanvasBlur.TAG] (kept in release builds): "floating
 * pill: glass (canvas blur)", or "floating pill: solid" and why (not supported, Reduce transparency, a theme, or the exception).
 */
class FloatingGlass internal constructor(
    private val host: View,
    private val glass: Glass,
    private val clock: Clock = Clock { SystemClock.uptimeMillis() },
) {
    /**
     * The frosted views: [redraw] makes them sample what is behind them again, [rearm] sets their blur up again and says whether the
     * blur is on.
     */
    interface Glass {
        fun redraw()
        fun rearm(): Boolean

        /** Whether the blur is on, as last set up. */
        val blurred: Boolean get() = false

        /** Whether it is set up for how things are now: light or dark, and Reduce transparency or a theme on or not. */
        val current: Boolean get() = true
    }

    fun interface Clock {
        fun now(): Long
    }

    private var until = 0L
    private var observer: ViewTreeObserver? = null
    private var ground: GlassGround? = null

    /** Something behind the pill is drawn anew in the coming frame. */
    internal var changed = false
        private set
    private val hostAt = IntArray(2)
    private val targetAt = IntArray(2)
    private var appBar: AppBarLayout? = null

    /** Whether the pill is being redrawn before every frame. */
    val refreshing: Boolean get() = !covered && clock.now() < until

    /** Whether Now Playing is over the pill ([cover]). */
    var covered: Boolean = false
        private set

    /** Whether the pill is Samsung's glass (else the library's solid pill). */
    val blurred: Boolean get() = glass.blurred

    /** Hears each set-up of the blur: whether it is on. */
    var onBlur: ((Boolean) -> Unit)? = null

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        if (refreshing || changed) glass.redraw()
        changed = false
        true
    }
    private val scrolled = ViewTreeObserver.OnScrollChangedListener { kick() }
    private val laidOut = ViewTreeObserver.OnGlobalLayoutListener { kick() }
    private val collapsed = AppBarLayout.OnOffsetChangedListener { _, _ -> kick() }

    private val rearm = Runnable { rearmNow() }

    private fun rearmNow() {
        if (!host.isAttachedToWindow || covered) return
        val on = glass.rearm()
        onBlur?.invoke(on)
        kick()
    }

    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = hook()
        override fun onViewDetachedFromWindow(v: View) = unhook()
    }

    init {
        host.addOnAttachStateChangeListener(attachment)
        if (host.isAttachedToWindow) hook()
    }

    /** Also redraws the pill while [bar] collapses or expands: the page then moves under the pill without scrolling. */
    fun follow(bar: AppBarLayout): FloatingGlass {
        appBar?.removeOnOffsetChangedListener(collapsed)
        appBar = bar
        if (observer != null) bar.addOnOffsetChangedListener(collapsed)
        return this
    }

    /** Something under the pill moved: the pill is redrawn now and before every frame for a short while. */
    fun kick() {
        if (covered) return
        until = clock.now() + WINDOW_MS
        glass.redraw()
    }

    /** Whether [view] is the pill, or stands on it. */
    internal fun carries(view: View): Boolean {
        var at: Any? = view
        while (at is View) {
            if (at === host) return true
            at = at.parent
        }
        return false
    }

    /** [target], in the page, is drawn anew in the coming frame: if it reaches behind the pill, so is the pill. */
    internal fun behindRedrawn(target: View) {
        if (covered || changed || host.width == 0) return
        host.getLocationInWindow(hostAt)
        target.getLocationInWindow(targetAt)
        changed = targetAt[0] < hostAt[0] + host.width && hostAt[0] < targetAt[0] + target.width &&
            targetAt[1] < hostAt[1] + host.height && hostAt[1] < targetAt[1] + target.height
    }

    /** The page under the pill changed and has come to rest: redrawn as by [kick], and the blur set up again twice after. */
    fun settle() {
        if (covered) return
        kick()
        host.removeCallbacks(rearm)
        host.postDelayed(rearm, REARM_FIRST_MS)
        host.postDelayed(rearm, REARM_AGAIN_MS)
    }

    /** The screen comes back into view: redrawn until it has come to rest, and set up again only if something about the glass changed. */
    fun wake() {
        if (covered) return
        if (!glass.current) rearmNow()
        until = clock.now() + WAKE_MS
        glass.redraw()
    }

    /**
     * Now Playing comes over the pill ([on]) or has folded back into it. Over it, the pill is left alone (a set-up waiting is called
     * off). Back, the blur is set up again at once, before the frame that shows the pill alone is drawn, then as by [settle].
     */
    fun cover(on: Boolean) {
        if (covered == on) return
        covered = on
        if (on) {
            host.removeCallbacks(rearm)
            until = 0L
            changed = false
            return
        }
        rearmNow()
        settle()
    }

    private fun hook() {
        if (observer != null) return
        val vto = host.viewTreeObserver
        vto.addOnPreDrawListener(preDraw)
        vto.addOnScrollChangedListener(scrolled)
        vto.addOnGlobalLayoutListener(laidOut)
        observer = vto
        ground = GlassGround.of(host)?.also { it.watch.add(this) }
        appBar?.addOnOffsetChangedListener(collapsed)
        kick()
    }

    private fun unhook() {
        host.removeCallbacks(rearm)
        until = 0L
        changed = false
        ground?.watch?.remove(this)
        ground = null
        appBar?.removeOnOffsetChangedListener(collapsed)
        val vto = observer ?: return
        observer = null
        if (vto.isAlive) {
            vto.removeOnPreDrawListener(preDraw)
            vto.removeOnScrollChangedListener(scrolled)
            vto.removeOnGlobalLayoutListener(laidOut)
        }
    }

    /** The library container's own frosted views (one per pill it can draw). */
    @SuppressLint("RestrictedApi")
    private class ContainerGlass(private val floating: FloatingGroupLayout) : Glass {
        private val views = floating.projectionView.prjBgViewList.toTypedArray()

        override var blurred = false
            private set

        private var setUpAtNight = false

        override val current: Boolean
            get() = blurred == (floating.applyFloatingItemBackgroundBlur && CanvasBlur.available(floating.context)) &&
                (!blurred || setUpAtNight == CanvasBlur.night(floating.context))

        init {
            // One UI 9.5's light along the bar's upper edge, glass or not.
            for (v in views) v.foreground = EdgeLight(v.context)
            // The library set its own thick preset up as it was made; ours replaces it at once.
            rearm()
        }

        override fun redraw() {
            for (v in views) if (v.visibility == View.VISIBLE && v.isBlurApplied()) v.invalidate()
        }

        /**
         * What the container does when it is made, with the pill's own tone in the current light or dark look. Where blur cannot be
         * on (Reduce transparency, a theme, an older phone), applying fails and the view keeps the library's solid background.
         */
        override fun rearm(): Boolean {
            val context = floating.context
            if (!floating.applyFloatingItemBackgroundBlur) {
                log { "solid (the container's blur is off)" }
                blurred = false
                return false
            }
            val tone = if (CanvasBlur.night(context)) PILL_DARK else PILL_LIGHT
            var on = false
            var failure: Throwable? = null
            for (v in views) {
                val applied = try {
                    v.clearBlurInfo(context)
                    v.applyBlurCurveInfo(tone.curve)
                } catch (t: Throwable) {
                    failure = t
                    false
                }
                on = on || applied
            }
            val error = failure
            log {
                when {
                    on -> "glass (canvas blur)"
                    error != null -> "solid (exception: ${error.javaClass.simpleName}: ${error.message})"
                    else -> "solid (${CanvasBlur.offReason(context)})"
                }
            }
            blurred = on
            setUpAtNight = CanvasBlur.night(context)
            return on
        }
    }

    companion object {
        /** Whether the pill's glass line has been written in this process. */
        private val logged = java.util.concurrent.atomic.AtomicBoolean(false)

        private inline fun log(what: () -> String) {
            if (logged.compareAndSet(false, true)) Log.w(CanvasBlur.TAG, "floating pill: " + what())
        }

        /** The frost of One UI 9.5's floating bars, over a light page and over a dark one: its middle step of three. */
        val PILL_LIGHT = CanvasBlur.Tone(radius = 240, saturation = 0.4f, level = 20f, from = 15f, low = 173.1f, high = 249.6f)
        val PILL_DARK = CanvasBlur.Tone(radius = 240, saturation = 0.4f, level = -15f, from = 0f, low = 31.2f, high = 112.8f)

        /**
         * The clearer glass of the headers and of the round buttons over a page: the clearest step of One UI 9.5's own, so what scrolls
         * under them shows through in soft colours, and the words and icons on it stay readable over any cover.
         */
        val CLEAR_LIGHT = CanvasBlur.Tone(radius = 200, saturation = 0.5f, level = 15f, from = 15f, low = 122.4f, high = 249.9f)
        val CLEAR_DARK = CanvasBlur.Tone(radius = 200, saturation = 0.45f, level = -15f, from = 0f, low = 22.3f, high = 160f)

        /** How long the pill keeps being redrawn after the last movement (a fling's tail, item animations). */
        const val WINDOW_MS = 400L

        /** The same after the screen came back: a swipe from another app takes longer to come to rest. */
        const val WAKE_MS = 900L

        /** When the blur is set up again after [settle]: once the new page has drawn, and once more after late layouts. */
        const val REARM_FIRST_MS = 120L
        const val REARM_AGAIN_MS = 450L

        /** Keeps [floating]'s pill live while it is in the window. */
        fun attach(floating: FloatingGroupLayout): FloatingGlass = FloatingGlass(floating, ContainerGlass(floating))
    }
}
