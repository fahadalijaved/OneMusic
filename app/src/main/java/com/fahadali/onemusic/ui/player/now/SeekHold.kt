package com.fahadali.onemusic.ui.player.now

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.widget.TextView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.player.motion.Ease

/**
 * What the player's page shows while a finger holds the seek bar, as One UI 9.5's does: where the song is, over the finger and moving with
 * it, instead of the [times] under the bar; nothing in the way of that (the small buttons, [options], fade out); and, once it has been
 * held for [HINT_AFTER_MS] or the finger is lifted off it, a bubble that says how to seek more slowly, then how slowly it is seeking.
 */
class SeekHold(page: View, private val seek: View, private val times: List<View>, private val options: View) {

    private val layout = page.findViewById<PlayerPageLayout>(R.id.np_column)
    private val status = page.findViewById<View>(R.id.np_status)
    private var replaced = options
    private val time: TextView = page.findViewById(R.id.np_scrub_time)
    private val hint: TextView = page.findViewById(R.id.np_scrub_hint)
    private var held = false
    private var hinting = false
    private var moving: AnimatorSet? = null
    private val hintDue = Runnable { showHint(true) }

    fun setColor(color: Int) = time.setTextColor(color)

    /** The time where the song is now. */
    fun say(text: CharSequence) {
        time.text = text
    }

    /** The finger is down on the bar at [x]. */
    fun down(x: Float) {
        if (!seek.isEnabled) return
        replaced = if (layout.places?.actionsAboveSeek == false) status else options
        held = true
        tell(R.string.seek_slower_hint)
        follow(x)
        show(true)
        hint.postDelayed(hintDue, HINT_AFTER_MS)
    }

    /** It moves to [x], the song at [rate] of its speed. */
    fun move(x: Float, rate: FineScrub.Rate) {
        if (!held) return
        follow(x)
        tell(
            when (rate) {
                FineScrub.Rate.FULL -> R.string.seek_slower_hint
                FineScrub.Rate.HALF -> R.string.seek_half
                FineScrub.Rate.QUARTER -> R.string.seek_quarter
            },
        )
        if (rate != FineScrub.Rate.FULL) showHint(true)
    }

    private fun tell(words: Int) {
        val now = hint.context.getString(words)
        if (hint.text.toString() == now) return
        hint.text = now
        // The page puts the bubble where it stands, as wide as its words.
        hint.requestLayout()
    }

    /** It has let go. */
    fun up() {
        if (!held) return
        held = false
        show(false)
        showHint(false)
    }

    private fun follow(x: Float) {
        val end = PlayerPlaces.SEEK_SIDE_DP * seek.resources.displayMetrics.density
        time.translationX = x.coerceIn(end, (seek.width - end).coerceAtLeast(end)) - time.width / 2f
    }

    private fun show(on: Boolean) {
        moving?.cancel()
        moving = null
        val alpha = if (on) 1f else 0f
        val away = if (on) 0f else FROM * time.height
        val others = 1f - alpha
        if (!seek.isShown || !ValueAnimator.areAnimatorsEnabled()) {
            time.alpha = alpha
            time.translationY = away
            for (other in times + replaced) other.alpha = others
            return
        }
        if (on && time.alpha == 0f) time.translationY = FROM * time.height
        val fades = (times + replaced).map { ObjectAnimator.ofFloat(it, View.ALPHA, others).setDuration(FADE_MS).apply { interpolator = Ease.EVEN } }
        val shows = ObjectAnimator.ofFloat(time, View.ALPHA, alpha).setDuration(FADE_MS).apply {
            interpolator = Ease.EVEN
            startDelay = FADE_AFTER_MS
        }
        val moves = ObjectAnimator.ofFloat(time, View.TRANSLATION_Y, away).setDuration(MOVE_MS).apply { interpolator = Ease.HELD }
        moving = AnimatorSet().apply {
            playTogether(fades + shows + moves)
            start()
        }
    }

    private fun showHint(on: Boolean) {
        hint.removeCallbacks(hintDue)
        if (hinting == on) return
        hinting = on
        hint.animate().cancel()
        hint.visibility = View.VISIBLE
        val alpha = if (on) 1f else 0f
        val gone = Runnable { if (!hinting) hint.visibility = View.INVISIBLE }
        if (!hint.isShown || !ValueAnimator.areAnimatorsEnabled()) {
            hint.alpha = alpha
            gone.run()
        } else {
            hint.animate().alpha(alpha).setDuration(HINT_FADE_MS).withEndAction(gone).start()
        }
    }

    companion object {
        /** Held this long, the bar says that it can go slower. */
        const val HINT_AFTER_MS = 1_000L

        private const val FADE_MS = 200L
        private const val FADE_AFTER_MS = 50L
        private const val MOVE_MS = 250L

        /** The time comes from this much of its height below its place. */
        private const val FROM = 0.6f
        private const val HINT_FADE_MS = 150L
    }
}
