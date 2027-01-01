package com.fahadali.onemusic.playback

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.core.graphics.ColorUtils
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.ReadableCover
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadableCoverTest {

    private val covers = HashMap<Uri, ListenableFuture<Bitmap>>()
    private val loader = ReadableCover(object : BitmapLoader {
        override fun supportsMimeType(mimeType: String) = true
        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = error("not asked")
        override fun loadBitmap(uri: Uri) = covers.getOrPut(uri) { Futures.immediateFuture(white(544, 544)) }
    })

    private fun white(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }

    private fun song(name: String, line: String? = null, cover: String? = "https://covers/$name") =
        MediaMetadata.Builder().setTitle(name).setDisplayTitle(line).setArtworkUri(cover?.let(Uri::parse)).build()

    private fun cover(of: MediaMetadata): Bitmap = loader.loadBitmapFromMetadata(of)!!.get()

    @Test
    fun withoutLyricsTheCoverIsLeftAlone() {
        assertSame(covers.getOrPut(Uri.parse("https://covers/One")) { Futures.immediateFuture(white(544, 544)) }.get(), cover(song("One")))
        assertNull(loader.loadBitmapFromMetadata(song("Bare", "a line", cover = null)))
    }

    @Test
    fun aLineInWhiteCanBeReadEvenOnAWhiteCover() {
        val shown = cover(song("One", "what is sung"))
        // Where One UI writes the line and the artist.
        for (y in (0.75f * 544).toInt() until 544) {
            val contrast = ColorUtils.calculateContrast(Color.WHITE, shown.getPixel(272, y))
            assertTrue("$contrast : 1 at $y", contrast >= 4.5)
        }
        assertEquals("its upper part is as it was", Color.WHITE, shown.getPixel(272, 200))
    }

    @Test
    fun itStaysSoForTheSongAndNoLonger() {
        val first = cover(song("One", "what is sung"))
        assertSame("the next line", first, cover(song("One", "and then")))
        assertSame("a pause in the singing", first, cover(song("One")))
        assertSame("the next song, before it is sung", covers[Uri.parse("https://covers/Two")]?.get() ?: cover(song("Two")), cover(song("Two")))
        assertNotSame(first, cover(song("Two", "other words")))
    }

    @Test
    fun aTallOrWidePictureIsDarkWhereItIsCutOff() {
        // One UI shows the square in its middle.
        val tall = ReadableCover.shade(white(300, 500))
        assertTrue(ColorUtils.calculateContrast(Color.WHITE, tall.getPixel(150, 100 + 225 + 5)) >= 4.5)
        val wide = ReadableCover.shade(white(500, 300))
        assertEquals(Color.WHITE, wide.getPixel(10, 100))
        assertTrue(ColorUtils.calculateContrast(Color.WHITE, wide.getPixel(490, 230)) >= 4.5)
    }
}
