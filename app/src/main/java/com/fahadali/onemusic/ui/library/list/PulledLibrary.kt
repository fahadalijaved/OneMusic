package com.fahadali.onemusic.ui.library.list

import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import com.fahadali.onemusic.engine.youtube.pages.browseTypeOf

/**
 * What the signed-in YouTube Music account's library adds to the library's tabs: its liked songs (Favourites), its playlists, the
 * albums saved and the artists followed there ([albums], [artists]), shown, never copied into OneMusic's own stores. Signed out it is empty. [connected]: whether the phone has a connection (offline
 * the rows stay listed from the kept copy, dimmed). [fromCache]: what is shown is the kept copy (a cold start before the pull lands).
 */
data class PulledLibrary(
    val signedIn: Boolean = false,
    val connected: Boolean = true,
    val likes: List<Song> = emptyList(),
    val playlists: List<UserPlaylist> = emptyList(),
    val fromCache: Boolean = false,
    val albums: List<LibraryGroup> = emptyList(),
    val artists: List<LibraryGroup> = emptyList(),
) {
    companion object {
        /** Liked songs with the likes just taken off left out ([unliked]: their ids), so a heart taken off shows at once. */
        fun of(
            signedIn: Boolean,
            connected: Boolean,
            liked: List<Song>,
            playlists: List<UserPlaylist>,
            fromCache: Boolean,
            unliked: Set<String>,
            shelves: List<HomeShelf> = emptyList(),
        ): PulledLibrary = if (!signedIn) PulledLibrary(connected = connected)
        else PulledLibrary(true, connected, liked.filter { it.videoId !in unliked }, playlists, fromCache, albumsOf(shelves), artistsOf(shelves))

        /** The albums saved on the account, each once. */
        fun albumsOf(shelves: List<HomeShelf>): List<LibraryGroup> = pagesOf(shelves, BrowseType.ALBUM).map { (id, item) ->
            // "Album • Artist • 2024": the kind first (in the account's language), the year last when there is one.
            val parts = item.subtitle.split(SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
            val year = parts.lastOrNull()?.toIntOrNull()
            val said = if (year != null) parts.dropLast(1) else parts
            LibraryGroup(
                key = KEY + id, kind = GroupKind.ALBUM, title = item.title, subtitle = said.drop(if (said.size > 1) 1 else 0).joinToString(", ").ifBlank { null },
                artUri = item.thumbnailUrl, songIds = emptyList(), year = year, online = id,
            )
        }

        /** The artists followed on the account, and those of its saved songs, each once. */
        fun artistsOf(shelves: List<HomeShelf>): List<LibraryGroup> = pagesOf(shelves, BrowseType.ARTIST).map { (id, item) ->
            LibraryGroup(key = KEY + id, kind = GroupKind.ARTIST, title = item.title, subtitle = null, artUri = item.thumbnailUrl, songIds = emptyList(), online = id)
        }

        private fun pagesOf(shelves: List<HomeShelf>, kind: BrowseType): List<Pair<String, ShelfItem>> = shelves.asSequence()
            .flatMap { it.items }
            .filter { it.videoId == null && it.title.isNotBlank() }
            // An artist of the saved songs is named by the page of those songs: the artist's own page is the same id without this.
            .mapNotNull { item -> item.browseId?.removePrefix(SONGS_BY)?.let { it to item } }
            .filter { (id, _) -> browseTypeOf(id) == kind }
            .distinctBy { it.first }
            .toList()

        private const val SEPARATOR = " • "
        private const val SONGS_BY = "MPLA"

        /** Keys of the account's groups, apart from the phone's own. */
        private const val KEY = "yt:"
    }
}
