package com.fahadali.onemusic.ui.player.lyrics

import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** An instrumental break's row: it swells open as the break starts, its dots fill across it, and it closes as the singing comes back. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class GapDotsTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val frame = LyricsFrame(context.resources).apply {
        focus = LyricFocus(listOf(LyricLine(0L, "before"), LyricLine(10_000L, ""), LyricLine(20_000L, "after")))
    }
    private val gap = GapDotsView(context, frame, gutterPx = 0).apply { bind(1, 10_000L, 20_000L) }

    private fun heightAt(positionMs: Long): Int {
        frame.positionMs = positionMs
        gap.onFrame()
        gap.measure(View.MeasureSpec.makeMeasureSpec(1_000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        return gap.measuredHeight
    }

    @Test
    fun theRowStandsOnlyWhileTheBreakPlays() {
        val full = Math.round(56f * context.resources.displayMetrics.density)
        assertEquals(0, heightAt(9_000L))
        val opening = heightAt(10_150L)
        assertTrue("opening: $opening", opening in 1 until full)
        assertEquals(full, heightAt(12_000L))
        val closing = heightAt(20_150L)
        assertTrue("closing: $closing", closing in 1 until full)
        assertEquals(0, heightAt(21_000L))
    }

    @Test
    fun theDotsFillAcrossTheBreak() {
        frame.positionMs = 9_000L
        assertEquals(0f, gap.fill(), 0f)
        frame.positionMs = 15_000L
        assertEquals(0.5f, gap.fill(), 0.0001f)
        frame.positionMs = 25_000L
        assertEquals(1f, gap.fill(), 0f)
    }

    @Test
    fun reduceMotionOpensAndClosesAtOnce() {
        frame.reduceMotion = true
        frame.positionMs = 10_010L
        assertEquals(1f, gap.swell(), 0f)
        frame.positionMs = 20_010L
        assertEquals(0f, gap.swell(), 0f)
    }

    @Test
    fun plainTextHasNoBreakRows() {
        frame.synced = false
        frame.positionMs = 12_000L
        assertEquals(0f, gap.swell(), 0f)
    }
}
