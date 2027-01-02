package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.innertube.Innertube
import com.fahadali.onemusic.engine.youtube.innertube.InnertubeParser

/**
 * The album of a song that came without one: many lists (suggestions, charts, a video's song) name the artist alone, and a file saved
 * without an album is filed by Android under its folder's name.
 */
fun interface SongAlbums {
    /** The catalogue's own row for [videoId], which names its album; null where it has none. May throw: the download goes on without. */
    suspend fun find(videoId: String): Song?

    companion object {
        val None = SongAlbums { null }

        /** YouTube Music's watch page, whose queue begins with the song itself. */
        val YouTube = SongAlbums { id -> InnertubeParser.parseWatchQueue(Innertube.next(id)).firstOrNull { it.videoId == id } }
    }
}
