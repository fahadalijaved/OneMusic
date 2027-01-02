package com.fahadali.onemusic.ui.player.now

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.common.RunningLight
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The light a new song's cover comes in, and the one that runs round the mini player. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SongLightTest {

    private val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_OneMusic)
    private val art = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val box = FrameLayout(context).apply {
        addView(art, 400, 400)
        // Drawn onto a bitmap, a view that draws nothing itself leaves its overlay out.
        setWillNotDraw(false)
    }
    private val page = FrameLayout(context).apply {
        addView(box, FrameLayout.LayoutParams(400, 400).apply { leftMargin = 100; topMargin = 100 })
        measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        layout(0, 0, 600, 600)
    }
    private val light = SongLight(page, box, art)

    private fun cover(color: Int) = BitmapDrawable(context.resources, Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(color) })
    private fun picture() = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).also { page.draw(Canvas(it)) }

    @Test
    fun `it comes, is never more than a veil, and goes`() {
        assertEquals(0f, SongLight.strengthAt(0f), 0f)
        val all = (0..280).map { SongLight.strengthAt(it * 10f) }
        assertTrue(all.all { it in 0f..SongLight.STRONGEST })
        assertTrue("seen", all.max() > 0.35f)
        assertTrue("and gone without a jump", SongLight.strengthAt(SongLight.TOTAL_MS - 1f) < 0.01f)
    }

    @Test
    fun `the last cover is there first, and nothing is left behind`() {
        art.setImageDrawable(cover(Color.BLUE))
        light.colors = intArrayOf(Color.RED, Color.GREEN, Color.YELLOW)
        light.show(cover(Color.MAGENTA), swiped = false, Random(1))
        assertTrue(light.isRunning)
        System.getProperty("screens.out")?.let { out ->
            picture().compress(Bitmap.CompressFormat.PNG, 100, java.io.File(out, "light-start.png").outputStream())
        }
        assertEquals("the cover before, at the start", Color.MAGENTA, picture().getPixel(110, 480))
        assertEquals(SongLight.FROM_SCALE, art.scaleX, 0.01f)
        light.end()
        assertFalse(light.isRunning)
        assertEquals(1f, art.scaleX, 0f)
        assertEquals(Color.BLUE, picture().getPixel(110, 480))
        assertEquals(0, picture().getPixel(50, 300))
    }

    @Test
    fun `a cover brought in by hand is only lit`() {
        art.setImageDrawable(cover(Color.BLUE))
        light.show(null, swiped = true)
        assertEquals(1f, art.scaleX, 0f)
        assertEquals(Color.BLUE, picture().getPixel(110, 480))
        light.end()
    }

    @Test
    fun `without a cover there is no light`() {
        assertEquals(0, SongLight.colorsOf(Frost.neutral(Color.WHITE, false)).size)
    }

    @Test
    fun `the running light stays a fine line at the edge`() {
        val ring = RunningLight(3f)
        ring.resize(1080, 168)
        val b = Bitmap.createBitmap(1080, 168, Bitmap.Config.ARGB_8888)
        ring.draw(Canvas(b), 1f, 1f)
        val lit = (0 until 1080).flatMap { x -> (0 until 168).map { y -> x to y } }.filter { (x, y) -> Color.alpha(b.getPixel(x, y)) > 0 }
        assertTrue(lit.isNotEmpty())
        assertTrue("nothing deeper than 7 dp from the top and bottom edges", lit.filter { it.first in 100..980 }.all { it.second < 21 || it.second >= 147 })
        b.eraseColor(0)
        ring.draw(Canvas(b), 1f, 0f)
        assertEquals(0, b.getPixel(540, 1))
    }

    @Test
    fun `it leaves without a jump, and leaves nothing behind`() {
        art.setImageDrawable(cover(Color.BLUE))
        light.show(cover(Color.MAGENTA), swiped = false, Random(1))
        light.leave()
        assertTrue("still on its way", art.scaleX > 1f)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertFalse(light.isRunning)
        assertEquals(1f, art.scaleX, 0f)
        assertEquals(Color.BLUE, picture().getPixel(110, 480))
    }

    @Test
    fun `words on a light page glow bright and faint, or not at all`() {
        val page = NowPlayingPage.PageColors.EMPTY
        val deep = Color.rgb(20, 60, 140)
        assertEquals("the accent at half strength on a dark page", ColorUtils.setAlphaComponent(deep, 0x80), NowPlayingLyrics.glowOf(page.copy(accent = deep, dark = true)))
        val glow = NowPlayingLyrics.glowOf(page.copy(accent = deep))
        assertTrue("brighter", ArtworkTint.toHsl(glow)[2] > 0.5f)
        assertEquals(0x80, Color.alpha(glow))
        assertEquals("nothing without a colour", 0, NowPlayingLyrics.glowOf(page.copy(accent = Color.rgb(30, 30, 32))))
    }
}
