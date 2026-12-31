package com.fahadali.onemusic.ui.player.now

/**
 * How much of what comes in the cover's place (the lyrics, the queue) shows on the way: in once the cover is clear of its first line, out
 * at once and before the cover is back over it. Turned round halfway it goes on from where it was, never up on its way out or down on its
 * way in.
 */
class PlaceFade {
    private var shown = 0f

    /** [taken]: the part of its way the cover is into its corner (0..1); [coming]: it is going there. */
    fun at(taken: Float, coming: Boolean): Float {
        shown = if (coming) {
            maxOf(shown, PlayerSheetPose.smoothstep(CLEAR, 1f, taken))
        } else {
            minOf(shown, PlayerSheetPose.smoothstep(GONE, 1f, taken))
        }
        return shown
    }

    private companion object {
        const val CLEAR = 0.82f
        const val GONE = 0.45f
    }
}
