package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.SmartList
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** The smart playlists' songs, and which page a key opens. */
class SmartListTest {

    private fun song(n: Int, added: Long? = null) = Song(
        videoId = "content://media/external/audio/media/$n",
        title = "Song $n",
        artist = "Artist",
        thumbnailUrl = null,
        localUri = "content://media/external/audio/media/$n",
        localPath = "/storage/emulated/0/Music/Song $n.mp3",
        localId = n.toLong(),
        localDateAddedSeconds = added,
    )

    private fun library(songs: List<Song>): LibraryState.Ready {
        val albums = LibraryGroups.albumsOf(songs, Locale.ENGLISH)
        return LibraryState.Ready(
            songs, albums, LibraryGroups.artistsOf(songs, albums, Locale.ENGLISH), LibraryGroups.foldersOf(songs, Locale.ENGLISH), 1,
            fromCache = false,
        )
    }

    @Test
    fun recentlyAddedIsTheLastThirtyDaysNewestFirst() {
        val now = 100L * 86_400
        val songs = listOf(song(1, now - 31 * 86_400L), song(2, now - 86_400), song(3, now - 2 * 86_400), song(4, null))
        assertEquals(listOf(2, 3), SmartList.recentlyAdded(library(songs), now).map { it.localId!!.toInt() })
    }

    @Test
    fun listeningIsAddedUpOverMonthsAndSongsNotHereAreLeftOut() {
        val songs = listOf(song(1), song(2))
        val months = listOf(
            StoredBucket(month = "2026-12", tracks = listOf(TrackEntry(songs[0].videoId, plays = 2, last = 30), TrackEntry("gone", plays = 9, last = 99))),
            StoredBucket(month = "2026-11", tracks = listOf(TrackEntry(songs[1].videoId, plays = 3, last = 20), TrackEntry(songs[0].videoId, plays = 2, last = 5))),
        )
        val lib = library(songs)
        assertEquals(listOf(1, 2), SmartList.fromListening(SmartList.MOST_PLAYED, months, lib).map { it.localId!!.toInt() })
        assertEquals(listOf(1, 2), SmartList.fromListening(SmartList.RECENTLY_PLAYED, months, lib).map { it.localId!!.toInt() })
    }

    @Test
    fun streamedSongsAreListedWithTheSongsOnThePhone() {
        val here = song(1)
        val months = listOf(
            StoredBucket(
                month = "2026-12",
                tracks = listOf(
                    TrackEntry(here.videoId, plays = 2, last = 10),
                    TrackEntry("dQw4w9WgXcQ", title = "Streamed", artist = "Band", album = "Album", art = "https://cover", plays = 5, last = 5),
                ),
            ),
        )
        val most = SmartList.fromListening(SmartList.MOST_PLAYED, months, library(listOf(here)))
        assertEquals(listOf("dQw4w9WgXcQ", here.videoId), most.map { it.videoId })
        assertEquals(listOf("Streamed", "Band", "Album", "https://cover"), most[0].run { listOf(title, artist, albumName, thumbnailUrl) })
        assertEquals(here.videoId, SmartList.fromListening(SmartList.RECENTLY_PLAYED, months, library(listOf(here))).first().videoId)
    }

    @Test
    fun aKeyOpensItsPage() {
        assertEquals(ListTarget.OfSmart(SmartList.MOST_PLAYED), ListTarget.of(SmartList.MOST_PLAYED.key))
        assertEquals(ListTarget.OfPlaylist("pl_123"), ListTarget.of("pl_123"))
        assertEquals(ListTarget.OfGroup("album:x"), ListTarget.of("album:x"))
    }

    @Test
    fun downloadedIsNewestFirstWithoutMissingFiles() {
        fun done(n: Int, at: Long, missing: Boolean = false) = DownloadedSong(
            SongMeta.of(Song("v$n", "Song $n", "Artist", null)), uri = "file:///d/v$n.m4a", mime = "audio/mp4", addedAt = at, missing = missing,
        )
        val snapshot = DownloadSnapshot(
            songs = mapOf("v1" to done(1, 10), "v2" to done(2, 30), "v3" to done(3, 20, missing = true)),
            loaded = true,
        )
        assertEquals(listOf("v2", "v1"), SmartList.downloaded(snapshot).map { it.videoId })
        assertEquals(ListTarget.OfSmart(SmartList.DOWNLOADED), ListTarget.of(SmartList.DOWNLOADED.key))
    }
}
