package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.SongMeta
import com.fahadali.onemusic.engine.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which download item a menu or a selection offers: never one for a song on the phone. */
class DownloadMenusTest {

    private fun online(n: Int) = Song(id(n), "Song $n", "Artist", null)

    private fun id(n: Int) = "vidmenu000$n"

    private fun local(n: Int) = Song(
        videoId = "content://media/external/audio/media/$n", title = "File $n", artist = "Artist", thumbnailUrl = null,
        localUri = "content://media/external/audio/media/$n", localId = n.toLong(),
    )

    private fun done(n: Int, missing: Boolean = false) =
        DownloadedSong(SongMeta.of(online(n)), uri = "file:///d/$n.m4a", mime = "audio/mp4", sizeBytes = 100, missing = missing)

    private val snapshot = DownloadSnapshot(
        songs = mapOf(id(1) to done(1), id(3) to done(3, missing = true)),
        jobs = mapOf(id(2) to DownloadJob(SongMeta.of(online(2)))),
        loaded = true,
    )

    @Test
    fun aSongOffersDownloadRemoveOrCancelAsItsDownloadStands() {
        assertEquals(DownloadMenus.Item.REMOVE, DownloadMenus.forSong(online(1), snapshot))
        assertEquals(DownloadMenus.Item.CANCEL, DownloadMenus.forSong(online(2), snapshot))
        // A download whose file went missing is downloaded again.
        assertEquals(DownloadMenus.Item.DOWNLOAD, DownloadMenus.forSong(online(3), snapshot))
        assertEquals(DownloadMenus.Item.DOWNLOAD, DownloadMenus.forSong(online(4), snapshot))
    }

    @Test
    fun aSongOnThePhoneHasNoDownloadItem() {
        assertNull(DownloadMenus.forSong(local(1), snapshot))
    }

    @Test
    fun aCollectionOffersAsItsPageSays() {
        assertEquals(DownloadMenus.Item.DOWNLOAD, DownloadMenus.forCollection(CollectionDownload.Off))
        assertEquals(DownloadMenus.Item.DOWNLOAD, DownloadMenus.forCollection(CollectionDownload.Partial(3)))
        assertEquals(DownloadMenus.Item.CANCEL, DownloadMenus.forCollection(CollectionDownload.Running(1, 4, 0.25f)))
        assertEquals(DownloadMenus.Item.REMOVE, DownloadMenus.forCollection(CollectionDownload.Done))
        assertNull(DownloadMenus.forCollection(CollectionDownload.Off, hasOnline = false))
    }

    @Test
    fun aListsSelectionOffersDownloadOnlyForYouTubeMusicSongs() {
        assertEquals(DownloadMenus.Selection.DOWNLOAD, DownloadMenus.forSelection(listOf(online(1), online(4)), snapshot, onlineOnly = true))
        assertEquals(DownloadMenus.Selection.REMOVE, DownloadMenus.forSelection(listOf(online(1)), snapshot, onlineOnly = true))
        // A file among them: Delete stays.
        assertEquals(DownloadMenus.Selection.NONE, DownloadMenus.forSelection(listOf(online(4), local(1)), snapshot, onlineOnly = true))
        assertEquals(DownloadMenus.Selection.NONE, DownloadMenus.forSelection(emptyList(), snapshot, onlineOnly = true))
    }

    @Test
    fun aPlaylistsSelectionOffersDownloadWhileAnySongIsOnline() {
        assertEquals(DownloadMenus.Selection.DOWNLOAD, DownloadMenus.forSelection(listOf(online(4), local(1)), snapshot, onlineOnly = false))
        assertEquals(DownloadMenus.Selection.REMOVE, DownloadMenus.forSelection(listOf(online(1), local(1)), snapshot, onlineOnly = false))
        assertEquals(DownloadMenus.Selection.NONE, DownloadMenus.forSelection(listOf(local(1)), snapshot, onlineOnly = false))
    }
}
