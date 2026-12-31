package com.fahadali.onemusic.ui.player.now

import android.graphics.RectF
import com.fahadali.onemusic.ui.player.motion.Ease

/**
 * What the player looks like at a [PlayerSheetMotion.progress] p (0 = the mini player, 1 = the full screen), as One UI 9.5 draws its
 * own on the way. Pure arithmetic, read once a frame:
 * - the sheet's bounds grow from the mini player's pill to the window ([bounds]); it keeps the pill's round corners for most of the way
 *   ([radius]);
 * - its page colour comes in over the mini player's all the way ([backdropAlpha]) while the mini player's words and buttons, riding the
 *   sheet's top edge, fade out ([miniAlpha]);
 * - the page (bar, title, seek bar, buttons) comes in on the last part, in its place ([pageAlpha]);
 * - the cover flies between the mini player's cover and its own place on the same p ([cover]), so it never leaves the sheet.
 */
object PlayerSheetPose {

    /** The page starts to show here, once the cover on its way is past its words, and is fully in at 1. */
    const val PAGE_IN_FROM = 0.6f

    /** The sheet's corners are the pill's up to here, and gone at 1. */
    const val CORNERS_UNTIL = 0.8f

    fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** 0 below [from], 1 above [to], a smooth S between. */
    fun smoothstep(from: Float, to: Float, x: Float): Float {
        val t = part(from, to, x)
        return t * t * (3f - 2f * t)
    }

    /** 0 below [from], 1 above [to], a straight line between. */
    fun part(from: Float, to: Float, x: Float): Float = ((x - from) / (to - from)).coerceIn(0f, 1f)

    /** The sheet's bounds at [p], from [pill] to [full], into [out]. */
    fun bounds(p: Float, pill: RectF, full: RectF, out: RectF) {
        out.set(lerp(pill.left, full.left, p), lerp(pill.top, full.top, p), lerp(pill.right, full.right, p), lerp(pill.bottom, full.bottom, p))
    }

    /** The sheet's corner radius at [p]: the pill's round ends, and square at full screen. */
    fun radius(p: Float, pillRadius: Float) = pillRadius * (1f - part(CORNERS_UNTIL, 1f, p))

    /** The sheet is no longer the pill's glass but its colour, all of it, from this progress on. */
    const val GROUND_IN = 0.04f

    /** The mini player's colour under the page's: while that comes in, the list under the sheet does not show through it. */
    fun groundAlpha(p: Float) = smoothstep(0f, GROUND_IN, p)

    fun backdropAlpha(p: Float) = Ease.EVEN.getInterpolation(p)

    fun miniAlpha(p: Float) = 1f - Ease.SOFT.getInterpolation(p)

    fun pageAlpha(p: Float) = part(PAGE_IN_FROM, 1f, p)

    /** Where the cover is at [p], between the mini player's cover [mini] and its own place [own] (both as drawn), into [out]. */
    fun cover(p: Float, mini: RectF, own: RectF, out: RectF) = bounds(p, mini, own, out)
}
