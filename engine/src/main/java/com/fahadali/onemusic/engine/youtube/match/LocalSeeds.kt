package com.fahadali.onemusic.engine.youtube.match

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.model.OnlineSearchFilter

/** A song search on YouTube Music, its track rows only. */
suspend fun searchSongs(query: String): Result<List<Song>> = OnlineMusic.searchSongs(query, OnlineSearchFilter.SONGS)

/**
 * The YouTube Music track that is [song]: the song itself when it is one, else (a file on the phone) the best row of a song search
 * for it ([TrackMatcher]), each query in turn; null when nothing is the recording (or the search could not be made).
 */
suspend fun youTubeSeedFor(song: Song, search: suspend (String) -> Result<List<Song>> = ::searchSongs): Song? {
    if (song.isOnline()) return song
    val target = TrackMatcher.targetOf(song)
    for (query in TrackMatcher.queries(target)) {
        val rows = search(query).getOrNull() ?: continue
        TrackMatcher.best(rows, target)?.let { return it }
    }
    return null
}
