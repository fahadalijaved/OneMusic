package com.fahadali.onemusic.ui.player.now

import android.animation.ValueAnimator
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import androidx.core.animation.doOnEnd
import coil3.SingletonImageLoader
import coil3.request.Disposable
import coil3.request.target
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Now Playing's cover, wherever it is: in its place ([put]), smaller and lower while the song is paused ([paused]), small in its corner
 * while the lyrics have its place ([take]), away while a phone's queue has it ([hidden]), and under a finger that swipes it. Everything
 * that moves the cover's box meets here ([place]); it is always one picture that moves.
 *
 * A swipe pages through the queue as a pager does: the cover follows the finger and the one beside it, a whole page away, comes in after
 * it. Let go past half a page, or with a flick, it goes on to that one; the song's words wait until it is there. Where the queue has no
 * song that way the cover only gives a little.
 */
class CoverSwipe(
    /** The page the covers are laid out on. */
    private val page: View,
    private val box: View,
    private val side: View,
    private val sideArt: ImageView,
    private val sideGlyph: View,
    /** The cover was put somewhere: how large it is drawn, and how far it is into the corner (0..1). */
    private val onPlaced: (scale: Float, cornered: Float) -> Unit,
) {
    private var places: PlayerPlaces? = null
    private var next: Beside? = null
    private var previous: Beside? = null
    private var shown: Beside? = null
    private var load: Disposable? = null
    private var settling: ValueAnimator? = null

    /** Where the cover is, in widths of its page: -1 all the way to the next one. */
    private var at = 0f

    /** The song beside the one playing: its row in the queue, and its cover ([art] null: it has none). */
    data class Beside(val row: Int, val art: String?)

    /** How far it is on its way to the paused cover's size and place (0..1). */
    var paused = 0f
        set(value) {
            field = value
            place()
        }

    /** How far the lyrics have taken the cover's place (0..1). */
    var taken = 0f
        private set

    /** The same with the sheet open only: what the cover fades by where it has no corner to go to (as the sheet leaves, it is back). */
    private var covered = 0f

    fun take(taken: Float, covered: Float) {
        this.taken = taken
        this.covered = covered
        place()
    }

    /** How far the queue has put it out of sight (0..1). */
    var hidden = 0f
        set(value) {
            if (field == value) return
            field = value
            place()
        }

    /** The page was laid out: the cover stands where that says. */
    fun put(places: PlayerPlaces) {
        this.places = places
        place()
    }

    /** It has somewhere to be while the lyrics are up. */
    val hasCorner: Boolean get() = places?.corner != null

    /** A song is being gone to: until it is there, no other swipe begins. */
    var landing = false
        private set

    init {
        side.visibility = View.INVISIBLE
    }

    fun begin(next: Beside?, previous: Beside?) {
        settling?.cancel()
        settling = null
        this.next = next
        this.previous = previous
        hideSide()
        move(0f)
    }

    fun drag(total: Float) {
        val width = pageWidth()
        val beside = if (total < 0f) next else previous
        if (beside == null) {
            hideSide()
            move(total / width * RESIST)
            return
        }
        if (shown !== beside) show(beside)
        move((total / width).coerceIn(-1f, 1f))
    }

    /** The song a drag of [total] pixels goes on to, let go at [velocity] pixels a second; null: back to the one playing. */
    fun meant(total: Float, velocity: Float, flick: Float): Beside? = when (toward(total / pageWidth(), velocity, flick)) {
        1 -> next
        -1 -> previous
        else -> null
    }?.takeIf { it === shown }

    /** The finger let go for good, on its way to [beside]: the covers finish their way, then [landed] gets the picture now in place. */
    fun finish(beside: Beside, landed: (Drawable?) -> Unit) {
        landing = true
        settle(if (beside === next) -1f else 1f) {
            landing = false
            landed(sideArt.drawable)
            move(0f)
            hideSide()
        }
    }

    /** Given up: back where it was. */
    fun cancel() = settle(0f) { hideSide() }

    private fun settle(to: Float, done: () -> Unit) {
        settling?.cancel()
        if (!box.isShown || !ValueAnimator.areAnimatorsEnabled()) {
            move(to)
            done()
            return
        }
        settling = ValueAnimator.ofFloat(at, to).apply {
            duration = settleMs(abs(to - at) * pageWidth(), box.resources.displayMetrics.densityDpi)
            interpolator = DecelerateInterpolator()
            addUpdateListener { move(it.animatedValue as Float) }
            doOnEnd {
                if (settling === it) {
                    settling = null
                    done()
                }
            }
            start()
        }
    }

    private fun show(beside: Beside) {
        shown = beside
        load?.dispose()
        sideArt.setImageDrawable(null)
        sideGlyph.visibility = if (beside.art.isNullOrBlank()) View.VISIBLE else View.INVISIBLE
        side.visibility = View.VISIBLE
        val art = beside.art?.takeIf { it.isNotBlank() } ?: return
        load = SingletonImageLoader.get(sideArt.context).enqueue(playerCoverRequest(sideArt.context, art).target(sideArt).build())
    }

    private fun hideSide() {
        shown = null
        load?.dispose()
        load = null
        side.visibility = View.INVISIBLE
        sideArt.setImageDrawable(null)
    }

    private fun move(to: Float) {
        at = to
        place()
    }

    private val window = Rect()

    private fun place() {
        val p = places ?: return
        // The box is laid out at the playing cover's place, to the pixel: from there it is moved and made smaller.
        val own = p.cover
        if (own.width <= 0f) return
        val rest = p.cover.toward(p.coverPaused, paused)
        val corner = if (taken > 0f) p.corner else null
        val cornered = if (corner != null) taken else 0f
        // Beside the title it draws in and rises before it goes across, so it passes over the song's name and not through it.
        val ahead = PlayerSheetPose.lerp(1f - (1f - cornered) * (1f - cornered), cornered, p.headed)
        val size = if (corner != null) PlayerSheetPose.lerp(rest.width, corner.width, ahead) else rest.width
        val x = if (corner != null) PlayerSheetPose.lerp(rest.centerX, corner.centerX, cornered) else rest.centerX
        val y = if (corner != null) PlayerSheetPose.lerp(rest.centerY, corner.centerY, ahead) else rest.centerY
        val scale = size / own.width
        val away = at * pageWidth()
        box.scaleX = scale
        box.scaleY = scale
        box.translationX = x - own.centerX + away * (1f - cornered)
        box.translationY = y - own.centerY
        box.alpha = (1f - hidden) * if (corner == null) 1f - covered else 1f
        // The one coming in is the size the one leaving is.
        side.scaleX = scale
        side.scaleY = scale
        side.translationX = box.translationX + (if (at <= 0f) 1f else -1f) * pageWidth()
        side.translationY = box.translationY
        side.alpha = box.alpha
        // Beside the queue or the title the covers come and go at their own column's edges; full ones melt there (CoverArea).
        page.clipBounds = if (shown == null || p.pane.width >= page.width || p.full > 0f) null
        else window.apply { set(p.pane.left.toInt(), 0, p.pane.right.toInt(), page.height) }
        onPlaced(scale, cornered)
    }

    /** How far one cover is from the next: a page, or as wide as a full cover is where that is more. */
    private fun pageWidth() = (places?.let { maxOf(it.pane.width, it.cover.width) } ?: page.width.toFloat()).coerceAtLeast(1f)

    fun release() {
        settling?.cancel()
        load?.dispose()
    }

    companion object {
        /** How much of the finger's way it gives where there is no song. */
        const val RESIST = 0.12f

        /**
         * Where a swipe [dragged] pages far (negative: toward the next song) goes on to, let go at [velocity] pixels a second: 1 the
         * next song, -1 the previous one, 0 back. The pager's own rule: a flick (faster than [flick]) goes the way it points, else the
         * nearer page.
         */
        fun toward(dragged: Float, velocity: Float, flick: Float): Int = when {
            abs(velocity) > flick -> if (velocity < 0f) (if (dragged < 0f) 1 else 0) else (if (dragged > 0f) -1 else 0)
            dragged <= -0.5f -> 1
            dragged >= 0.5f -> -1
            else -> 0
        }

        /** How long the pager takes for [distance] pixels more: a tenth of a second an inch and no more, slowing down over three times that. */
        fun settleMs(distance: Float, dpi: Int): Long = ceil(ceil(distance * INCH_MS / dpi).coerceAtMost(INCH_MS) / SLOWING).toLong()

        private const val INCH_MS = 100f
        private const val SLOWING = 0.3356f
    }
}
