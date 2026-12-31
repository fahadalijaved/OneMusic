package com.fahadali.onemusic.ui.player.now

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos

/**
 * Where Now Playing stands between the mini player and the full screen: one [progress], 0 folded into the mini player's pill and
 * 1 covering the window. Everything on screen is drawn from it ([PlayerSheetPose]), however it is moved:
 * - a tap on the mini player, the notification or a restore: [expand]; the close button and Back: [collapse];
 * - a finger (a pull up on the mini player, a drag down on the player) holds it ([hold]) and lets go ([release]).
 *
 * As One UI 9.5 moves its player: the way to either end takes [MOVE_MS] from wherever it is, less after a quick flick, and starts and
 * ends softly. What moves is [way]; [progress] is the same soft curve taken once more of it, so under a finger too the sheet sets off
 * after it, catches up, and overtakes it.
 *
 * Pure: the host calls [advance] once a frame while [moving] and draws [progress].
 */
class PlayerSheetMotion {

    /** What moves it now: nothing, its own way to an end, or a finger. */
    enum class Phase { REST, MOVING, HELD }

    var phase = Phase.REST
        private set

    /** How much of the way is done, before it is drawn: 0 = the mini player, 1 = the full screen. */
    var way = 0f
        private set

    /** What is drawn: 0 = the mini player, 1 = the full screen. */
    val progress: Float get() = soft(way)

    /** Where it is heading (or rests): 1 open, 0 closed. While held, where it was heading before the finger took it. */
    var target = 0f
        private set

    /** Open, or on its way there. */
    val opening: Boolean get() = target == 1f

    /** Fully open and still. */
    val expanded: Boolean get() = phase == Phase.REST && way == 1f

    /** Folded into the mini player and still: nothing of the player is on screen. */
    val collapsed: Boolean get() = phase == Phase.REST && way == 0f

    /** On its way to one of its ends. */
    val moving: Boolean get() = phase == Phase.MOVING

    /** On its way down to the mini player. */
    val closing: Boolean get() = phase == Phase.MOVING && target == 0f

    private var from = 0f
    private var gone = 0f
    private var takes = MOVE_MS / 1_000f

    /**
     * Opens. With [animate] it sets off from wherever it is: a tap while it is on its way down sends it back up. Already opening or
     * open: nothing changes (a second tap never starts it again).
     */
    fun expand(animate: Boolean) {
        if (!animate) return snap(1f)
        if (target == 1f && phase != Phase.HELD) return
        go(1f, MOVE_MS)
    }

    /** Closes into the mini player; as [expand], a second call while it goes keeps the motion it has. */
    fun collapse(animate: Boolean) {
        if (!animate) return snap(0f)
        if (target == 0f && phase != Phase.HELD) return
        go(0f, MOVE_MS)
    }

    /** At rest at [to] (0 or 1) at once: reduced motion, a restore, or nothing to show. */
    fun snap(to: Float) {
        way = to
        target = to
        phase = Phase.REST
    }

    /** Where the finger took hold of it. */
    private var taken = 0f

    /** A finger has it at [at] of its [way]: it stays there until it is let go. */
    fun hold(at: Float) {
        if (phase != Phase.HELD) taken = way
        phase = Phase.HELD
        way = at.coerceIn(0f, 1f)
    }

    /**
     * The finger lifted, moving at [speed] pixels a second (up / opening positive). Goes on to whichever end [opens] says, sooner after a
     * flick. Returns whether it opens.
     */
    fun release(speed: Float): Boolean {
        val open = opens(taken, way, target == 1f, speed)
        go(if (open) 1f else 0f, moveMs(speed))
        return open
    }

    private fun go(to: Float, ms: Long) {
        target = to
        from = way
        gone = 0f
        takes = ms / 1_000f
        phase = if (way == to) Phase.REST else Phase.MOVING
    }

    /** Moves [seconds] on. Returns whether it is still on its way. */
    fun advance(seconds: Float): Boolean {
        if (phase != Phase.MOVING) return false
        if (seconds <= 0f) return true
        gone += seconds
        if (gone >= takes) {
            way = target
            phase = Phase.REST
            return false
        }
        way = from + (target - from) * soft(gone / takes)
        return true
    }

    companion object {
        /** From wherever it is to either end. */
        const val MOVE_MS = 350L

        /** A finger this fast (pixels a second) flicks it: the direction decides, and from here on it moves faster the faster the finger. */
        const val FLING_SPEED = 5_000f

        /** Faster than this moves it no faster. */
        const val MOST_SPEED = 15_000f

        /** Without a flick: the part of the way the finger has to take it for it to go on to the other end. */
        const val ENOUGH = 0.25f

        /** How long it takes, let go at [speed]. */
        fun moveMs(speed: Float): Long = (MOVE_MS / (abs(speed).coerceIn(FLING_SPEED, MOST_SPEED) / FLING_SPEED)).toLong()

        /** Android's own soft start and end. */
        fun soft(t: Float): Float = when {
            t <= 0f -> 0f
            t >= 1f -> 1f
            else -> ((1.0 - cos(PI * t)) / 2.0).toFloat()
        }

        /** The way at which [progress] is drawn: [soft] the other way round. */
        fun wayOf(progress: Float): Float = (acos(1.0 - 2.0 * progress.coerceIn(0f, 1f)) / PI).toFloat()

        /**
         * Whether a release opens the player: after a flick (at least [FLING_SPEED] either way, positive opening) its direction decides.
         * Otherwise it goes on to where it was heading ([wasOpening]), unless the finger took it at least [ENOUGH] of the way, from
         * [taken] to [way], or all the way, to the other end.
         */
        fun opens(taken: Float, way: Float, wasOpening: Boolean, speed: Float): Boolean {
            if (abs(speed) >= FLING_SPEED) return speed > 0f
            return if (wasOpening) way > 0f && way - taken >= -ENOUGH else way >= 1f || way - taken > ENOUGH
        }
    }
}
