package com.fahadali.onemusic.engine.youtube.innertube

import com.fahadali.onemusic.engine.youtube.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Moods & genres reads (synthetic_moods.json): sections of buttons, each with its exact browse request. */
class MoodsParseTest {

    private val sections = InnertubeParser.parseMoodAndGenres(Fixtures.json("synthetic_moods.json"))

    @Test
    fun thePersonalShortcutsAreDroppedAndTheRestKept() {
        assertEquals(listOf("Moods & moments", "Genres"), sections.map { it.title })
        assertEquals(listOf("Chill", "Focus", "Workout"), sections[0].items.map { it.title })
    }

    @Test
    fun eachButtonKeepsItsParamsAndColour() {
        val chill = sections[0].items[0]
        assertEquals("FEmusic_moods_and_genres_category", chill.browseId)
        assertEquals("ggMPOg1uXzVuTFpsynthetic01", chill.params)
        assertEquals(4283466112L, chill.stripeColor)
        assertTrue(sections.flatMap { it.items }.all { it.thumbnailUrl == null })
    }
}
