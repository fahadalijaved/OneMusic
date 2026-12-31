package com.fahadali.onemusic.ui.player.now

import org.junit.Assert.assertEquals
import org.junit.Test

/** The volume bar's smooth position against the media stream's few steps. */
class VolumeStepsTest {

    @Test
    fun theEndsAreTheEndSteps() {
        assertEquals(0, VolumeSteps.stepAt(0f, 0, 15))
        assertEquals(15, VolumeSteps.stepAt(1f, 0, 15))
        assertEquals(1, VolumeSteps.stepAt(0f, 1, 25))
        assertEquals(25, VolumeSteps.stepAt(1f, 1, 25))
    }

    @Test
    fun aStepChangesHalfWayBetweenTwoStepsPlaces() {
        // 15 steps: each 1/15 of the bar; 3 sits at 0.2, 4 at 0.2667.
        assertEquals(3, VolumeSteps.stepAt(0.2f, 0, 15))
        assertEquals(3, VolumeSteps.stepAt(0.23f, 0, 15))
        assertEquals(4, VolumeSteps.stepAt(0.24f, 0, 15))
        assertEquals(8, VolumeSteps.stepAt(0.5f, 0, 15))
    }

    @Test
    fun outsideTheBarIsClampedAndAnEmptyRangeIsItsMinimum() {
        assertEquals(0, VolumeSteps.stepAt(-0.3f, 0, 15))
        assertEquals(15, VolumeSteps.stepAt(1.7f, 0, 15))
        assertEquals(5, VolumeSteps.stepAt(0.5f, 5, 5))
        assertEquals(0f, VolumeSteps.fractionOf(5, 5, 5))
    }

    @Test
    fun everyStepComesBackFromItsOwnPlace() {
        for (max in listOf(15, 20, 25)) {
            for (step in 0..max) assertEquals(step, VolumeSteps.stepAt(VolumeSteps.fractionOf(step, 0, max), 0, max))
        }
        assertEquals(0.4f, VolumeSteps.fractionOf(6, 0, 15), 1e-6f)
        assertEquals(1f, VolumeSteps.fractionOf(30, 0, 15))
    }

    @Test
    fun talkBackHearsAPercentage() {
        assertEquals(40, VolumeSteps.percent(6, 0, 15))
        assertEquals(0, VolumeSteps.percent(0, 0, 15))
        assertEquals(100, VolumeSteps.percent(25, 0, 25))
    }
}
