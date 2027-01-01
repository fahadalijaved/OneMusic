package com.fahadali.onemusic.engine.spotify

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SpotifyImportTest {
    private val key = "AbCdEFghiJKlmno0123456"
    private val url = "https://open.spotify.com/playlist/$key"
    private val track = """{"title":"Light Test","subtitle":"Band Zero","duration":187000}"""

    @Test fun acceptsOnlySpotifyPlaylistsAndDropsTracking() {
        assertEquals(url, SpotifyLinks.extract("A list ($url?si=sample)."))
        assertEquals(url, SpotifyLinks.extract("spotify:playlist:$key"))
        assertEquals(url, SpotifyLinks.extract("https://open.spotify.com/intl-en/playlist/$key/"))
        assertEquals("https://spotify.link/ABC", SpotifyLinks.extract("https://spotify.link/ABC?si=abc"))
        assertNull(SpotifyLinks.extract("https://open.spotify.com.invalid/playlist/$key"))
        assertNull(SpotifyLinks.extract("https://other.example/?url=$url"))
        assertNull(SpotifyLinks.extract("https://open.spotify.com/track/$key"))
        assertNull(SpotifyLinks.extract("http://open.spotify.com/playlist/$key"))
        assertNull(SpotifyLinks.extract("https://alice@open.spotify.com/playlist/$key"))
    }

    private fun parse(rows: String) = SpotifyEmbed.parse(key,
        """<script type="application/json" id="__NEXT_DATA__">
        {"props":{"pageProps":{"state":{"data":{"entity":{"name":"Demo","trackList":[$rows]}}}}}}
        </script>""")

    @Test fun readsMetadataAndReportsPartialLists() {
        val list = parse("""$track,{"name":"Other","artists":[{"name":"Artist"}]},null,{"title":"No artist"}""")
        assertEquals(2, list.skipped)
        assertEquals(187, list.tracks.first().durationSec)
        assertEquals("Artist", list.tracks.last().artist)
        assertFalse(list.possiblyPartial)
        assertTrue(parse(List(100) { track }.joinToString()).possiblyPartial)
        assertTrue(runCatching { parse("null") }.isFailure)
        assertTrue(runCatching { SpotifyEmbed.parse(key, "<html>Sign in</html>") }.isFailure)
    }

    @Test fun ambiguousMatchesAreReviewedAndRepeatedSongsAreSearchedOnce() = runBlocking {
        val list = parse("$track,$track")
        val wrong = Song("other", "Different song", "Unrelated", null)
        val right = Song("right", "Light Test", "Band Zero", null, "3:07")
        var queries = 0
        val plan = SpotifyImport.preview(list, null, { queries++; listOf(wrong) }) { _, _ -> }
        assertEquals(TrackMatcher.queries(list.tracks.first()).size, queries)
        assertEquals(1, plan.skipped)
        assertTrue(plan.additions.isEmpty())
        assertEquals(listOf(wrong), plan.choose(0, wrong).additions)
        val exact = SpotifyImport.preview(list, null, { listOf(wrong, right) }) { _, _ -> }
        assertEquals(listOf(right), exact.additions)
        assertTrue(exact.choose(0, null).additions.isEmpty())
    }
}
