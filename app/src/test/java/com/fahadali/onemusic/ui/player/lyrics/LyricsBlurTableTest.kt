package com.fahadali.onemusic.ui.player.lyrics

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The blurs are made once per 0.5 px step and kept; a line's blur changes only when its step does; nothing is made at steady state. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LyricsBlurTableTest {

    @Test
    fun aRadiusIsKeptToItsHalfPixelStep() {
        val table = LyricsBlurTable { r -> r }
        assertEquals(0, table.stepOf(0f))
        assertEquals(0, table.stepOf(0.49f))
        assertEquals(1, table.stepOf(0.5f))
        assertEquals(1, table.stepOf(0.74f))
        assertEquals(2, table.stepOf(0.76f))
        assertEquals(17, table.stepOf(8.4f))
    }

    @Test
    fun eachStepIsMadeOnce() {
        val table = LyricsBlurTable { r -> Any().also { assertEquals(0f, r % 0.5f, 0f) } }
        val first = table.effect(5)
        assertSame(first, table.effect(5))
        table.effect(40)
        assertEquals(2, table.made)
        repeat(1_000) { table.effect(5); table.effect(40) }
        assertEquals(2, table.made)
    }

    @Test
    fun aRowSetsItsBlurOnlyWhenTheStepChangesAndMakesNothingOnceSettled() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val frame = LyricsFrame(context.resources)
        frame.blurOn = true
        frame.focus = LyricFocus(List(8) { LyricLine(it * 4_000L, "line $it") })
        frame.positionMs = 1_000L
        frame.latest = 0
        frame.scrollLine = 0
        val row = LyricLineView(context, frame)
        row.bind(4, null, Long.MAX_VALUE)
        val table = frame.blurs!!
        val target = table.stepOf(frame.blurOf(4))
        assertEquals(target, row.blurStepNow)
        // A hand-over to a line next to it: the blur runs down through its steps once.
        frame.scrollLine = 3
        frame.latest = 3
        frame.positionMs = 12_500L
        row.aim(animate = true)
        for (i in 0..60) row.settle(i / 60f)
        val made = table.made
        // Settled: frame after frame, nothing is made and the effect is not set again.
        repeat(200) { row.settle(1f) }
        assertEquals(made, table.made)
        assertEquals(table.stepOf(frame.blurOf(4)), row.blurStepNow)
        // Browsing clears it.
        frame.browsing = true
        row.aim(animate = false)
        assertEquals(0, row.blurStepNow)
    }
}
