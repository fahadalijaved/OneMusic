package com.fahadali.onemusic.ui.player.now.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.fahadali.onemusic.ui.player.motion.Ease

/**
 * What a jump of ten seconds draws over the picture, as One UI 9.5's video player does: a large faint disc that slides in from the side the
 * jump goes to, stands there with the words on it, and fades.
 */
class JumpDisc @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DISC }
    private var side = 1

    /** Comes in at the end ([side] 1) or the start (-1) of the picture, and goes again. */
    fun show(side: Int) {
        // Another jump to the same side while it still stands there: it stays, and only the time begins anew.
        val there = visibility == VISIBLE && this.side == side && alpha == 1f
        this.side = side
        animate().cancel()
        visibility = VISIBLE
        if (!there) {
            translationX = width * REACH * side
            alpha = 0f
        }
        invalidate()
        animate().translationX(0f).setStartDelay(0).setDuration(IN_MS).setInterpolator(Ease.QUICK)
            .setUpdateListener { alpha = maxOf(alpha, (it.currentPlayTime / FADE_IN_MS).coerceIn(0f, 1f)) }
            .withEndAction { leave() }.start()
    }

    private fun leave() {
        animate().setUpdateListener(null).alpha(0f).setDuration(OUT_MS).setInterpolator(GOING).withEndAction { visibility = INVISIBLE }.start()
    }

    override fun onDraw(canvas: Canvas) {
        // Its middle lies outside the picture: what shows is a wide arc over that third of it.
        val r = height * RADIUS
        val edge = width * REACH
        canvas.drawCircle(if (side > 0) width - edge + r else edge - r, height / 2f, r, paint)
    }

    companion object {
        /** One UI's: a fifth opaque. */
        private const val DISC = 0x33FFFFFF

        /** How much of the picture it covers from the side, and its radius in heights of the picture. */
        private const val REACH = 1f / 3f
        private const val RADIUS = 0.9f

        const val IN_MS = 350L
        private const val FADE_IN_MS = 100f
        const val OUT_MS = 250L
        private val GOING = Ease(0.67f, 1f, 0.33f, 0f)
    }
}
