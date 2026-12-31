package com.fahadali.onemusic.ui.shelf

import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.library.Playlist
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * The pins as they are now: a page of the phone's own music with its present name and number of songs ([count]), and none for one that is
 * gone (a deleted playlist, an album whose files were removed). Until the library has been read they say what they said when pinned.
 */
object LivePins {

    /** [tree]: the Folders tab is a tree, where a folder counts what is in the ones inside it as well. */
    fun of(pins: Flow<List<Pin>>, library: Flow<LibraryState>, playlists: Flow<List<Playlist>?>, tree: Flow<Boolean>, count: (Int) -> String): Flow<List<Pin>> =
        combine(pins, library, playlists, tree) { all, state, lists, asTree ->
            all.mapNotNull { now(it, state as? LibraryState.Ready, lists, asTree, count) }
        }

    internal fun now(pin: Pin, library: LibraryState.Ready?, playlists: List<Playlist>?, tree: Boolean = false, count: (Int) -> String): Pin? {
        if (pin.online) return pin
        if (LibraryGroups.kindOf(pin.key) != null) {
            // The last start's songs, or none read yet, are no reason to drop one.
            if (library == null) return pin
            val whole = if (tree) library.folderTree.firstOrNull { it.key == pin.key } else null
            val group = whole ?: library.group(pin.key) ?: return if (library.fromCache || library.songs.isEmpty()) pin else null
            return pin.copy(title = group.title, line = count(group.songCount), art = group.artUri)
        }
        val list = playlists?.firstOrNull { it.id == pin.key }
        return when {
            list != null -> pin.copy(title = list.title, line = count(list.entries.size))
            // The lists OneMusic keeps itself (Recently added) are always there.
            playlists == null || pin.key.startsWith("smart") -> pin
            else -> null
        }
    }
}
