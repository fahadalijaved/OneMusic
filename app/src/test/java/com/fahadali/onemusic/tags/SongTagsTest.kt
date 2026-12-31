package com.fahadali.onemusic.tags

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Between the edit page's fields and the tags in a file: what is shown, and that an edit changes nothing else. */
class SongTagsTest {

    private val file = mapOf(
        "TITLE" to listOf("Tidewater"),
        "ARTIST" to listOf("Ada Ferreira", "Lena Marsh"),
        "DATE" to listOf("2021-05-07"),
        "TRACKNUMBER" to listOf("3/12"),
        "COMPOSER" to listOf("A. Ferreira"),
        "REPLAYGAIN_TRACK_GAIN" to listOf("-7.1 dB"),
    )

    @Test
    fun theFieldsReadAsAPersonWouldWriteThem() {
        val fields = SongTags.read(file)
        assertEquals("Tidewater", fields[TagField.TITLE])
        assertEquals("Ada Ferreira, Lena Marsh", fields[TagField.ARTIST])
        assertEquals("2021", fields[TagField.YEAR])
        assertEquals("3", fields[TagField.TRACK])
        assertEquals("", fields[TagField.GENRE])
        assertEquals("an odd date is shown as it is", "May 21", SongTags.read(mapOf("DATE" to listOf("May 21")))[TagField.YEAR])
        assertEquals("20210507", SongTags.read(mapOf("DATE" to listOf("20210507")))[TagField.YEAR])
    }

    @Test
    fun nothingTouchedIsNothingChanged() {
        val fields = SongTags.read(file)
        assertTrue(SongTags.changed(fields, fields).isEmpty())
        assertTrue("spaces at the ends don't count", SongTags.changed(fields, fields + (TagField.TITLE to " Tidewater ")).isEmpty())
        assertEquals(mapOf(TagField.TITLE to "High Tide"), SongTags.changed(fields, fields + (TagField.TITLE to "High Tide ")))
    }

    @Test
    fun aTrackNumberWrittenWithANoughtIsTheSame() {
        assertTrue(SongTags.same(TagField.TRACK, "07", "7"))
        assertFalse(SongTags.same(TagField.TRACK, "07", "8"))
        assertFalse("only numbers", SongTags.same(TagField.TITLE, "07", "7"))
        assertTrue(SongTags.changed(mapOf(TagField.TRACK to "7"), mapOf(TagField.TRACK to "07")).isEmpty())
    }

    @Test
    fun anEditLeavesEveryOtherTagAsItWas() {
        val edited = SongTags.edited(file, mapOf(TagField.TITLE to "High Tide", TagField.GENRE to "Folk"))
        assertEquals(file + ("TITLE" to listOf("High Tide")) + ("GENRE" to listOf("Folk")), edited)
    }

    @Test
    fun aTrackNumberKeepsHowManyThereAre() {
        assertEquals(listOf("4/12"), SongTags.edited(file, mapOf(TagField.TRACK to "4"))["TRACKNUMBER"])
        assertEquals(listOf("4"), SongTags.edited(file - "TRACKNUMBER", mapOf(TagField.TRACK to "4"))["TRACKNUMBER"])
    }

    @Test
    fun anEmptiedFieldTakesItsTagAway() {
        val edited = SongTags.edited(file, mapOf(TagField.YEAR to "", TagField.TRACK to ""))
        assertFalse("DATE" in edited)
        assertFalse("TRACKNUMBER" in edited)
        assertEquals(file.size - 2, edited.size)
    }

    @Test
    fun aBigPictureIsMadeToFit() {
        assertEquals(1000 to 750, CoverPicture.fitted(4000, 3000))
        assertEquals(500 to 1000, CoverPicture.fitted(2000, 4000))
        assertEquals("a small one stays as it is", 640 to 640, CoverPicture.fitted(640, 640))
    }
}
