package com.fahadali.onemusic.ui.library

import android.view.View
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.RecyclerView
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.DownloadMenus
import com.fahadali.onemusic.ui.library.delete.SongDeletion
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListView
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.Event
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.SelectionAction
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.library.list.ListTarget
import com.fahadali.onemusic.ui.library.list.SelectionState
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.youtube.CardActions
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.combine

/**
 * What a library list's page does around its list, the same on a tab and on a detail page: the snackbars (with Undo where it can be
 * undone), the Add to playlist page, deleting and sharing files, a new playlist's page, and selection mode (the rows' check boxes,
 * the toolbar's "N selected", the floating actions; a long press starts it and a drag on from there selects more).
 */
class ListActions(
    private val activity: FragmentActivity,
    private val viewModel: LibraryListViewModel,
    private val listView: LibraryListView,
    private val bar: SelectionBar?,
    private val deletion: SongDeletion,
    owner: LifecycleOwner,
) : SelectionBar.Client {

    init {
        PlaylistNameDialog.listen(activity.supportFragmentManager, viewModel.nameKey, owner, ::onNamed)
    }

    /** Where snackbars go. */
    private val anchor: View get() = listView.list

    override val editMenu: Int
        get() = when (val target = viewModel.target) {
            // What fills itself has nothing to take out or move: it would be back.
            is ListTarget.OfPlaylist -> if (viewModel.fillsItself) R.menu.edit_songs else R.menu.edit_playlist_songs
            is ListTarget.OfTab -> when (target.tab) {
                ListTarget.Tab.ALBUMS, ListTarget.Tab.ARTISTS, ListTarget.Tab.FOLDERS, ListTarget.Tab.GENRES, ListTarget.Tab.COMPOSERS -> R.menu.edit_groups
                ListTarget.Tab.FAVOURITES -> R.menu.edit_playlist_songs
                ListTarget.Tab.PLAYLISTS -> R.menu.edit_playlists
                ListTarget.Tab.TRACKS -> R.menu.edit_songs
            }
            is ListTarget.OfArtistAlbums -> R.menu.edit_groups
            else -> R.menu.edit_songs
        }

    /** Follows the page's selection (call while the page is started). */
    suspend fun follow() {
        combine(viewModel.selection.flow, viewModel.ui) { selected, _ -> selected }.collect(::showSelection)
    }

    private fun showSelection(selected: SelectionState.Selected) {
        if (selected.active) {
            val total = viewModel.model?.selectableIds?.size ?: 0
            bar?.let {
                if (!it.isFor(this)) it.start(this)
                it.update(selected.ids.size, total)
            }
            listView.setSelection(true, selected.ids, viewModel.canReorder)
            bar?.let(::showDownload)
            bar?.let(::showRename)
        } else {
            if (bar?.isFor(this) == true) bar.end()
            listView.setSelection(false, emptySet(), reorder = false)
        }
    }

    /** The page went away: its selection frame goes too (the selection itself is kept for the page made again). */
    fun detach() {
        if (bar?.isFor(this) == true) {
            // The frame ends without ending the selection.
            detaching = true
            bar.end()
            detaching = false
        }
    }

    private var detaching = false

    /** What the selection's download item does now. */
    private var download = DownloadMenus.Selection.NONE

    private val downloads by lazy { DownloadActions(activity) { listView.list } }

    /**
     * The selection's download item: in a list of songs Delete becomes Download (or Remove download) while every song selected is a
     * YouTube Music one; in a playlist or Favourites there is one of its own while any is.
     */
    private fun showDownload(bar: SelectionBar) {
        val menu = bar.menu
        val songs = viewModel.selectedItems().filterIsInstance<LibraryItem.SongRow>().map { it.song }
        val snapshot = activity.graph.downloadsPort.snapshot.value
        menu.findItem(R.id.edit_delete)?.let { delete ->
            download = DownloadMenus.forSelection(songs, snapshot, onlineOnly = true)
            when (download) {
                DownloadMenus.Selection.NONE -> {
                    delete.setTitle(R.string.edit_delete)
                    delete.setIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_delete_outline)
                }
                DownloadMenus.Selection.DOWNLOAD -> {
                    delete.setTitle(R.string.download)
                    delete.setIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_download)
                }
                DownloadMenus.Selection.REMOVE -> {
                    delete.setTitle(R.string.download_remove)
                    delete.setIcon(dev.oneuiproject.oneui.R.drawable.ic_oui_delete_outline)
                }
            }
        }
        menu.findItem(R.id.edit_download)?.let { item ->
            download = DownloadMenus.forSelection(songs, snapshot, onlineOnly = false)
            item.isVisible = download != DownloadMenus.Selection.NONE
            val remove = download == DownloadMenus.Selection.REMOVE
            item.setTitle(if (remove) R.string.download_remove else R.string.download)
            item.setIcon(if (remove) dev.oneuiproject.oneui.R.drawable.ic_oui_delete_outline else dev.oneuiproject.oneui.R.drawable.ic_oui_download)
        }
    }

    /** One of the user's playlists is picked, and nothing else: it can be renamed. */
    private fun onePlaylist(): LibraryItem.PlaylistRow? =
        (viewModel.selectedItems().singleOrNull() as? LibraryItem.PlaylistRow)?.takeIf { it.playlistId != null }

    private fun showRename(bar: SelectionBar) {
        bar.menu.findItem(R.id.edit_rename)?.isVisible = onePlaylist() != null
    }

    private fun rename() {
        val row = onePlaylist() ?: return
        PlaylistNameDialog.rename(activity.supportFragmentManager, viewModel.nameKey, row.playlistId, row.title, viewModel.playlistTitles)
    }

    /** A name dialog of this page's was answered: a new playlist, one that fills itself, or a new name (from the selection or a row's menu). */
    private fun onNamed(said: PlaylistNameDialog.Answer) {
        when {
            said.smart -> SettingsActivity.open(activity, SettingsActivity.Page.SMART_PLAYLIST)
            said.id == null -> viewModel.createPlaylist(said.name)
            else -> {
                viewModel.endSelection()
                viewModel.renamePlaylist(said.id, said.name)
            }
        }
    }

    private fun downloadAction(): SelectionAction? = when (download) {
        DownloadMenus.Selection.NONE -> null
        DownloadMenus.Selection.DOWNLOAD -> SelectionAction.DOWNLOAD
        DownloadMenus.Selection.REMOVE -> SelectionAction.REMOVE_DOWNLOAD
    }

    override fun onEditAction(itemId: Int) {
        if (itemId == R.id.edit_rename) return rename()
        val action = when (itemId) {
            R.id.edit_play -> SelectionAction.PLAY
            R.id.edit_add_to_playlist -> SelectionAction.ADD_TO_PLAYLIST
            R.id.edit_share -> SelectionAction.SHARE
            R.id.edit_delete -> downloadAction() ?: SelectionAction.DELETE
            R.id.edit_download -> downloadAction() ?: return
            R.id.edit_remove ->
                if (viewModel.target == ListTarget.OfTab(ListTarget.Tab.FAVOURITES)) SelectionAction.UNFAVOURITE else SelectionAction.REMOVE
            else -> return
        }
        viewModel.onSelection(action)
    }

    override fun onSelectAll(all: Boolean) = viewModel.selectAll(all)

    override fun onSelectionEnded() {
        if (!detaching) viewModel.endSelection()
    }

    /**
     * The header's Download (Favourites, one of the user's own playlists: [title] its name) was tapped at [anchor]: its YouTube Music
     * songs download together, or (while they come in, once they are here) Cancel or Remove download.
     */
    fun onHeaderDownload(header: LibraryItem.Header, anchor: View, title: String) {
        val key = header.download ?: return
        val graph = activity.graph
        val marks = DownloadMarks.of(graph.downloadsPort.snapshot.value, graph.downloadsPort.progress.value)
        val state = DownloadMarks.page(marks, key, header.downloadSongs)
        val songs = viewModel.downloadSongs()
        val kind = if (key == DownloadCollection.FAVORITES_ID) DownloadCollection.KIND_FAVORITES else DownloadCollection.KIND_LOCAL_PLAYLIST
        downloads.page(state, DownloadCollection(id = key, title = title, thumbnailUrl = songs.firstOrNull()?.thumbnailUrl, kind = kind), songs, anchor)
    }

    /** A row was long-pressed: selection mode starts with it, and a drag on selects more. */
    fun onLongPress(item: LibraryItem): Boolean {
        if (!LibraryItem.selectable(item)) return false
        viewModel.startSelection(item.id)
        listView.startDragSelect(item.id)
        return true
    }

    fun onToggle(item: LibraryItem) = viewModel.toggleSelected(item.id)

    fun onStartDrag(holder: RecyclerView.ViewHolder) = listView.startDrag(holder)

    /** Shows [event]: a snackbar (Undo where it can be undone), the Add to playlist page, the system's delete dialog, the share sheet. */
    fun onEvent(event: Event, menus: LibraryMenus?) {
        when (event) {
            is Event.AddToPlaylist ->
                AddToPlaylistActivity.open(activity, event.songs, favourites = viewModel.target != ListTarget.OfTab(ListTarget.Tab.FAVOURITES))
            is Event.Delete -> deletion.delete(event.songs.mapNotNull { song -> song.localUri?.let(android.net.Uri::parse) })
            is Event.Share -> share(activity, event.songs)
            is Event.PlaylistCreated -> DetailFragment.open(activity, event.id)
            is Event.Download -> downloads.download(event.songs, event.collection)
            is Event.RemoveDownloads -> downloads.confirmRemove(event.ids)
            else -> {
                val text = LibrarySnackbars.text(activity, event) ?: return
                val undoable = LibrarySnackbars.undoable(event)
                val snack = Snackbar.make(anchor, text, if (undoable) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
                if (undoable) snack.setAction(R.string.queue_undo) { LibrarySnackbars.undo(viewModel, event) }
                snack.aboveFloating(anchor).show()
            }
        }
    }

    /** A deletion ended: how many files went (the library reads the phone again). */
    fun onDeleted(deleted: Int, failed: Int) {
        if (deleted > 0) activity.graph.librarySource.refresh()
        val text = when {
            deleted > 0 -> activity.resources.getQuantityString(R.plurals.songs_deleted_count, deleted, deleted)
            failed > 0 -> activity.getString(R.string.delete_failed)
            else -> return
        }
        anchor.snack(text)
    }

    /** New playlist: named in a dialog, then made (its page opens); or one that fills itself, from its own page. */
    fun newPlaylist() = PlaylistNameDialog.create(
        activity.supportFragmentManager, viewModel.nameKey, viewModel.playlistTitles, activity.getString(R.string.playlist_default_name), smart = true,
    )

    companion object {
        /** Files as files, YouTube Music songs as their links. A mix goes as files, and says which songs are not among them. */
        fun share(activity: FragmentActivity, songs: List<Song>) {
            val (files, online) = songs.partition { it.localUri != null }
            if (files.isEmpty()) {
                CardActions(activity, "").share(online.joinToString("\n") { CardActions.linkOf(it) }, online.first().title)
                return
            }
            LibraryMenus.share(activity, files)
            if (online.isNotEmpty()) {
                Toast.makeText(activity, activity.resources.getQuantityString(R.plurals.share_left_out, online.size, online.size), Toast.LENGTH_LONG).show()
            }
        }
    }
}
