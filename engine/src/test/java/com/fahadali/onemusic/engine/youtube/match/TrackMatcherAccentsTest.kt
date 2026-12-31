package com.fahadali.onemusic.engine.youtube.match

import com.fahadali.onemusic.engine.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackMatcherAccentsTest {
    private fun song(title: String, artist: String, duration: String? = null, id: String = "x") =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = duration)

    @Test
    fun aTurkishTitleMatchesItsUnaccentedUpload() {
        assertTrue(TrackMatcher.matches(song("Simarik", "Tarkan"), "Şımarık", "Tarkan"))
        assertTrue(TrackMatcher.matches(song("Şımarık", "Tarkan"), "Simarik", "Tarkan"))
    }

    @Test
    fun anAccentedArtistMatchesItsUnaccentedSpelling() {
        assertTrue(TrackMatcher.matches(song("Nilüfer", "Muslum Gurses"), "Nilüfer", "Müslüm Gürses"))
    }

    @Test
    fun aDifferentTitleStillDoesNotMatch() {
        assertFalse(TrackMatcher.matches(song("Kuzu Kuzu", "Tarkan"), "Şımarık", "Tarkan"))
    }

    @Test
    fun otherScriptsKeepTheirMarks() {
        // Hindi vowel signs are combining marks; they tell these two words apart.
        assertTrue(TrackMatcher.foldLatin("दिल") != TrackMatcher.foldLatin("दल"))
    }

    @Test
    fun aCjkTitlesAccentedRomanizationStillFilesTheUpload() {
        // The bracketed romanisation is compared with the other title's (folded) core.
        val cjk = TrackMatcher.parseTitle("東京 (Tōkyō)")
        val latin = TrackMatcher.parseTitle("Tōkyō")
        assertTrue(TrackMatcher.isTranslationMatch(cjk, latin))
        assertTrue(TrackMatcher.isTranslationMatch(latin, cjk))
    }

    @Test
    fun queriesDropThePackagingAndKeepTheTake() {
        val target = TrackMatcher.targetOf(song("Harbour Lights (Live) [Official Audio]", "Marlow Fen, Ada Mire"))
        assertEquals(listOf("harbour lights live marlow fen", "harbour lights live"), TrackMatcher.queries(target))
    }

    @Test
    fun bestTakesTheCreditedRowOfTheRightLengthAndRefusesOtherTakes() {
        val target = TrackMatcher.targetOf(song("Low Tide", "Marlow Fen", "3:40"))
        val rows = listOf(
            song("Low Tide (Remix)", "Marlow Fen", "3:41", id = "remix"),
            song("Low Tide", "Someone Else", "2:10", id = "cover"),
            song("Low Tide", "Marlow Fen", "3:39", id = "right"),
            song("Low Tide", "Marlow Fen", "9:59", id = "loop"),
        )
        assertEquals("right", TrackMatcher.best(rows, target)?.videoId)
        assertNull(TrackMatcher.best(rows.filter { it.videoId != "right" }, target))
    }
}
