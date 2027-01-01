package com.fahadali.onemusic.ui.spotify

import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.delay

/** One per import. Cached hits do not call this, and cancelling a scan interrupts the pause. */
internal class SpotifySearch(private val search: suspend (String) -> List<Song>) {
    private var started = false

    suspend fun songs(query: String): List<Song> {
        if (started) delay(250)
        started = true
        return search(query)
    }
}
