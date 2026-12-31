package com.fahadali.onemusic.ui.player.motion

import android.graphics.Path
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.ui.player.motion.PlayPauseMorph.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The shapes between One UI's play triangle and pause bars: each side starts as half the triangle and ends as one bar. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PlayPauseMorphTest {

    private fun bounds(points: FloatArray): RectF {
        val r = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in points.indices step 2) r.union(points[i], points[i + 1])
        return r
    }

    @Test
    fun twoSidesOfEvenlySampledPoints() {
        val sides = PlayPauseMorph.contours
        assertEquals(2, sides.size)
        for (side in sides) {
            assertEquals(PlayPauseMorph.CHAIN_SAMPLES * 2, side.from.size)
            assertEquals(PlayPauseMorph.CHAIN_SAMPLES * 2, side.to.size)
        }
    }

    @Test
    fun theHalvesMeetOnTheCutAndTogetherAreTheTriangle() {
        val (left, right) = PlayPauseMorph.contours
        val l = bounds(left.from)
        val r = bounds(right.from)
        // The play glyph spans x 6.205 .. about 18.86 and y 4.2 .. 19.8 in its 24-unit box.
        assertEquals(6.205f, l.left, 0.05f)
        assertEquals(l.right, r.left, 0.01f)
        assertEquals(6.205f + (r.right - 6.205f) / 2, l.right, 0.05f)
        assertTrue(r.right in 18.5f..19.2f)
        // The ends of each half's chain are on the cut.
        assertEquals(l.right, left.from[0], 0.01f)
        assertEquals(l.right, left.from[left.from.size - 2], 0.01f)
        assertEquals(r.left, right.from[0], 0.01f)
    }

    @Test
    fun theBarsAreThePauseGlyph() {
        val (left, right) = PlayPauseMorph.contours
        val l = bounds(left.to)
        val r = bounds(right.to)
        assertEquals(6.2504f, l.left, 0.05f)
        assertEquals(9.7974f, l.right, 0.05f)
        assertEquals(14.2026f, r.left, 0.05f)
        assertEquals(17.7496f, r.right, 0.05f)
        assertEquals(4.541f, l.top, 0.05f)
        assertEquals(19.459f, l.bottom, 0.05f)
        // Each chain ends on its bar's inner edge, where the edge is straight.
        assertEquals(9.7974f, left.to[0], 0.05f)
        assertEquals(24f * PlayPauseMorph.FACE_BOTTOM, left.to[1], 0.01f)
        assertEquals(14.2026f, right.to[0], 0.05f)
        assertEquals(24f * PlayPauseMorph.FACE_TOP, right.to[1], 0.01f)
    }

    @Test
    fun halfWayIsBetweenTheTwo() {
        val path = Path()
        PlayPauseMorph.shapeAt(0.5f, path)
        val r = RectF()
        @Suppress("DEPRECATION")
        path.computeBounds(r, true)
        assertTrue(r.left in 6.2f..6.3f)
        assertTrue(r.width() > 5f && r.height() > 10f)
    }

    @Test
    fun outlinesAreReadClockwise() {
        val square = listOf(Point(0f, 0f), Point(1f, 0f), Point(1f, 1f), Point(0f, 1f))
        // Clockwise on screen (y grows downwards): kept as it is; the other way round: turned.
        assertEquals(square, PlayPauseMorph.clockwise(square))
        assertEquals(square, PlayPauseMorph.clockwise(square.reversed()))
    }

    @Test
    fun clippingAddsTheCrossings() {
        val square = listOf(Point(0f, 0f), Point(2f, 0f), Point(2f, 2f), Point(0f, 2f))
        val left = PlayPauseMorph.clipAtCut(square, 1f, keepLeft = true)
        assertEquals(listOf(Point(0f, 0f), Point(1f, 0f), Point(1f, 2f), Point(0f, 2f)), left)
        val right = PlayPauseMorph.clipAtCut(square, 1f, keepLeft = false)
        assertEquals(listOf(Point(1f, 0f), Point(2f, 0f), Point(2f, 2f), Point(1f, 2f)), right)
    }
}
