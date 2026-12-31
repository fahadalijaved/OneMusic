package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedLinkTest {

    private fun page(text: String) = (SharedLink.of(text) as? SharedLink.Page)?.target?.let { it.kind to it.browseId }

    @Test
    fun `a playlist, an album and an artist open their page`() {
        assertEquals(BrowseType.PLAYLIST to "VLPLabc_123", page("https://music.youtube.com/playlist?list=PLabc_123&si=x9"))
        assertEquals(BrowseType.PLAYLIST to "VLPLabc_123", page("https://www.youtube.com/playlist?si=x9&list=PLabc_123"))
        assertEquals(BrowseType.PLAYLIST to "VLRDCLAK5uy_k", page("https://music.youtube.com/playlist?list=RDCLAK5uy_k"))
        assertEquals(BrowseType.ALBUM to "VLOLAK5uy_m", page("music.youtube.com/playlist?list=OLAK5uy_m"))
        assertEquals(BrowseType.ALBUM to "MPREb_x1", page("https://music.youtube.com/browse/MPREb_x1"))
        assertEquals(BrowseType.ARTIST to "UCabc", page("https://music.youtube.com/channel/UCabc?si=1"))
    }

    @Test
    fun `a song is a song, also out of a playlist`() {
        val song = SharedLink.Song("dQw4w9WgXcQ")
        for (link in listOf(
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=abc", "https://youtu.be/dQw4w9WgXcQ?t=3", "https://m.youtube.com/watch?list=PLabc&v=dQw4w9WgXcQ",
            "https://youtube.com/shorts/dQw4w9WgXcQ", "HTTPS://YOUTU.BE/dQw4w9WgXcQ",
        )) assertEquals(link, song, SharedLink.of(link))
    }

    @Test
    fun `it is found among other words`() {
        assertEquals(BrowseType.PLAYLIST to "VLPLabc", page("Evening drive\n(https://music.youtube.com/playlist?list=PLabc). Enjoy!"))
        assertEquals(SharedLink.Song("dQw4w9WgXcQ"), SharedLink.of("see https://example.org/a and https://youtu.be/dQw4w9WgXcQ, now"))
    }

    @Test
    fun `what the app has no page for is told from no link at all`() {
        for (text in listOf(
            "https://music.youtube.com/", "https://music.youtube.com/search?q=a", "https://www.youtube.com/@someone", "https://youtu.be/short",
            "https://music.youtube.com/playlist?list=RDAMVMdQw4w9WgXcQ", "https://music.youtube.com/playlist?list=../../x", "https://music.youtube.com/browse/FEmusic_home",
            "https://music.youtube.com/browse/MPSPPLabc",
        )) assertEquals(text, SharedLink.Other, SharedLink.of(text))
        for (text in listOf(
            "", "just words", "https://example.org/watch?v=dQw4w9WgXcQ", "https://notyoutube.com/watch?v=dQw4w9WgXcQ", "https://youtube.com.example.org/watch?v=dQw4w9WgXcQ",
        )) assertNull(text, SharedLink.of(text))
        assertEquals("the one that opens", SharedLink.Song("dQw4w9WgXcQ"), SharedLink.of("https://www.youtube.com/@someone https://youtu.be/dQw4w9WgXcQ"))
    }
}
