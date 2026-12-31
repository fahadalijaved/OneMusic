package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Now Playing's sheet between the mini player (0) and the full screen (1): the time it takes either way, the finger's release (a flick
 * decides by its direction, otherwise a quarter of the way), predictive back, a close caught on its way, and a restore.
 */
class PlayerSheetMotionTest {

    private val frame = 1f / 120f

    /** Runs 120 Hz frames until it rests; returns the seconds it took, and checks each frame moves the same way. */
    private fun PlayerSheetMotion.runToRest(): Float {
        var t = 0f
        var last = progress
        val up = target > progress
        while (advance(frame)) {
            t += frame
            assertTrue("never past an end: $progress", progress in 0f..1f)
            assertTrue("moves one way only (from $last to $progress)", if (up) progress >= last else progress <= last)
            last = progress
            if (t > 2f) error("still moving after 2 s at $progress")
        }
        return t + frame
    }

    @Test
    fun aTapOpensFromTheMiniPlayerIn350MsWithASoftStart() {
        val m = PlayerSheetMotion()
        assertTrue(m.collapsed)
        m.expand(animate = true)
        assertTrue(m.opening)
        assertTrue(m.moving)
        m.advance(frame)
        assertTrue("the first frame moves: ${m.progress}", m.progress > 0f)
        assertEquals(0.35f, PlayerSheetMotion().apply { expand(true) }.runToRest(), 0.01f)
        fun at(ms: Int) = PlayerSheetMotion().apply {
            expand(true)
            advance(ms / 1000f)
        }.progress
        assertTrue("soft at the start", at(70) < 0.05f)
        assertEquals(0.5f, at(175), 0.01f)
        assertEquals("nine tenths after about 245 ms", 0.9f, at(245), 0.04f)
        assertTrue("and at the end", at(280) > 0.95f)
    }

    @Test
    fun closingReversesIntoTheMiniPlayer() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        assertTrue(m.expanded)
        m.collapse(animate = true)
        assertTrue(m.closing)
        assertFalse(m.opening)
        assertEquals(0.35f, m.runToRest(), 0.01f)
        assertTrue(m.collapsed)
        assertEquals(0f, m.progress)
    }

    @Test
    fun aSecondCloseKeepsTheMotionItHas() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        m.collapse(true)
        repeat(20) { m.advance(frame) }
        val p = m.progress
        m.collapse(true)
        assertEquals(p, m.progress)
        assertTrue(m.closing)
        assertEquals("it does not start again", 0.35f - 20 * frame, m.runToRest(), 0.01f)
    }

    @Test
    fun aTapOnItsWayDownSendsItBackUpFromWhereItIs() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        m.collapse(true)
        repeat(25) { m.advance(frame) }
        val turn = m.progress
        assertTrue(turn < 0.9f)
        m.expand(true)
        assertTrue(m.opening)
        assertEquals("no jump", turn, m.progress, 0f)
        m.runToRest()
        assertTrue(m.expanded)
    }

    @Test
    fun withoutAnimationsItJumps() {
        val m = PlayerSheetMotion()
        m.expand(animate = false)
        assertTrue(m.expanded)
        assertFalse(m.moving)
        m.collapse(animate = false)
        assertTrue(m.collapsed)
    }

    @Test
    fun aRestoreIsOpenAtOnce() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        assertTrue(m.expanded)
        assertTrue(m.opening)
        assertFalse(m.advance(frame))
    }

    @Test
    fun theFingerTakesItAQuarterOfTheWayOrItGoesBack() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        m.hold(0.8f)
        assertEquals(0.8f, m.way)
        assertEquals(PlayerSheetMotion.Phase.HELD, m.phase)
        assertFalse("held, nothing moves", m.advance(frame))
        assertTrue(m.release(-100f))
        assertEquals("let go it does not jump", 0.8f, m.way, 0f)
        m.runToRest()
        assertTrue(m.expanded)

        m.hold(0.74f)
        assertFalse(m.release(100f))
        m.runToRest()
        assertTrue(m.collapsed)

        m.hold(0.25f)
        assertFalse(m.release(0f))
        m.runToRest()
        m.hold(0.26f)
        assertTrue(m.release(0f))
        m.runToRest()
        assertTrue(m.expanded)
    }

    @Test
    fun underTheFingerTheSheetSetsOffAfterItAndOvertakesIt() {
        val m = PlayerSheetMotion()
        m.hold(0.2f)
        assertTrue(m.progress < 0.2f)
        m.hold(0.5f)
        assertEquals(0.5f, m.progress, 0.001f)
        m.hold(0.8f)
        assertTrue(m.progress > 0.8f)
    }

    @Test
    fun caughtOnItsWayItGoesOnUnlessTheFingerTakesItBack() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        m.collapse(true)
        m.advance(0.175f)
        val at = m.way
        m.hold(at)
        assertFalse("still closing", m.release(0f))
        m.advance(0.01f)
        val caught = m.way
        m.hold(caught)
        m.hold(caught + 0.3f)
        assertTrue("taken back up", m.release(0f))
        m.runToRest()
        assertTrue(m.expanded)
        // Caught close to the end and pushed all the way there: it is where the finger put it.
        m.hold(0.1f)
        m.hold(0f)
        assertFalse(m.release(0f))
    }

    @Test
    fun aFlickDecidesByItsDirectionAndMovesItFaster() {
        val m = PlayerSheetMotion()
        m.snap(1f)
        m.hold(0.95f)
        assertFalse(m.release(-6_000f))
        assertTrue("sooner there", m.runToRest() < 0.31f)
        assertTrue(m.collapsed)
        m.hold(0.05f)
        assertTrue(m.release(20_000f))
        assertEquals(0.117f, m.runToRest(), 0.01f)
        assertTrue(m.expanded)
        assertEquals("no flick: the whole time", 350L, PlayerSheetMotion.moveMs(300f))
    }

    @Test
    fun whatIsDrawnCanBeAskedForBackwards() {
        for (p in listOf(0f, 0.12f, 0.5f, 0.88f, 1f)) assertEquals(p, PlayerSheetMotion.soft(PlayerSheetMotion.wayOf(p)), 1e-4f)
    }

    // What is drawn of it (PlayerSheetPose).

    @Test
    fun theMiniPlayersRowFadesAllTheWayAndThePageComesInOnTheLastPart() {
        assertEquals(1f, PlayerSheetPose.miniAlpha(0f), 0f)
        assertEquals(0.5f, PlayerSheetPose.miniAlpha(0.4f), 0.03f)
        assertTrue(PlayerSheetPose.miniAlpha(0.95f) > 0f)
        assertEquals(0f, PlayerSheetPose.miniAlpha(1f), 0f)
        assertEquals(0f, PlayerSheetPose.pageAlpha(0.6f), 1e-4f)
        assertEquals(0.5f, PlayerSheetPose.pageAlpha(0.8f), 1e-4f)
        assertEquals(1f, PlayerSheetPose.pageAlpha(1f), 0f)
        assertEquals(0.5f, PlayerSheetPose.backdropAlpha(0.5f), 0.01f)
    }

    @Test
    fun theCornersStayThePillsUntilTheLastFifth() {
        assertEquals(29f, PlayerSheetPose.radius(0f, 29f), 0f)
        assertEquals(29f, PlayerSheetPose.radius(0.8f, 29f), 0f)
        assertEquals(14.5f, PlayerSheetPose.radius(0.9f, 29f), 0.01f)
        assertEquals(0f, PlayerSheetPose.radius(1f, 29f), 0f)
    }
}
