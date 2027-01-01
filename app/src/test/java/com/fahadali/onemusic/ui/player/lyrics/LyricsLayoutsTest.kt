package com.fahadali.onemusic.ui.player.lyrics

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.lyrics.LyricAlignment
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The lines' StaticLayouts are built on a worker thread, never the main one, and swapped in whole; a rebind reuses them; a new width
 * builds again while the old ones stay in use; a duet keeps the far lane clear and sets the end voice from the right.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LyricsLayoutsTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "lyrics-test-worker") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val layouts = LyricsLayouts(scope, executor.asCoroutineDispatcher())
    private val style = LyricsStyle.of(context.resources, synced = true, gutterPx = 60)
    private val lines = listOf(
        LyricLine(1_000L, "paper boats on a quiet canal", listOf(LyricWord(1_000L, 2_000L, "paper"), LyricWord(2_000L, 3_000L, "boats"))),
        LyricLine(4_000L, ""),
        LyricLine(9_000L, "the lamps come on one by one", background = LyricLine(9_500L, "(one by one)")),
    )

    @After
    fun tearDown() {
        scope.cancel()
        executor.shutdownNow()
    }

    /** Lets the worker finish what it was given, then the main thread take the result. */
    private fun finish() {
        executor.submit {}.get()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun wrappedSweepLeavesRoomForDescenders() {
        layouts.setLines(listOf(LyricLine(0L, "gyp gyp\ngyp gyp")))
        layouts.request(1080, style.copy(lineHeightPx = 1f))
        finish()
        val layout = requireNotNull(layouts.at(0)).main
        assertTrue(layout.lineCount >= 2)
        assertTrue(layout.getLineBottom(0) >= layout.getLineBaseline(0) + layout.paint.fontMetricsInt.descent)
        assertEquals(800, style.weight)
        assertEquals(700, LyricsStyle.of(context.resources, synced = true, gutterPx = 60, lighter = true).weight)
    }

    @Test
    fun theChosenSizeScalesEveryLine() {
        fun of(size: String) = LyricsStyle.of(context.resources, synced = true, gutterPx = 60, size = size)
        val small = of("small")
        val large = of("large")
        assertEquals("medium is as it always was", style, of("medium"))
        for (part in listOf(LyricsStyle::textSizePx, LyricsStyle::lineHeightPx, LyricsStyle::backingSizePx, LyricsStyle::subSizePx)) {
            assertTrue(part.get(small) < part.get(style) && part.get(style) < part.get(large))
        }
        assertEquals("the margins stay", style.gutterPx, small.gutterPx)
    }

    @Test
    fun layoutsAreBuiltOffTheMainThreadAndSwappedInWhole() {
        var ready = 0
        layouts.onReady = { ready++ }
        layouts.setLines(lines)
        layouts.request(1_080, style)
        assertFalse(layouts.ready)
        assertNull(layouts.at(0))
        finish()
        assertTrue(layouts.ready)
        assertEquals(1, ready)
        assertEquals("lyrics-test-worker", layouts.lastBuildThread?.name)
        assertNotSame(Looper.getMainLooper().thread, layouts.lastBuildThread)
        assertNotNull(layouts.at(0))
        assertNull("a break has no text", layouts.at(1))
        val withBacking = layouts.at(2)!!
        assertNotNull(withBacking.backing)
        assertEquals("one by one", withBacking.backing!!.text.toString())
        assertEquals(withBacking.mainTop + withBacking.main.height, withBacking.backingTop, 0f)
    }

    @Test
    fun aRebindReusesTheLayoutsAndAWidthChangeKeepsThemUntilTheNewOnesAreIn() {
        layouts.setLines(lines)
        layouts.request(1_080, style)
        finish()
        val first = layouts.at(0)!!.main
        val row = LyricLineView(context, LyricsFrame(context.resources))
        row.bind(0, layouts.at(0), 4_000L)
        row.bind(0, layouts.at(0), 4_000L)
        assertSame(first, row.lineLayout!!.main)
        layouts.request(1_080, style)
        assertEquals(1, layouts.builds)

        layouts.request(700, style)
        assertSame("still drawing the old ones", first, layouts.at(0)!!.main)
        assertFalse(layouts.current)
        finish()
        assertTrue(layouts.current)
        assertEquals(2, layouts.builds)
        assertNotSame(first, layouts.at(0)!!.main)
        assertTrue(layouts.at(0)!!.main.width <= 700 - 2 * 60)
    }

    @Test
    fun newLinesDropTheOldLayoutsAtOnce() {
        layouts.setLines(lines)
        layouts.request(1_080, style)
        finish()
        layouts.setLines(listOf(LyricLine(0L, "a new song")))
        // None yet, or the new one's already if the worker was that quick: never the old one's.
        assertTrue(layouts.at(0).let { it == null || it.main.text.toString() == "a new song" })
        finish()
        assertEquals("a new song", layouts.at(0)!!.main.text.toString())
    }

    @Test
    fun aDuetKeepsTheFarLaneClear() {
        val duet = listOf(
            LyricLine(0L, "first voice calls out"),
            LyricLine(2_000L, "second voice answers", alignment = LyricAlignment.End),
        )
        val built = LyricsLayouts.build(duet, 1_080, style)
        val lane = style.lanePx
        val start = built[0]!!
        val end = built[1]!!
        assertEquals(60f, start.textLeft, 0f)
        assertEquals((60 + lane).toFloat(), end.textLeft, 0f)
        assertEquals(1_080 - 120 - lane, start.main.width)
        assertFalse(start.alignRight)
        assertTrue(end.alignRight)
        assertEquals(end.textLeft + end.main.width, end.pivotX, 0f)
        // The end voice is set flush right.
        assertEquals(end.main.width.toFloat(), end.mainGeometry.rowRight[0], 1f)
    }
}
