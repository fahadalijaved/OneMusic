package com.fahadali.onemusic.ui.player.now

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.Haptics

/**
 * Taps on the cover. One opens the lyrics in its place, or, on the small cover they leave, brings it back ([tap]): at once, with a tick.
 * A second one right after it ([DOUBLE_MS]) takes that back and moves the song instead: ten seconds back on the cover's first half, ten
 * on on its second, with a word of it there for a moment. Each tap that follows is ten seconds more.
 *
 * By the second tap the cover is on its way to its corner, so those are read from where it was, over all that comes in its place:
 * nobody means a line of the lyrics that was not there yet.
 */
@SuppressLint("ClickableViewAccessibility") // The seek bar does the same for TalkBack and keys.
class CoverTaps(
    private val slot: FrameLayout,
    cover: View,
    private val enabled: () -> Boolean,
    /** The cover has its place, or is on its way back to it, and its song can be moved. */
    private val jumps: () -> Boolean,
    private val tap: () -> Unit,
    private val jump: (Long) -> Unit,
) {

    private val said = TextView(slot.context).apply {
        textSize = 16f
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        setTextColor(0xFFFFFFFF.toInt())
        setBackgroundResource(R.drawable.cover_jump)
        val side = resources.getDimensionPixelSize(R.dimen.space_l)
        val up = resources.getDimensionPixelSize(R.dimen.space_s)
        setPadding(side, up, side, up)
        alpha = 0f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Over the cover's whole place while a tap there still belongs to the one before it. */
    private val follow = View(slot.context).apply {
        // Not GONE: it is laid out before it is wanted, and showing it lays out nothing as the cover sets off.
        visibility = View.INVISIBLE
        // Drawn over, and so touched before, the lyrics and the queue, whenever they were added.
        translationZ = 1f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val over = Runnable { follow.visibility = View.INVISIBLE }

    /** The tap before was taken for a single one: a second takes back what it did. */
    private var tapped = false

    /** The finger down has moved the song already. */
    private var added = false
    private var total = 0L

    init {
        slot.addView(said, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        slot.addView(follow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val taps = GestureDetector(slot.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = enabled()

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                // It went from under the finger.
                if (!enabled()) return false
                val second = jumps()
                Haptics.tick(slot)
                tap()
                if (second) {
                    tapped = true
                    total = 0L
                    waitFor(DOUBLE_MS)
                }
                return true
            }
        })
        // Each tap for itself: Android's own second one is left out, or two quick ones would count as one.
        taps.setOnDoubleTapListener(null)
        cover.setOnTouchListener { _, event -> taps.onTouchEvent(event) }
        val more = GestureDetector(slot.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                // The second one counts as it lands: the cover is under way.
                if (tapped) {
                    tapped = false
                    tap()
                    move(e.x)
                } else {
                    added = false
                }
                return true
            }

            // The ones after it as they lift: a drag that closes the player may begin here too.
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (added) added = false else move(e.x)
                return true
            }
        })
        more.setOnDoubleTapListener(null)
        follow.setOnTouchListener { _, event -> more.onTouchEvent(event) }
    }

    private fun move(x: Float) {
        added = true
        go(on = (x > follow.width / 2f) == (slot.layoutDirection != View.LAYOUT_DIRECTION_RTL))
        waitFor(TOGETHER_MS)
    }

    private fun waitFor(ms: Long) {
        follow.visibility = View.VISIBLE
        slot.removeCallbacks(over)
        slot.postDelayed(over, ms)
    }

    private fun go(on: Boolean) {
        val by = if (on) STEP_MS else -STEP_MS
        total = if ((total > 0) == on) total + by else by
        Haptics.tick(slot)
        jump(by)
        val seconds = (kotlin.math.abs(total) / 1000).toInt()
        said.text = slot.resources.getString(if (on) R.string.cover_jump_on else R.string.cover_jump_back, seconds)
        said.animate().cancel()
        said.translationX = slot.width / 4f * (if (on) 1 else -1) * (if (slot.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1)
        said.bringToFront()
        said.alpha = 1f
        said.animate().alpha(0f).setStartDelay(STAYS_MS).setDuration(FADE_MS).start()
    }

    private companion object {
        const val STEP_MS = 10_000L

        /** A second tap within this belongs to the first (Android's own time for it). */
        const val DOUBLE_MS = 300L

        /** And one more within this adds to the jump. */
        const val TOGETHER_MS = 1_200L
        const val STAYS_MS = 350L
        const val FADE_MS = 250L
    }
}
