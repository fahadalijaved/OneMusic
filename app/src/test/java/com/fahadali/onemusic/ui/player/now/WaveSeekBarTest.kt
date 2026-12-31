package com.fahadali.onemusic.ui.player.now

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The seek bar as drawn: a straight bar with its handle where the song is, waves only over the part played and only while it plays. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "xhdpi")
class WaveSeekBarTest {

    private val accent = 0xFFEA4147.toInt()

    private fun draw(progress: Int, standing: Float): Bitmap {
        val bar = WaveSeekBar(ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_OneMusic))
        bar.max = 1000
        bar.progress = progress
        bar.setPadding(0, 0, 0, 0)
        bar.setColors(accent, Color.WHITE)
        WaveSeekBar::class.java.getDeclaredField("standing").also { it.isAccessible = true }.set(bar, standing)
        bar.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY))
        bar.layout(0, 0, WIDTH, HEIGHT)
        return Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).also { bar.draw(Canvas(it)) }
    }

    /** How far up from the bar's middle anything is drawn at [x], in pixels. */
    private fun Bitmap.top(x: Int): Int = (0 until HEIGHT / 2).firstOrNull { Color.alpha(getPixel(x, it)) > 40 }?.let { HEIGHT / 2 - it } ?: 0

    @Test
    fun pausedItIsAStraightBar() {
        val b = draw(progress = 500, standing = 0f)
        for (x in 20..WIDTH / 2 - 60 step 20) assertEquals("at $x", LINE, b.top(x))
        assertEquals("the part played", accent, b.getPixel(100, HEIGHT / 2))
    }

    @Test
    fun playingTheWavesStandOnThePartPlayedAndAreFlatAtItsStart() {
        val b = draw(progress = 500, standing = 1f)
        val high = (20..WIDTH / 2 - 60).maxOf { b.top(it) }
        assertTrue("$high px", high in 3 * LINE..HEIGHT / 2)
        assertTrue("flat at the start", b.top(6) <= LINE + 2)
        for (x in WIDTH / 2 + 60 until WIDTH - 20 step 20) assertEquals("nothing on the rest", LINE, b.top(x))
    }

    @Test
    fun theHandleIsWholeAtBothEnds() {
        for ((progress, x) in listOf(0 to HANDLE, 1000 to WIDTH - HANDLE)) {
            val b = draw(progress, standing = 1f)
            assertEquals("the ring at $progress", Color.WHITE, b.getPixel(x, HEIGHT / 2 - 14))
        }
    }

    private companion object {
        // 2 px per dp.
        const val WIDTH = 800
        const val HEIGHT = 80
        const val LINE = 5
        const val HANDLE = 14
    }
}
