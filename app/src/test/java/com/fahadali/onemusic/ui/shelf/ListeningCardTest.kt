package com.fahadali.onemusic.ui.shelf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.screens.Screens
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Your listening on the YouTube Music tab: its words can be read on its ground, by day and by night. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ListeningCardTest {

    private fun contrast(): Double {
        val context = ContextThemeWrapper(Screens.app(), R.style.Theme_OneMusic)
        val adapter = ShelfPageAdapter(object : PageListener {
            override fun onCard(card: ShelfCard, view: android.view.View) = Unit
        }, ShelfKit(), CardSizes.of(context, 1080))
        adapter.submitList(listOf(PageItem.Listening("You listened for 5 h 57 min this week.", listOf(0.5f, 1f, 0.2f), 1)))
        Screens.settle(200)
        val holder = adapter.createViewHolder(FrameLayout(context), adapter.getItemViewType(0))
        adapter.bindViewHolder(holder, 0)
        val picture = Bitmap.createBitmap(200, 80, Bitmap.Config.ARGB_8888)
        val page = if (context.resources.configuration.isNightModeActive) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        Canvas(picture).apply {
            drawColor(page)
            holder.itemView.background.setBounds(0, 0, 200, 80)
            holder.itemView.background.draw(this)
        }
        val words = holder.itemView.findViewById<TextView>(R.id.listening_line).currentTextColor
        return listOf(10, 40, 70).minOf { y -> ColorUtils.calculateContrast(ColorUtils.compositeColors(words, picture.getPixel(100, y)), ColorUtils.setAlphaComponent(picture.getPixel(100, y), 255)) }
    }

    @Test
    fun itsWordsCanBeReadByDay() {
        val seen = contrast()
        assertTrue("contrast $seen", seen >= 4.5)
    }

    @Test
    fun itsWordsCanBeReadByNight() {
        RuntimeEnvironment.setQualifiers("+night")
        val seen = contrast()
        assertTrue("contrast $seen", seen >= 4.5)
    }
}
