package com.fahadali.onemusic.update

import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ReleaseNotesTest {

    private fun read(text: String) = ReleaseNotes.read(text, 10) as Spanned

    @Test
    fun `GitHub's marks become what they stand for`() {
        val notes = read("## New\r\n\r\n\r\n- **Smart** playlists\r\n* See [the page](https://example.org)\r\n<!-- not this -->\r\nRun `it`.")
        assertEquals("New\n\n•  Smart playlists\n•  See the page\n\nRun it.", notes.toString())
        val bold = notes.getSpans(0, notes.length, StyleSpan::class.java).map { notes.substring(notes.getSpanStart(it), notes.getSpanEnd(it)) }
        assertEquals(setOf("New", "Smart"), bold.toSet())
        assertEquals(2, notes.getSpans(0, notes.length, LeadingMarginSpan::class.java).size)
    }

    @Test
    fun `what stands under a rule is GitHub's own`() {
        assertEquals("Faster start.", read("Faster start.\n\n---\nSHA-256: 00").toString())
        assertEquals("", read("").toString())
        assertEquals("2 * 3 * 4", read("2 * 3 * 4").toString())
    }

    @Test
    fun `the release's own name is not said twice`() {
        assertEquals("The first one.\n\nIn it\n•  Songs", read("# OneMusic 1.0.0 beta\n\nThe first one.\n\n# In it\n- Songs").toString())
    }
}
