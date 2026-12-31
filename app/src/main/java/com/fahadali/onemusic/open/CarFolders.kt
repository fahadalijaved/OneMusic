package com.fahadali.onemusic.open

import android.content.Context
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.CarLibrary
import com.fahadali.onemusic.ui.library.UserLists
import com.fahadali.onemusic.ui.library.list.SmartList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The listener's music for a car's screen (Android Auto): what they played last, their favourites, their playlists with the smart ones
 * first, and the downloads, which play where there is no signal.
 */
class CarFolders(
    private val context: Context,
    private val lists: () -> UserLists,
    private val library: suspend () -> LibraryState,
    private val downloaded: () -> List<Song>,
) : CarLibrary {

    override suspend fun folders(id: String): List<CarLibrary.Folder> = when (id) {
        "" -> listOf(
            CarLibrary.Folder(RECENT, context.getString(R.string.smart_recently_played)),
            CarLibrary.Folder(FAVOURITES, context.getString(R.string.tab_favorites)),
            CarLibrary.Folder(PLAYLISTS, context.getString(R.string.tab_playlists)),
            CarLibrary.Folder(DOWNLOADS, context.getString(R.string.downloads_title)),
        )
        PLAYLISTS -> listOf(
            CarLibrary.Folder(MOST_PLAYED, context.getString(R.string.smart_most_played)),
            CarLibrary.Folder(ADDED, context.getString(R.string.smart_recently_added)),
        ) + playlists().map { CarLibrary.Folder(LIST + it.id, it.title, count(it.entries.size), art = null) }
        else -> emptyList()
    }

    override suspend fun songs(id: String): List<Song> = withContext(Dispatchers.Default) {
        val ready = library() as? LibraryState.Ready
        when {
            id == DOWNLOADS -> downloaded()
            ready == null -> emptyList()
            id == RECENT -> SmartList.fromListening(SmartList.RECENTLY_PLAYED, lists().listening(), ready)
            id == MOST_PLAYED -> SmartList.fromListening(SmartList.MOST_PLAYED, lists().listening(), ready)
            id == ADDED -> SmartList.recentlyAdded(ready, System.currentTimeMillis() / 1000)
            id == FAVOURITES -> {
                lists().load()
                lists().favourites.value.orEmpty().mapNotNull { ready.resolve(it.song) }
            }
            id.startsWith(LIST) -> playlists().firstOrNull { it.id == id.removePrefix(LIST) }?.entries.orEmpty().mapNotNull { ready.resolve(it.song) }
            else -> emptyList()
        }
    }

    private suspend fun playlists(): List<Playlist> {
        lists().load()
        return lists().playlists.value.orEmpty()
    }

    private fun count(songs: Int) = context.resources.getQuantityString(R.plurals.tracks_count, songs, songs)

    private companion object {
        const val RECENT = "recent-songs"
        const val FAVOURITES = "favourites"
        const val PLAYLISTS = "playlists"
        const val DOWNLOADS = "downloads"
        const val MOST_PLAYED = "most-played"
        const val ADDED = "added"
        const val LIST = "list:"
    }
}
