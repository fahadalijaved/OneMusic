package com.fahadali.onemusic.engine.party

import kotlin.math.abs

/**
 * What to do about a phone that is a little ahead of or behind the session. A small difference is closed by playing a touch faster or
 * slower (at most [MOST], pitch kept), which nobody hears; only a large one is worth a jump. Two phones in one room sound like one
 * from about 30 ms, so that is what this aims for.
 *
 * Some outputs ignore the speed (a DAC that gets the samples as they are). If the difference does not shrink, jumps close it, from a
 * smaller size on, with a long pause in between: each one is heard.
 */
internal class Drift(private val now: () -> Long) {

    sealed interface Step {
        data class Speed(val speed: Float) : Step
        data object Jump : Step
    }

    private val recent = ArrayDeque<Long>()
    private var since = 0L
    private var from = 0L
    private var correcting = false
    private var speedWorks = true
    private var quietUntil = 0L

    /** Playback has just started or jumped: earlier readings say nothing about it. */
    fun restart(settleMs: Long = SETTLE_MS) {
        recent.clear()
        correcting = false
        quietUntil = now() + settleMs
    }

    /** [ahead]: how far this phone is ahead of the session, in ms (negative: behind). Null: leave everything as it is. */
    fun step(ahead: Long): Step? {
        if (now() < quietUntil) return null
        recent.addLast(ahead)
        while (recent.size > READINGS) recent.removeFirst()
        if (recent.size < READINGS) return null
        // The middle reading: one taken at a bad moment does not count.
        val d = recent.sorted()[READINGS / 2]
        val size = abs(d)
        if (size >= (if (speedWorks) JUMP_MS else JUMP_ONLY_MS)) {
            restart(if (speedWorks) JUMP_PAUSE_MS else JUMP_ONLY_PAUSE_MS)
            return Step.Jump
        }
        if (!speedWorks) return null
        if (size <= (if (correcting) CLOSE_MS else NEAR_MS)) {
            correcting = false
            return Step.Speed(1f)
        }
        if (!correcting) {
            correcting = true
            since = now()
            from = size
        } else if (now() - since > PROOF_MS) {
            if (size > from * 3 / 4) {
                speedWorks = false
                correcting = false
                return Step.Speed(1f)
            }
            since = now()
            from = size
        }
        val by = (size / 6_000f).coerceIn(LEAST, MOST)
        return Step.Speed(if (d > 0) 1f - by else 1f + by)
    }

    companion object {
        const val JUMP_MS = 400L
        const val MOST = 0.04f
        private const val LEAST = 0.01f
        private const val NEAR_MS = 30L
        private const val CLOSE_MS = 10L
        private const val READINGS = 3
        private const val SETTLE_MS = 600L
        private const val JUMP_PAUSE_MS = 2_500L
        private const val PROOF_MS = 5_000L
        private const val JUMP_ONLY_MS = 200L
        private const val JUMP_ONLY_PAUSE_MS = 20_000L
    }
}
