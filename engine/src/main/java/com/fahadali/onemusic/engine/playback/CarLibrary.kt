package com.fahadali.onemusic.engine.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.fahadali.onemusic.engine.model.Song

/**
 * What a car's screen may browse. [folders] of the root (`""`) are its tabs, at most four of which a car shows; a folder holds more
 * folders or [songs], in the order they play.
 */
interface CarLibrary {

    class Folder(val id: String, val title: String, val line: String? = null, val art: String? = null)

    suspend fun folders(id: String): List<Folder>

    suspend fun songs(id: String): List<Song>
}

/**
 * [CarLibrary] as the media items cars ask for. A song's id says where it stands ("car:favourites#3"), since that is all of it a car
 * sends back: a tap on it plays its folder from there, as a tap in the app does.
 */
internal class CarTree(private val library: CarLibrary) {

    suspend fun children(parent: String, page: Int, pageSize: Int): List<MediaItem> {
        val id = if (parent == SessionCallback.ROOT_ID) "" else parent.removePrefix(FOLDER)
        val folders = library.folders(id).map(::folder)
        val all = folders.ifEmpty { library.songs(id).mapIndexed { i, song -> song(id, i, song) } }
        if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return all.take(MOST)
        return all.drop(page.coerceAtLeast(0) * pageSize).take(pageSize)
    }

    /** The songs of the folder [mediaId]'s song stands in, and its place there; null for an id that is not one of these. */
    suspend fun context(mediaId: String): Pair<List<Song>, Int>? {
        if (!mediaId.startsWith(SONG)) return null
        val at = mediaId.substringAfterLast('#').toIntOrNull() ?: return null
        val songs = library.songs(mediaId.removePrefix(SONG).substringBeforeLast('#'))
        return if (at in songs.indices) songs to at else null
    }

    private fun folder(folder: CarLibrary.Folder) = MediaItem.Builder().setMediaId(FOLDER + folder.id).setMediaMetadata(
        MediaMetadata.Builder().setTitle(folder.title).setSubtitle(folder.line).setArtworkUri(folder.art?.toUri())
            .setIsBrowsable(true).setIsPlayable(false).setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build(),
    ).build()

    private fun song(folder: String, at: Int, song: Song) = MediaItem.Builder().setMediaId("$SONG$folder#$at").setMediaMetadata(
        MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist).setSubtitle(song.artist).setAlbumTitle(song.albumName)
            .setArtworkUri(song.thumbnailUrl?.toUri()).setIsBrowsable(false).setIsPlayable(true).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build(),
    ).build()

    private companion object {
        const val FOLDER = "car-folder:"
        const val SONG = "car:"

        /** More rows than anyone looks through at the wheel, and fewer than one answer between processes can hold. */
        const val MOST = 300
    }
}
