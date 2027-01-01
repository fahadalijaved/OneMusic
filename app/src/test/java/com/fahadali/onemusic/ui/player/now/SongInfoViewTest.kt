package com.fahadali.onemusic.ui.player.now

import android.graphics.Typeface
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The title and artist under the cover: centred, there at once with another song, and links where the song has pages. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SongInfoViewTest {

    private fun view(): SongInfoView {
        val view = SongInfoView(ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_OneMusic))
        view.show(InfoSong("a", "Alpha", "One"))
        view.layIt()
        return view
    }

    private fun View.layIt() {
        measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private val SongInfoView.title get() = findViewById<TextView>(R.id.info_title)
    private val SongInfoView.artist get() = findViewById<TextView>(R.id.info_artist)

    @Test
    fun theWordsStandInTheMiddleInOneColour() {
        val v = view()
        for (line in listOf(v.title, v.artist)) assertEquals(500f, (line.left + line.right) / 2f, 1f)
        v.setColor(0xFFFAFAFF.toInt())
        assertEquals(v.title.currentTextColor, v.artist.currentTextColor)
    }

    @Test
    fun theDefaultSongTitleAndArtistAreNotBold() {
        val v = view()
        assertTrue((v.title.typeface ?: Typeface.DEFAULT).weight < 700)
        assertTrue((v.artist.typeface ?: Typeface.DEFAULT).weight < 700)
    }

    @Test
    fun anotherSongIsThereAtOnce() {
        val v = view()
        v.show(InfoSong("b", "Bravo", "Two"))
        assertEquals("Bravo", v.title.text.toString())
        assertEquals("Two", v.artist.text.toString())
        assertEquals("b", v.song?.key)
        v.show(null)
        assertEquals("", v.title.text.toString())
    }

    @Test
    fun aLineIsALinkOnlyWhereItLeadsSomewhere() {
        val v = view()
        var opened = 0
        v.setLinks(title = null, artist = { opened++ })
        assertFalse(v.title.isClickable)
        assertTrue(v.artist.performClick())
        assertEquals(1, opened)
        v.setLinks(title = null, artist = null)
        assertFalse(v.artist.isClickable)
    }
}
