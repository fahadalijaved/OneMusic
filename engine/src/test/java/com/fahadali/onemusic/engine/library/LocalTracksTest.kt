package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.library.LocalTracks.cleanTag
import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LocalTracksTest {

    @Test
    fun shortClipsAreNotSongs() {
        assertFalse(LocalTracks.isEligible(29_999, "effect.mp3", "/storage/emulated/0/Music/effect.mp3"))
        assertTrue(LocalTracks.isEligible(30_000, "song.mp3", "/storage/emulated/0/Music/song.mp3"))
    }

    @Test
    fun recordingsAndWaveFilesAreNotSongs() {
        assertFalse(LocalTracks.isEligible(180_000, "recording.wav", "/storage/emulated/0/Recordings/recording.wav"))
        assertFalse(LocalTracks.isEligible(180_000, "take.wav", "/storage/emulated/0/Music/take.wav"))
        assertFalse(LocalTracks.isEligible(180_000, "voice-note.mp3", "/storage/emulated/0/Voice Recorder/voice-note.mp3"))
        assertFalse(LocalTracks.isEligible(180_000, "ring.ogg", "/storage/emulated/0/Ringtones/ring.ogg"))
    }

    @Test
    fun musicFilesAreSongs() {
        assertTrue(LocalTracks.isEligible(50_000, "Song.flac", "/storage/emulated/0/Music/Artist/Song.flac"))
        for (name in listOf("Song.mp4", "Song.dsf", "Song.dff", "Song.opus", "Song.m4a")) {
            assertTrue(name, LocalTracks.isEligible(180_000, name, "/storage/emulated/0/Music/$name"))
        }
    }

    @Test
    fun aLengthTheScannerCouldNotReadPasses() {
        // Fragmented MP4 scans with a length of 0, high-rate DSD with none (read back as 0): unknown, not short.
        assertTrue(LocalTracks.isEligible(0, "Long.m4a", "/storage/emulated/0/Music/Long.m4a"))
    }

    @Test
    fun withoutAPathTheDisplayNameDecides() {
        assertTrue(LocalTracks.isEligible(180_000, "Song.mp3", null))
        assertFalse(LocalTracks.isEligible(180_000, "Song.txt", null))
    }

    @Test
    fun eachTrackHasItsOwnCover() {
        assertEquals(
            "content://media/external/audio/media/2787/albumart",
            LocalTracks.artworkUri("content://media/external/audio/media/2787"),
        )
        // Both sit in MediaStore's catch-all album of one folder; each still points at its own picture.
        assertNotEquals(
            LocalTracks.artworkUri("content://media/external/audio/media/2787"),
            LocalTracks.artworkUri("content://media/external/audio/media/2799"),
        )
    }

    @Test
    fun trackNumberDropsTheDisc() {
        assertEquals(3, LocalTracks.trackNumber(3))
        assertEquals(3, LocalTracks.trackNumber(1003))
        assertEquals(1, LocalTracks.trackNumber(2001))
        assertNull(LocalTracks.trackNumber(0))
        assertNull(LocalTracks.trackNumber(-1))
        assertNull(LocalTracks.trackNumber(null))
    }

    @Test
    fun titleFallsBackToTheFileName() {
        assertEquals("Blue", LocalTracks.title("Blue", "01 Blue.mp3", 1))
        assertEquals("Blue", LocalTracks.title("Blue.mp3", "01 Blue.mp3", 1))
        assertEquals("Take two", LocalTracks.title("Take two.wav", "x.wav", 1))
        assertEquals("01 Blue", LocalTracks.title(null, "01 Blue.mp3", 1))
        assertEquals("01 Blue", LocalTracks.title("<unknown>", "01 Blue.mp3", 1))
        assertEquals("#7", LocalTracks.title(" ", "", 7))
        // A dot inside a title is not an extension.
        assertEquals("Mr. Blue Sky", LocalTracks.title("Mr. Blue Sky", "x.mp3", 1))
    }

    @Test
    fun unknownTagsAreNull() {
        assertNull(null.cleanTag())
        assertNull("".cleanTag())
        assertNull("<unknown>".cleanTag())
        assertEquals("Artist", " Artist ".cleanTag())
    }

    @Test
    fun sortedByTitleThenArtistIgnoringCase() {
        fun song(title: String, artist: String) = Song(videoId = "$title/$artist", title = title, artist = artist, thumbnailUrl = null)
        val sorted = LocalTracks.sortByTitle(
            listOf(song("beta", "A"), song("Alpha", "Z"), song("alpha", "B"), song("Écho", "A"), song("delta", "A")),
            Locale.ENGLISH,
        )
        assertEquals(listOf("alpha/B", "Alpha/Z", "beta/A", "delta/A", "Écho/A"), sorted.map { it.videoId })
    }

    @Test
    fun audioOnlyMp4AndDsdAreSongsWhateverTheirLength() {
        assertTrue(LocalTracks.isEligible(600_000, "Live.mp4", "/storage/emulated/0/Music/Live.mp4"))
        // High-rate DSD often scans with no length at all.
        assertTrue(LocalTracks.isEligible(0, "Album.dsf", "/storage/emulated/0/Music/DSD/Album.dsf"))
        assertTrue(LocalTracks.isEligible(0, "Album.dff", "/storage/emulated/0/Music/DSD/Album.dff"))
    }

    @Test
    fun withHideShortAudioOffOnlyMusicIsAskedFor() {
        val off = LocalTracks.selection(LocalTracks.Options(filterShortAudio = false))
        assertEquals("is_music != 0", off)
        val on = LocalTracks.selection(LocalTracks.Options(filterShortAudio = true))
        assertTrue(on.startsWith("is_music != 0 AND (duration >= ?"))
        assertTrue(on.contains("is_alarm = 0"))
    }

    @Test
    fun hiddenFoldersHideTheirFilesAndEverythingBelow() {
        val hidden = listOf("/storage/emulated/0/Music/Podcasts/", "/storage/emulated/0/Ringtones")
        assertTrue(LocalTracks.isHidden("/storage/emulated/0/Music/Podcasts/a.mp3", hidden))
        assertTrue(LocalTracks.isHidden("/storage/emulated/0/Music/Podcasts/2024/b.mp3", hidden))
        assertTrue(LocalTracks.isHidden("/storage/emulated/0/Ringtones/c.ogg", hidden))
        // A sibling whose name starts the same is another folder.
        assertFalse(LocalTracks.isHidden("/storage/emulated/0/Music/Podcasts Old/d.mp3", hidden))
        assertFalse(LocalTracks.isHidden("/storage/emulated/0/Music/e.mp3", hidden))
        // Case counts, as on the phone's storage.
        assertFalse(LocalTracks.isHidden("/storage/emulated/0/music/podcasts/a.mp3", hidden))
        assertFalse(LocalTracks.isHidden(null, hidden))
        assertFalse(LocalTracks.isHidden("/storage/emulated/0/Music/Podcasts/a.mp3", emptyList()))
    }

    @Test
    fun presentAsksInChunksWithoutRepeats() {
        val ids = (1L..1_201L).toList() + listOf(5L, 6L)
        val chunks = LocalTracks.chunks(ids)
        assertEquals(listOf(500, 500, 201), chunks.map { it.size })
        assertEquals((1L..1_201L).toList(), chunks.flatten())
    }

    @Test
    fun tagNumbersReadTheirHead() {
        assertEquals(3, LocalTracks.numberFromTag("3"))
        assertEquals(3, LocalTracks.numberFromTag("3/12"))
        assertEquals(7, LocalTracks.numberFromTag(" 7 / 10 "))
        assertNull(LocalTracks.numberFromTag(null))
        assertNull(LocalTracks.numberFromTag("abc"))
        assertNull(LocalTracks.numberFromTag("0"))
    }

    @Test
    fun theDiscComesFromItsTagElseFromTheTrackNumbersThousands() {
        assertEquals(2, LocalTracks.discNumber("2/3", 1005))
        assertEquals(2, LocalTracks.discNumber(null, 2005))
        assertNull(LocalTracks.discNumber(null, 5))
        assertNull(LocalTracks.discNumber("", null))
    }

    @Test
    fun anUntaggedFolderKeepsEachTracksOwnCover() {
        // MediaStore files every untagged song of a folder under one album; the rows still ask for their own file's picture.
        val covers = listOf(1L, 2L, 3L).map { LocalTracks.artworkUri("content://media/external/audio/media/$it") }
        assertEquals(3, covers.toSet().size)
    }

    @Test
    fun theDownloadsFolderIsNoAlbum() {
        assertNull(LocalTracks.albumName("OneMusic", "/storage/emulated/0/Music/OneMusic/NMIXX - Blue Valentine.m4a"))
        assertEquals("Blue Valentine", LocalTracks.albumName("Blue Valentine", "/storage/emulated/0/Music/OneMusic/NMIXX - Blue Valentine.m4a"))
        assertEquals("an album of that name elsewhere", "OneMusic", LocalTracks.albumName("OneMusic", "/storage/emulated/0/Music/Mine/a.mp3"))
        assertEquals("a folder may be named after its album", "Abbey Road", LocalTracks.albumName("Abbey Road", "/storage/emulated/0/Music/Abbey Road/a.mp3"))
        assertNull(LocalTracks.albumName("<unknown>", null))
    }
}
