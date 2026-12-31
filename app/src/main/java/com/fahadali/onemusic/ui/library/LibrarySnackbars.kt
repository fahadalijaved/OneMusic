package com.fahadali.onemusic.ui.library

import android.content.Context
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.Event

/**
 * What a library page's snackbar says after an action; null: nothing to say (the songs just play, or a sheet or dialog opens instead).
 * [undoable]: the snackbar offers Undo.
 */
object LibrarySnackbars {
    fun text(context: Context, event: Event): String? {
        val res = context.resources
        return when (event) {
            Event.PlayFailed -> context.getString(R.string.play_failed)
            is Event.Queued -> context.getString(if (event.moved) R.string.queue_moved_up else R.string.queue_added)
            is Event.QueuedMany -> when {
                event.result.playing -> null
                event.result.added > 0 -> res.getQuantityString(R.plurals.queue_added_count, event.result.added, event.result.added)
                else -> context.getString(R.string.queue_already_there)
            }
            is Event.FolderHidden -> context.getString(R.string.folder_hidden)
            is Event.FavouriteToggled -> context.getString(if (event.on) R.string.favourite_added else R.string.favourite_removed)
            is Event.FavouritesAdded -> if (event.count == 0) context.getString(R.string.favourites_already)
            else res.getQuantityString(R.plurals.favourites_added_count, event.count, event.count)
            is Event.FavouritesRemoved -> if (event.removed.size == 1) context.getString(R.string.favourite_removed)
            else res.getQuantityString(R.plurals.favourites_removed_count, event.removed.size, event.removed.size)
            is Event.EntriesRemoved -> res.getQuantityString(R.plurals.playlist_removed_count, event.removed.size, event.removed.size)
            is Event.PlaylistsDeleted -> res.getQuantityString(R.plurals.playlists_deleted_count, event.removed.size, event.removed.size)
            Event.NotOnPhone -> context.getString(R.string.not_on_phone_snack)
            Event.NotSaved -> context.getString(R.string.not_saved)
            Event.NotAvailableOffline -> context.getString(R.string.ytm_not_available_offline)
            Event.Unliked -> context.getString(R.string.favourite_unliked)
            Event.LibraryNotReady -> context.getString(R.string.favourite_library_not_ready)
            is Event.PlaylistCreated, is Event.AddToPlaylist, is Event.Delete, is Event.Share, is Event.Download, is Event.RemoveDownloads -> null
        }
    }

    /** Whether [event]'s snackbar offers Undo. */
    fun undoable(event: Event): Boolean = when (event) {
        is Event.FolderHidden -> true
        is Event.FavouritesRemoved -> event.removed.isNotEmpty()
        is Event.EntriesRemoved -> event.removed.isNotEmpty()
        is Event.PlaylistsDeleted -> event.removed.isNotEmpty()
        else -> false
    }

    /** Undoes [event] on [viewModel]. */
    fun undo(viewModel: LibraryListViewModel, event: Event) {
        when (event) {
            is Event.FolderHidden -> viewModel.showFolder(event.path)
            is Event.FavouritesRemoved -> viewModel.undoFavourites(event.removed)
            is Event.EntriesRemoved -> viewModel.undoEntries(event.id, event.removed)
            is Event.PlaylistsDeleted -> viewModel.undoPlaylists(event.removed)
            else -> Unit
        }
    }
}
