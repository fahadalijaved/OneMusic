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
suspend fun youTubeSeedFor(song: Song, search: suspend (String) -> Result<List<Song>> = ::searchSongs): Song? = lookForSeed(song, search).getOrNull()

/** As [youTubeSeedFor], but a failure where a search could not be made and the others found nothing. */
suspend fun lookForSeed(song: Song, search: suspend (String) -> Result<List<Song>> = ::searchSongs): Result<Song?> {
    if (song.isOnline()) return Result.success(song)
    val target = TrackMatcher.targetOf(song)
    var failure: Throwable? = null
    for (query in TrackMatcher.queries(target)) {
        val rows = search(query).getOrElse { failure = it; null } ?: continue
        TrackMatcher.best(rows, target)?.let { return Result.success(it) }
    }
    return failure?.let { Result.failure(it) } ?: Result.success(null)
}
