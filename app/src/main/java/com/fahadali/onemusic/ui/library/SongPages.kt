package com.fahadali.onemusic.ui.library

import android.app.Activity
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.youtube.OnlineDetailFragment

/**
 * The pages a song leads to, wherever it is shown: its album, its artist, and what it was played from. A song on the phone leads to
 * the library's pages, a YouTube Music one to YouTube Music's.
 */
class SongPages(private val song: Song) {
    private val online = song.isOnline()
    private val artistId = song.artistId ?: song.artists.firstOrNull()?.browseId

    val hasAlbum: Boolean get() = if (online) song.albumId != null else song.albumName != null
    val hasArtist: Boolean get() = if (online) artistId != null else song.artist.isNotBlank()

    /** The page of what the queue was made from ("Playing from …"): an album, artist, folder, genre, composer or playlist; null for a tab or a search. */
    fun source(): PageAddress? {
        val id = song.playbackSourceId ?: return null
        return when (song.playbackSourceType) {
            PlaybackSourceType.ALBUM, PlaybackSourceType.ARTIST, PlaybackSourceType.FOLDER, PlaybackSourceType.GENRE, PlaybackSourceType.COMPOSER,
            PlaybackSourceType.PLAYLIST ->
                DetailFragment.page(id).takeIf { id != DOWNLOADS }
            PlaybackSourceType.BROWSE -> OnlineDetailFragment.page(OnlineTarget.of(id, song.playbackSource))
            else -> null
        }
    }

    suspend fun album(activity: Activity): PageAddress? =
        if (online) song.albumId?.let { online(BrowseType.ALBUM, it, song.albumName) }
        else LibraryGroups.albumKeyOf(known(activity))?.let { DetailFragment.page(it) }

    suspend fun artist(activity: Activity): PageAddress? =
        if (online) artistId?.let { online(BrowseType.ARTIST, it, song.artist) }
        else DetailFragment.page(LibraryGroups.artistKey(LibraryGroups.artistOf(known(activity))))

    /** The song as the library has it: a row of the queue carries less (no album artist, which an album is told apart by). */
    suspend fun known(activity: Activity): Song =
        (activity.graph.librarySource.current() as? LibraryState.Ready)?.byId?.get(song.videoId) ?: song

    private fun online(kind: BrowseType, id: String, title: String?) = OnlineDetailFragment.page(OnlineTarget(kind, id, title = title))

    private companion object {
        /** The queue's source when it was played from the Downloads page, which is no list's page. */
        const val DOWNLOADS = "downloads"
    }
}
