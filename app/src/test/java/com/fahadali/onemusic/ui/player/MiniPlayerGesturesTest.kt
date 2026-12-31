package com.fahadali.onemusic.ui.player

import com.fahadali.onemusic.ui.player.MiniPlayerGestures.Mode
import com.fahadali.onemusic.ui.player.MiniPlayerGestures.Swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** How the mini player reads a drag: decided once past the slop, swipes judged on lift, the bar's eased rise under a pull. */
class MiniPlayerGesturesTest {

    private val slop = 10f

    @Test
    fun insideTheSlopNothingIsDecided() {
        assertEquals(Mode.UNDECIDED, MiniPlayerGestures.decide(6f, -6f, slop, canPull = true))
    }

    @Test
    fun sidewaysIsASwipeEitherWay() {
        assertEquals(Mode.SWIPE, MiniPlayerGestures.decide(-20f, 0f, slop, canPull = true))
        assertEquals(Mode.SWIPE, MiniPlayerGestures.decide(20f, 5f, slop, canPull = true))
    }

    @Test
    fun upSteeperThanAbout34DegreesIsAPull() {
        // tan(34 degrees) is about 1 / 1.5: up 10, sideways just under 15 is still a pull.
        assertEquals(Mode.PULL, MiniPlayerGestures.decide(14.9f, -10f, slop, canPull = true))
        assertEquals(Mode.SWIPE, MiniPlayerGestures.decide(15.1f, -10f, slop, canPull = true))
        assertEquals(Mode.PULL, MiniPlayerGestures.decide(0f, -12f, slop, canPull = true))
    }

    @Test
    fun withNoPlayerToPullAnUpwardDragIsLeftAlone() {
        assertEquals(Mode.IGNORED, MiniPlayerGestures.decide(0f, -30f, slop, canPull = false))
        // Still a swipe when it is mostly sideways.
        assertEquals(Mode.SWIPE, MiniPlayerGestures.decide(30f, -10f, slop, canPull = false))
    }

    @Test
    fun downwardIsNotTheBars() {
        assertEquals(Mode.IGNORED, MiniPlayerGestures.decide(3f, 20f, slop, canPull = true))
    }

    @Test
    fun aSwipeChangesTheSongOnlyPastTheThreshold() {
        val threshold = 72f * 3
        assertEquals(Swipe.NEXT, MiniPlayerGestures.swipe(-threshold, threshold))
        assertEquals(Swipe.PREVIOUS, MiniPlayerGestures.swipe(threshold + 1, threshold))
        assertEquals(Swipe.NONE, MiniPlayerGestures.swipe(threshold - 1, threshold))
        assertEquals(Swipe.NONE, MiniPlayerGestures.swipe(-(threshold - 1), threshold))
    }

    @Test
    fun theBarRisesAtHalfTheFingerThenLessAndLess() {
        val ease = 72f * 3
        assertEquals(0f, MiniPlayerGestures.pullLift(0f, ease), 0f)
        assertEquals(0f, MiniPlayerGestures.pullLift(-10f, ease), 0f)
        // At the start: half the finger.
        val small = MiniPlayerGestures.pullLift(1f, ease)
        assertEquals(0.5f, small, 0.01f)
        // Its rate is RATE / sqrt(1 + pulled / ease): a quarter of the finger at three eases.
        val at = 3 * ease
        val rate = (MiniPlayerGestures.pullLift(at + 0.5f, ease) - MiniPlayerGestures.pullLift(at - 0.5f, ease))
        assertEquals(0.5f / sqrt(4f), rate, 0.001f)
        // Always rising, never reaching a ceiling.
        var last = 0f
        for (p in 1..5000 step 50) {
            val lift = MiniPlayerGestures.pullLift(p.toFloat(), ease)
            assertTrue(lift > last)
            assertTrue(lift < p)
            last = lift
        }
    }
}
