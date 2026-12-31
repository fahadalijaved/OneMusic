package com.fahadali.onemusic.ui.downloads

import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline

/**
 * Which download item a menu offers: Download, Remove download or Cancel download, worked out from the downloads as they stand. A
 * song on the phone never gets one: it is offline already.
 */
object DownloadMenus {

    enum class Item(val title: Int) {
        DOWNLOAD(R.string.download),
        REMOVE(R.string.download_remove),
        CANCEL(R.string.download_cancel),
    }

    /** A song's menu: Remove download once it is here, Cancel download while it is queued or coming in, Download otherwise. */
    fun forSong(song: Song, snapshot: DownloadSnapshot): Item? = when {
        !song.isOnline() -> null
        snapshot.isDownloaded(song.videoId) -> Item.REMOVE
        snapshot.jobs.containsKey(song.videoId) -> Item.CANCEL
        else -> Item.DOWNLOAD
    }

    /**
     * An album's or playlist's menu ([state]: its download as the page shows it): Remove download once all of it is here, Cancel
     * download while it comes in, Download otherwise. Null when it has no YouTube Music song ([hasOnline]): nothing to download.
     */
    fun forCollection(state: CollectionDownload, hasOnline: Boolean = true): Item? = when {
        !hasOnline -> null
        state == CollectionDownload.Done -> Item.REMOVE
        state is CollectionDownload.Running -> Item.CANCEL
        else -> Item.DOWNLOAD
    }

    /** What the selection's Download item does. */
    enum class Selection { NONE, DOWNLOAD, REMOVE }

    /**
     * The selection bar's download item for [songs]. In a list of songs ([onlineOnly]) it takes Delete's place only when every song
     * selected is a YouTube Music one (a file can be deleted, not downloaded); in a playlist it is offered when any is. Remove
     * download once all those songs are downloaded, Download otherwise.
     */
    fun forSelection(songs: List<Song>, snapshot: DownloadSnapshot, onlineOnly: Boolean): Selection {
        if (songs.isEmpty()) return Selection.NONE
        val online = songs.filter { it.isOnline() }
        if (online.isEmpty()) return Selection.NONE
        if (onlineOnly && online.size != songs.size) return Selection.NONE
        return if (online.all { snapshot.isDownloaded(it.videoId) }) Selection.REMOVE else Selection.DOWNLOAD
    }
}
