package com.fahadali.onemusic.engine.youtube.model

import com.fahadali.onemusic.engine.model.ArtistRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Completing a byline from what other rows already said. YouTube links a row's credited artists inconsistently, row by row, so a
 * name one row left unlinked is often linked on another; and a word joining two names ("and") sits in the line looking like a
 * name that was never linked.
 */
class ArtistNameIndexTest {

    @Before
    fun forget() = ArtistNameIndex.forget()

    private fun stated(name: String, id: String) = ArtistRef(name, id)

    @Test
    fun aChannelStatedByOneRowFillsANameAnotherRowLeftUnlinked() {
        ArtistNameIndex.record(listOf(stated("Second Voice", "UC_second")))
        val completed = completeArtistCredits(
            "First Voice, Second Voice, Third Voice",
            listOf(stated("First Voice", "UC_first"), stated("Third Voice", "UC_third")),
        )
        assertEquals(listOf("First Voice", "Second Voice", "Third Voice"), completed.map { it.name })
        assertEquals("UC_second", completed.first { it.name == "Second Voice" }.browseId)
    }

    @Test
    fun aWordJoiningTwoCreditedArtistsStaysPunctuation() {
        ArtistNameIndex.record(listOf(stated("North 21", "UC_n"), stated("Lantern", "UC_l")))
        repeat(2) {
            completeArtistCredits("North 21 and Lantern", listOf(stated("North 21", "UC_n"), stated("Lantern", "UC_l")))
        }
        assertTrue(ArtistNameIndex.isJoiner("and"))
        val completed = completeArtistCredits("North 21 and Lantern", listOf(stated("North 21", "UC_n")))
        assertEquals(listOf("North 21", "Lantern"), completed.map { it.name })
        assertEquals("UC_l", completed.first { it.name == "Lantern" }.browseId)
    }

    @Test
    fun aLeftoverNobodyHasLinkedIsLeftOut() {
        val completed = completeArtistCredits("First Voice and Unknown Guest", listOf(stated("First Voice", "UC_first")))
        assertEquals(listOf("First Voice"), completed.map { it.name })
    }

    @Test
    fun aNameAlreadyCarryingAChannelIsNotLookedUpAgain() {
        ArtistNameIndex.record(listOf(stated("Guest", "UC_stale")))
        val completed = completeArtistCredits("First Voice, Guest", listOf(stated("First Voice", "UC_first"), stated("Guest", "UC_fresh")))
        assertEquals(2, completed.size)
        assertEquals("UC_fresh", completed.first { it.name == "Guest" }.browseId)
    }

    @Test
    fun twoChannelsUnderOneNameAreNeverResolvedToEither() {
        ArtistNameIndex.record(listOf(stated("Mate", "UC_one")))
        ArtistNameIndex.record(listOf(stated("Mate", "UC_two")))
        assertNull(ArtistNameIndex.lookup("Mate"))
        val completed = completeArtistCredits("Lead & Mate", listOf(stated("Lead", "UC_lead")))
        assertEquals(listOf("Lead"), completed.map { it.name })
    }

    @Test
    fun theSameChannelSeenTwiceIsStillOneAnswer() {
        ArtistNameIndex.record(listOf(stated("Mata", "UC_mata")))
        ArtistNameIndex.record(listOf(stated("Mata", "UC_mata")))
        assertEquals("UC_mata", ArtistNameIndex.lookup("Mata"))
    }

    @Test
    fun lookupIgnoresCaseAndSurroundingSpace() {
        ArtistNameIndex.record(listOf(stated("Guest Star", "UC_gs")))
        assertEquals("UC_gs", ArtistNameIndex.lookup("guest star"))
        assertEquals("UC_gs", ArtistNameIndex.lookup("  Guest Star "))
    }

    @Test
    fun nothingLearnedMeansNothingOffered() {
        assertNull(ArtistNameIndex.lookup("Guest Star"))
        assertFalse(ArtistNameIndex.isJoiner("and"))
    }

    @Test
    fun aBlankLineKeepsWhatItWasGiven() {
        ArtistNameIndex.record(listOf(stated("Lead", "UC_lead")))
        assertEquals(listOf("Lead"), completeArtistCredits("   ", listOf(stated("Lead", "UC_lead"))).map { it.name })
        assertEquals(emptyList<ArtistRef>(), completeArtistCredits("", emptyList()))
    }

    @Test
    fun anAlbumInTheSameLineNeverBorrowsAChannel() {
        ArtistNameIndex.record(listOf(stated("Lead", "UC_lead")))
        val completed = completeArtistCredits("Lead • Undercover", listOf(stated("Lead", "UC_lead")))
        assertEquals(listOf("Lead"), completed.map { it.name })
    }

    @Test
    fun aCompletionNeverInventsASecondName() {
        ArtistNameIndex.record(listOf(stated("A", "UC_a"), stated("B", "UC_b")))
        val completed = completeArtistCredits("A", listOf(stated("A", "UC_a")))
        assertTrue("completed past what the line says", completed.all { it.name == "A" })
    }
}
