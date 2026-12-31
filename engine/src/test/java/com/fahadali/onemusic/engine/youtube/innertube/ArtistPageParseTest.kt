package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.youtube.Fixtures
import com.fahadali.onemusic.engine.youtube.model.SubscriptionState
import com.fahadali.onemusic.engine.youtube.pages.topRelease
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an online artist page reads (synthetic_artist.json): header, top songs, release shelves and their Show all. */
class ArtistPageParseTest {

    private val page = InnertubeParser.parseArtistPage(Fixtures.json("synthetic_artist.json"))

    @Test
    fun theHeaderNamesThePicturesAndCounts() {
        assertEquals("Synthetic Artist One", page.name)
        assertTrue(page.thumbnailUrl!!.contains("synthetic-artist-one"))
        assertEquals("1.1M subscribers", page.subscriberCountText)
        assertEquals("3.4M monthly audience", page.monthlyListenerCount)
        assertEquals(SubscriptionState("UC0000000000000000000001", subscribed = false), page.subscription)
        assertEquals("A made-up artist written for tests.", page.description)
    }

    @Test
    fun topSongsAreBilledToTheArtistAndLinkTheFullList() {
        assertEquals(listOf("Hit 1", "Hit 2", "Hit 3"), page.songs.map { it.title })
        assertTrue(page.songs.all { it.artist == "Synthetic Artist One" })
        assertEquals("VLPLsynthetic0099", page.moreSongsBrowseId)
    }

    @Test
    fun releaseShelvesKeepTheirShowAllTarget() {
        assertEquals(listOf("Albums", "Singles & EPs", "Fans might also like"), page.sections.map { it.title })
        assertEquals("MPADsynthetic0001", page.sections[0].moreBrowseId)
        assertEquals("MPREb_synthetic0004", page.sections.topRelease()?.browseId)
    }

    @Test
    fun mixAndShuffleButtonsAreWatchTargets() {
        assertEquals("RDEMsynthetic0001", page.radio?.playlistId)
        assertEquals("syn00000401", page.radio?.videoId)
        assertEquals("RDAOsynthetic0001", page.shuffle?.playlistId)
        assertEquals("wAEB8gECGAE=", page.shuffle?.params)
    }
}
