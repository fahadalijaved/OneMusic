package com.fahadali.onemusic.ui.common

/**
 * A header on its way from standing on the plain page to floating over it, as the page scrolls its first way: everything about it follows
 * the finger, [part] of the way there ([0, 1]), so it can stop anywhere and turn round.
 */
object Closing {
    /** How much of the name is left: it is gone before anything comes near its place. */
    fun name(part: Float): Float = (1f - part * NAME_GONE).coerceIn(0f, 1f)

    /** How far the glass has come in: over the second half, once the page's first rows get near it. */
    fun glass(part: Float): Float = ((part - GLASS_FROM) / (1f - GLASS_FROM)).coerceIn(0f, 1f)

    /** How far what stands on the glass has drawn in to it: done before the glass comes. */
    fun drawn(part: Float): Float = (part / GLASS_FROM).coerceIn(0f, 1f)

    private const val NAME_GONE = 1.8f
    private const val GLASS_FROM = 0.5f
}
