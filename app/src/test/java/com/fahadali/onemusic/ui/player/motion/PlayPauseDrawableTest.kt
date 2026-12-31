package com.fahadali.onemusic.ui.player.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Looper
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The player's glyphs that change: play and pause turn into each other or are swapped, shuffle and repeat redraw themselves. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "xxhdpi")
class PlayPauseDrawableTest {

    private val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_OneMusic)

    /** How much of its box [drawable] fills, and with what: the pixels as one number to compare. */
    private fun picture(drawable: Drawable): Pair<Int, Int> {
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        val pixels = IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
        return pixels.count { (it ushr 24) > 128 } to pixels.contentHashCode()
    }

    @Test
    fun withoutAnimationItIsSwapped() {
        val glyph = PlayPauseDrawable(context)
        val play = picture(glyph)
        glyph.setPlaying(true, animate = false)
        assertTrue(glyph.playing)
        assertFalse(glyph.turning)
        assertNotEquals(play, picture(glyph))
    }

    @Test
    fun withItTheShapeTurnsInAFifthOfASecond() {
        val glyph = PlayPauseDrawable(context)
        glyph.setPlaying(true, animate = true)
        assertTrue(glyph.turning)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(PlayPauseDrawable.TURN_MS + 50))
        assertFalse(glyph.turning)
        val turned = picture(glyph)
        glyph.setPlaying(false, animate = false)
        glyph.setPlaying(true, animate = false)
        assertEquals("at rest it is the pack's own", picture(glyph), turned)
    }

    @Test
    fun shuffleIsStruckThroughWhileItIsOff() {
        val glyph = ShuffleGlyph(context)
        val off = picture(glyph)
        glyph.show(true, animate = false)
        val on = picture(glyph)
        assertNotEquals(off, on)
        glyph.show(false, animate = false)
        assertEquals(off, picture(glyph))
    }

    @Test
    fun repeatHasADrawingForEachState() {
        val glyph = RepeatGlyph(context)
        val drawn = RepeatGlyph.Mode.entries.associateWith {
            glyph.show(it, animate = false)
            picture(glyph).also { (filled, _) -> assertTrue("$it is drawn", filled > 300) }
        }
        assertEquals(3, drawn.values.toSet().size)
        // The loop half way round is the same loop: it ends where it began.
        glyph.show(RepeatGlyph.Mode.ALL, animate = false)
        assertEquals(drawn[RepeatGlyph.Mode.ALL], picture(glyph))
    }
}
