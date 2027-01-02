package com.fahadali.onemusic.widget

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/** A music widget's cover slides when the song changes: which way, once, and not again when the widget is drawn again. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverSlideTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val size = MusicWidgets.Size(170, 180)
    private val a = NowPlaying("a", "A", "One", "file:a")
    private val b = NowPlaying("b", "B", "Two", "file:b")

    private fun line(s: NowPlaying) = NowPlaying.Line(s.title, s.artist, s.artworkUrl)

    @Test
    fun theNextSongTurnsOneWayAndTheOneBeforeTheOther() {
        val turns = CoverTurns()
        assertNull("nothing was drawn before", turns.to(a.copy(upNext = listOf(line(b))), animated = true))
        assertEquals("file:a", turns.standing(b))
        val on = turns.to(b, animated = true)!!
        assertFalse(on.back)
        assertEquals("file:a", on.from)
        assertEquals("the same song again is the same turn", on, turns.to(b.copy(positionMs = 5_000, liked = true), animated = true))
        assertNull(turns.standing(b))
        assertTrue(turns.settled(on))
        assertNull(turns.to(b, animated = true))
        val back = turns.to(a.copy(upNext = listOf(line(b))), animated = true)!!
        assertTrue(back.back)
        assertTrue(back.number != on.number)
        assertFalse("an older one settles nothing", turns.settled(on))
    }

    @Test
    fun nothingTurnsWithoutAnimationsOrWithNothingPlaying() {
        val turns = CoverTurns()
        turns.to(a, animated = true)
        assertNull(turns.to(b, animated = false))
        assertNull(turns.to(NowPlaying.EMPTY, animated = true))
        assertNull(turns.standing(a))
        assertNull(turns.to(a, animated = true))
    }

    private fun flat(color: Int, full: Boolean): WidgetArt.Art {
        val box = MusicWidgets.coverPx(app, size, full = full)
        return WidgetSamples.art(box, Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) })
    }

    private fun views(full: Boolean, slide: MusicWidgets.Slide?) =
        MusicWidgets.build(app, WidgetSamples.playing, WidgetLook(fullCover = full), size, flat(Color.BLUE, full), slide = slide)

    private fun ViewGroup.lay() {
        val d = resources.displayMetrics.density
        measure(View.MeasureSpec.makeMeasureSpec((size.widthDp * d).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((size.heightDp * d).toInt(), View.MeasureSpec.EXACTLY))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun View.drawn(): Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

    @Test
    fun drawnAgainItGoesOnAndOnceSettledItIsPlain() {
        for (full in listOf(false, true)) {
            val host = FrameLayout(app)
            val old = flat(Color.RED, full).bitmap
            val view = views(full, null).apply(app, host).also(host::addView)
            val slot = view.findViewById<ViewGroup>(R.id.widget_cover_slide)
            val cover = view.findViewById<ImageView>(R.id.widget_cover)
            assertEquals(0, slot.childCount)
            views(full, MusicWidgets.Slide(1, back = false, old)).reapply(app, view)
            assertEquals(View.VISIBLE, slot.visibility)
            assertEquals(View.INVISIBLE, cover.visibility)
            val first = slot.getChildAt(0)
            views(full, MusicWidgets.Slide(1, back = false, old)).reapply(app, view)
            assertSame("the same slide", first, slot.getChildAt(0))
            assertEquals(1, slot.childCount)
            views(full, MusicWidgets.Slide(2, back = true, old)).reapply(app, view)
            assertEquals(1, slot.childCount)
            assertNotSame(first, slot.getChildAt(0))
            views(full, null).reapply(app, view)
            assertEquals(0, slot.childCount)
            assertEquals(View.GONE, slot.visibility)
            assertEquals(View.VISIBLE, cover.visibility)
        }
    }

    /** A full cover of One UI Home's 2x2 while [from] gives way to [to]: as it starts, twice on its way, late, and done. */
    private fun frames(back: Boolean, from: Bitmap, to: Bitmap): List<Bitmap> {
        val size = size.copy(oneUi = 1)
        val box = MusicWidgets.coverPx(app, size, full = true)
        fun views(slide: MusicWidgets.Slide?) =
            MusicWidgets.build(app, WidgetSamples.playing, WidgetLook(fullCover = true), size, WidgetSamples.art(box, to), slide = slide)
        // In a window: only there do views know what time it is.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val host = FrameLayout(activity).also(activity::setContentView)
        val view = views(null).apply(app, host).also(host::addView)
        host.lay()
        host.drawn()
        views(MusicWidgets.Slide(3, back, WidgetSamples.art(box, from).bitmap)).reapply(app, view)
        host.lay()
        return listOf(0L, 60L, 30L, 60L, 300L, 300L).map { step ->
            ShadowSystemClock.advanceBy(Duration.ofMillis(step))
            // What the window does before each frame.
            ReflectionHelpers.setField(ReflectionHelpers.getField<Any>(host, "mAttachInfo"), "mDrawingTime", SystemClock.uptimeMillis())
            host.drawn()
        }
    }

    private fun flat(color: Int) = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    /** Red giving way to blue: what is at the widget's left and right while it happens. */
    @Test
    fun theNewCoverComesFromItsSide() {
        for (back in listOf(false, true)) {
            val frames = frames(back, flat(Color.RED), flat(Color.BLUE))
            fun at(frame: Int, share: Float) = frames[frame].run { getPixel((width * share).toInt(), height / 4) }
            fun blue(c: Int) = Color.blue(c) > 200 && Color.red(c) < 60
            fun red(c: Int) = Color.red(c) > 200 && Color.blue(c) < 60
            val (comes, leaves) = if (back) 0.04f to 0.96f else 0.96f to 0.04f
            assertTrue("back $back: it begins with the one before", red(at(0, 0.5f)))
            assertTrue("back $back: the new one is at its side", (1..3).any { blue(at(it, comes)) && red(at(it, leaves)) })
            assertTrue("back $back: and ends in its place", blue(at(5, 0.01f)) && blue(at(5, 0.5f)) && blue(at(5, 0.99f)))
            val out = System.getProperty("screens.out") ?: continue
            val one = WidgetSamples.cover()
            val other = Bitmap.createBitmap(one.width, one.height, Bitmap.Config.ARGB_8888)
            val turned = ColorMatrix(floatArrayOf(0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
            Canvas(other).drawBitmap(one, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(turned) })
            val shown = frames(back, one, other).filterIndexed { i, _ -> i != 1 }
            val strip = Bitmap.createBitmap(shown.sumOf { it.width + 20 }, shown[0].height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(strip).apply { drawColor(Color.DKGRAY) }
            shown.forEachIndexed { i, f -> canvas.drawBitmap(f, i * (f.width + 20f), 0f, null) }
            File(out, "widget-slide-${if (back) "back" else "next"}.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
