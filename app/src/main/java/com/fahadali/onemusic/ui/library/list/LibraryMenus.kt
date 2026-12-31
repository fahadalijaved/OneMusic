package com.fahadali.onemusic.ui.library.list

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import android.view.Menu
import android.view.View
import android.view.MenuItem
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.library.PlaylistNameDialog
import com.fahadali.onemusic.ui.oneui95.OneDialog
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.AlbumSort
import com.fahadali.onemusic.engine.library.ArtistSort
import com.fahadali.onemusic.engine.library.FavouriteSort
import com.fahadali.onemusic.engine.library.FolderSort
import com.fahadali.onemusic.engine.library.GenreSort
import com.fahadali.onemusic.engine.library.GroupKind
import com.fahadali.onemusic.engine.library.LibraryGroup
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.OwnOrder
import com.fahadali.onemusic.engine.library.PlaylistSort
import com.fahadali.onemusic.engine.library.SortKey
import com.fahadali.onemusic.engine.library.TrackSort
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.settings.FavouriteFilters
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.open.HomeShortcuts
import com.fahadali.onemusic.ui.detail.PageAddress
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.DownloadMenus
import com.fahadali.onemusic.ui.library.edit.EditSongActivity
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PinItem
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shell.openPage
import com.fahadali.onemusic.ui.youtube.CardActions
import com.fahadali.onemusic.ui.youtube.Radio
import com.fahadali.onemusic.ui.library.RowMenu
import com.fahadali.onemusic.ui.library.SetAsActivity
import com.fahadali.onemusic.ui.library.SongDetailsActivity
import com.fahadali.onemusic.ui.library.SongPages
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/**
 * The menus of a library list: a row's More options ([RowMenu]), the sort menu, and what their items open
 * (a song's details, the share sheet, the confirmation before a folder is hidden). Items that do not apply are left out, not greyed:
 * Go to album on that album's own page, for one.
 *
 * [pageKey]: the album, artist or folder page the list is on, if any.
 */
class LibraryMenus(
    private val activity: Activity,
    private val viewModel: LibraryListViewModel,
    private val pageKey: String? = null,
) {

    /** The More options of [item], at [anchor]. */
    fun showMore(item: LibraryItem, anchor: View) {
        when (item) {
            is LibraryItem.SongRow -> songMenu(item, anchor)
            is LibraryItem.GroupRow -> groupMenu(item.group, anchor)
            is LibraryItem.Tile -> groupMenu(item.group, anchor)
            is LibraryItem.PlaylistRow -> if (item.online != null) onlinePlaylistMenu(item, anchor) else playlistMenu(item, anchor)
            else -> Unit
        }
    }

    private fun songMenu(row: LibraryItem.SongRow, anchor: View) {
        val song = row.song
        val menu = PopupMenu(activity, anchor).menu
        val onPhone = !row.missing
        val inPlaylist = viewModel.target is ListTarget.OfPlaylist && row.entryId != null && !viewModel.fillsItself
        // A song's radio: a YouTube Music track's own, or (a file) its matched track's.
        if (onPhone && activity is FragmentActivity) menu.add(Menu.NONE, R.id.menu_start_radio, 0, R.string.menu_start_radio)
        if (onPhone) {
            menu.add(Menu.NONE, R.id.menu_play_next, 0, R.string.menu_play_next)
            menu.add(Menu.NONE, R.id.menu_add_to_queue, 1, R.string.menu_add_to_queue)
        }
        val favourite = viewModel.isFavourite(row)
        menu.add(Menu.NONE, R.id.menu_favourite, 2, if (favourite) R.string.menu_remove_from_favourites else R.string.menu_add_to_favourites)
        if (onPhone) menu.add(Menu.NONE, R.id.menu_add_to_playlist, 3, R.string.menu_add_to_playlist)
        if (inPlaylist) menu.add(Menu.NONE, R.id.menu_remove_from_playlist, 9, R.string.menu_remove_from_playlist)
        // A YouTube Music track's album and artist are YouTube Music's pages, and its link is what is shared; it has no file to delete.
        val online = song.isOnline()
        val pages = SongPages(song)
        val onItsAlbum = !online && LibraryGroups.albumKeyOf(song) == pageKey
        val onItsArtist = !online && LibraryGroups.artistKey(LibraryGroups.artistOf(song)) == pageKey
        if (onPhone && pages.hasAlbum && !onItsAlbum) menu.add(Menu.NONE, R.id.menu_go_to_album, 5, R.string.menu_go_to_album)
        if (onPhone && pages.hasArtist && !onItsArtist) menu.add(Menu.NONE, R.id.menu_go_to_artist, 6, R.string.menu_go_to_artist)
        if (onPhone && (song.localUri != null || online)) menu.add(Menu.NONE, R.id.menu_share, 7, R.string.menu_share)
        if (onPhone && SetAsActivity.takes(song)) menu.add(Menu.NONE, R.id.menu_set_as, 7, R.string.menu_set_as)
        if (onPhone && EditSongActivity.takes(song)) menu.add(Menu.NONE, R.id.menu_edit_song, 8, R.string.menu_edit_song)
        if (onPhone && song.localUri != null) menu.add(Menu.NONE, R.id.menu_delete, 10, R.string.menu_delete)
        if (!online) menu.add(Menu.NONE, R.id.menu_details, 8, R.string.menu_details)
        // A YouTube Music track: Download, or Remove download / Cancel download as its download stands (never a file on the phone).
        val download = if (onPhone && activity is FragmentActivity) DownloadMenus.forSong(song, activity.graph.downloadsPort.snapshot.value) else null
        download?.let { menu.add(Menu.NONE, R.id.menu_download, 4, it.title) }
        val pick: (MenuItem) -> Unit = {
            when (it.itemId) {
                R.id.menu_start_radio -> (activity as? FragmentActivity)?.let { Radio.start(it, song, anchor) }
                R.id.menu_play_next -> viewModel.addToQueue(song, next = true)
                R.id.menu_add_to_queue -> viewModel.addToQueue(song, next = false)
                R.id.menu_favourite -> viewModel.toggleFavourite(row)
                R.id.menu_add_to_playlist -> viewModel.addToPlaylist(listOf(song))
                R.id.menu_remove_from_playlist -> viewModel.removeFromPlaylist(row)
                R.id.menu_go_to_album -> open { pages.album(activity) }
                R.id.menu_go_to_artist -> open { pages.artist(activity) }
                R.id.menu_share -> if (online) shareLink(song) else share(listOf(song))
                R.id.menu_set_as -> SetAsActivity.open(activity, song)
                R.id.menu_edit_song -> EditSongActivity.open(activity, song)
                R.id.menu_delete -> viewModel.delete(listOf(song))
                R.id.menu_details -> details(activity, song)
                R.id.menu_download -> (activity as? FragmentActivity)?.let { songDownload(it, song, download, anchor) }
            }
        }
        RowMenu.show(activity, anchor, menu, pick)
    }

    /** Opens a page of the song's once it has been found. */
    private fun open(find: suspend () -> PageAddress?) {
        (activity as? FragmentActivity)?.lifecycleScope?.launch { find()?.let(activity::openPage) }
    }

    /** Shares a YouTube Music song's address. */
    private fun shareLink(song: Song) {
        val host = activity as? FragmentActivity ?: return
        val card = ShelfCard("song:${song.videoId}", CardKind.SQUARE, song.title, song.artist, song.thumbnailUrl, CardTarget.Play(song))
        CardActions(host, song.title).share(CardActions.linkOf(card), song.title)
    }

    private fun songDownload(activity: FragmentActivity, song: Song, item: DownloadMenus.Item?, anchor: View) {
        val actions = DownloadActions(activity) { anchor.takeIf { it.isAttachedToWindow } }
        when (item) {
            DownloadMenus.Item.DOWNLOAD -> actions.download(listOf(song))
            DownloadMenus.Item.REMOVE -> actions.confirmRemove(setOf(song.videoId))
            DownloadMenus.Item.CANCEL -> actions.cancel(setOf(song.videoId))
            null -> Unit
        }
    }

    /** A playlist of the account's: its YouTube Music card menu (Play next, Add to queue, Share). */
    private fun onlinePlaylistMenu(row: LibraryItem.PlaylistRow, anchor: View) {
        val activity = activity as? FragmentActivity ?: return
        if (row.unavailable) {
            anchor.snack(R.string.ytm_not_available_offline)
            return
        }
        onlineMenu(row.online ?: return, row.title, row.subtitle, row.arts.firstOrNull(), anchor)
    }

    /** Something of the account's (a playlist, an album, an artist): the menu its YouTube Music card has. */
    private fun onlineMenu(browseId: String, title: String, subtitle: String, art: String?, anchor: View) {
        val activity = activity as? FragmentActivity ?: return
        val card = ShelfCard("card:$browseId", CardKind.SQUARE, title, subtitle, art, CardTarget.Page(OnlineTarget.of(browseId, title, art)))
        CardActions(activity, title).show(card, anchor)
    }

    private fun playlistMenu(row: LibraryItem.PlaylistRow, anchor: View) {
        val menu = PopupMenu(activity, anchor).menu
        menu.add(Menu.NONE, R.id.menu_play, 0, R.string.menu_play)
        menu.add(Menu.NONE, R.id.menu_play_next, 1, R.string.menu_play_next)
        menu.add(Menu.NONE, R.id.menu_add_to_queue, 2, R.string.menu_add_to_queue)
        val id = row.playlistId
        // One of the user's own playlists downloads its YouTube Music songs as a whole (its songs on the phone are offline already).
        val collection = id?.let(DownloadMarks::localPlaylistId)
        val download = if (collection != null && activity is FragmentActivity) {
            DownloadMenus.forCollection(DownloadMarks.of(activity.graph.downloadsPort.snapshot.value, emptyMap()).collection(collection))
        } else {
            null
        }
        download?.let { menu.add(Menu.NONE, R.id.menu_download, 3, it.title) }
        if (id != null) {
            menu.add(Menu.NONE, R.id.menu_rename, 4, R.string.menu_rename)
            menu.add(Menu.NONE, R.id.menu_delete_playlist, 6, R.string.menu_delete_playlist)
        }
        val home = addToHome(menu, 5)
        val pin = PinItem.add(menu, 5, activity, row.key)
        RowMenu.show(activity, anchor, menu) {
            when (it.itemId) {
                R.id.menu_play -> viewModel.act(listOf(row), LibraryListViewModel.SelectionAction.PLAY)
                R.id.menu_play_next -> viewModel.act(listOf(row), LibraryListViewModel.SelectionAction.PLAY_NEXT)
                R.id.menu_add_to_queue -> viewModel.act(listOf(row), LibraryListViewModel.SelectionAction.ADD_TO_QUEUE)
                R.id.menu_rename -> id?.let { key -> PlaylistNameDialog.rename((activity as FragmentActivity).supportFragmentManager, viewModel.nameKey, key, row.title, viewModel.playlistTitles, by = anchor) }
                R.id.menu_delete_playlist -> id?.let { key -> viewModel.deletePlaylists(listOf(key)) }
                R.id.menu_add_to_home -> home?.pin(row.key, row.title, row.arts.firstOrNull())
                R.id.menu_pin -> pin.toggle { Pin(row.key, row.title, row.subtitle, row.arts.firstOrNull()) }
                R.id.menu_download -> when (download) {
                    DownloadMenus.Item.DOWNLOAD -> viewModel.act(listOf(row), LibraryListViewModel.SelectionAction.DOWNLOAD)
                    DownloadMenus.Item.REMOVE -> collection?.let { key -> DownloadActions(activity as FragmentActivity).confirmRemoveCollection(key) }
                    DownloadMenus.Item.CANCEL -> collection?.let { key -> DownloadActions(activity as FragmentActivity).cancelCollection(key) }
                    null -> Unit
                }
            }
        }
    }

    /** Adds "Add to Home screen" where the launcher takes shortcuts; what it does when picked. */
    private fun addToHome(menu: Menu, order: Int): HomePin? {
        val screen = activity as? FragmentActivity ?: return null
        if (!HomeShortcuts.canPin(screen)) return null
        menu.add(Menu.NONE, R.id.menu_add_to_home, order, R.string.menu_add_to_home)
        return HomePin { key, title, cover -> screen.lifecycleScope.launch { HomeShortcuts.pin(screen, key, title, cover) } }
    }

    private fun interface HomePin {
        fun pin(key: String, title: String, cover: String?)
    }

    private fun groupMenu(group: LibraryGroup, anchor: View) {
        group.online?.let { return onlineMenu(it, group.title, group.subtitle.orEmpty(), group.artUri, anchor) }
        val menu = PopupMenu(activity, anchor).menu
        menu.add(Menu.NONE, R.id.menu_play, 0, R.string.menu_play)
        menu.add(Menu.NONE, R.id.menu_play_next, 1, R.string.menu_play_next)
        menu.add(Menu.NONE, R.id.menu_add_to_queue, 2, R.string.menu_add_to_queue)
        menu.add(Menu.NONE, R.id.menu_add_to_playlist, 3, R.string.menu_add_to_playlist)
        if (group.kind == GroupKind.FOLDER && group.path != null) menu.add(Menu.NONE, R.id.menu_hide_folder, 4, R.string.menu_hide_folder)
        val home = addToHome(menu, 5)
        val pin = PinItem.add(menu, 5, activity, group.key)
        menu.add(Menu.NONE, R.id.menu_delete, 6, R.string.menu_delete)
        val songs = activity.resources.getQuantityString(R.plurals.tracks_count, group.songCount, group.songCount)
        val line = listOfNotNull(group.subtitle?.takeIf { it.isNotBlank() }, songs).joinToString(" · ")
        RowMenu.show(activity, anchor, menu) {
            when (it.itemId) {
                R.id.menu_add_to_home -> home?.pin(group.key, group.title, group.artUri)
                R.id.menu_pin -> pin.toggle { Pin(group.key, group.title, line, group.artUri, round = group.kind == GroupKind.ARTIST) }
                R.id.menu_play -> viewModel.playGroup(group)
                R.id.menu_play_next -> viewModel.addToQueue(group, next = true)
                R.id.menu_add_to_queue -> viewModel.addToQueue(group, next = false)
                R.id.menu_add_to_playlist -> viewModel.addToPlaylist(group)
                R.id.menu_delete -> viewModel.delete(group)
                R.id.menu_hide_folder -> confirmHide(group) { viewModel.hideFolder(it) }
            }
        }
    }

    /**
     * The sort menu at [anchor]: the page's sorts (the one in use checked), then Reverse order where the page has it; on Favourites,
     * then "Only songs on this phone" and "Only YouTube Music songs".
     */
    fun showSort(anchor: View) {
        val sorts = sortsOf(viewModel.target)
        val listed = viewModel.target is ListTarget.OfTab || viewModel.target is ListTarget.OfArtistAlbums
        if (sorts.isEmpty() || (!listed && !viewModel.canSort)) return
        val prefs = viewModel.prefsNow
        val popup = PopupMenu(activity, anchor)
        val menu = popup.menu
        sorts.forEachIndexed { i, sort ->
            menu.add(GROUP_SORTS, Menu.FIRST + i, i, ResourceText.sortNameRes(sort)).isChecked = sort.word == prefs.sort
        }
        menu.setGroupCheckable(GROUP_SORTS, true, true)
        if (viewModel.canReverse) {
            menu.add(GROUP_ORDER, R.id.menu_sort_reverse, sorts.size, R.string.sort_reverse).apply {
                isCheckable = true
                isChecked = prefs.reversed
            }
        }
        val favourites = viewModel.target == ListTarget.OfTab(ListTarget.Tab.FAVOURITES)
        val phoneOnly = prefs.filter == FavouriteFilters.PHONE
        val youtubeOnly = prefs.filter == FavouriteFilters.YOUTUBE
        if (favourites) {
            menu.add(GROUP_ORDER, R.id.menu_phone_only, sorts.size + 1, R.string.filter_phone_only).apply {
                isCheckable = true
                isChecked = phoneOnly
            }
            // Signed out the account has no likes to show: the filter is not offered.
            if (viewModel.signedInNow) {
                menu.add(GROUP_ORDER, R.id.menu_youtube_only, sorts.size + 2, R.string.filter_youtube_only).apply {
                    isCheckable = true
                    isChecked = youtubeOnly
                }
            }
        }
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.menu_sort_reverse -> viewModel.setReversed(!prefs.reversed)
                R.id.menu_phone_only -> viewModel.setPhoneOnly(!phoneOnly)
                R.id.menu_youtube_only -> viewModel.setYouTubeOnly(!youtubeOnly)
                else -> sorts.getOrNull(item.itemId - Menu.FIRST)?.let { viewModel.setSort(it.word) }
            }
            true
        }
        popup.show()
    }

    /** Asks before the folder [folder] is hidden; [hide] gets its path. */
    fun confirmHide(folder: LibraryGroup, hide: (String) -> Unit) {
        val path = folder.path ?: return
        OneDialog(activity)
            .setTitle(activity.getString(R.string.hide_folder_title, folder.title))
            .setMessage(R.string.hide_folder_message)
            .setNegativeButton(R.string.queue_cancel, null)
            .setPositiveButton(R.string.hide_folder_confirm) { _, _ -> hide(path) }
            .show()
    }

    /** The system's share sheet with the songs' files. */
    fun share(songs: List<Song>) = share(activity, songs)

    companion object {
        private const val GROUP_SORTS = 1
        private const val GROUP_ORDER = 2

        /** The sorts a page offers, in menu order: a detail page's own order first. */
        fun sortsOf(target: ListTarget): List<SortKey> = when (target) {
            is ListTarget.OfTab -> when (target.tab) {
                ListTarget.Tab.TRACKS -> TrackSort.entries
                ListTarget.Tab.ALBUMS -> AlbumSort.entries
                ListTarget.Tab.ARTISTS -> ArtistSort.entries
                ListTarget.Tab.FOLDERS -> FolderSort.entries
                ListTarget.Tab.GENRES, ListTarget.Tab.COMPOSERS -> GenreSort.entries
                ListTarget.Tab.FAVOURITES -> FavouriteSort.entries
                ListTarget.Tab.PLAYLISTS -> PlaylistSort.entries
            }
            is ListTarget.OfArtistAlbums -> listOf(AlbumSort.YEAR, AlbumSort.NAME)
            is ListTarget.OfSearch -> emptyList()
            else -> listOf(OwnOrder) + TrackSort.entries
        }

        /** What is known about the song's file, on a page of its own. */
        fun details(activity: Activity, song: Song) {
            fun words(value: Int?) = value?.takeIf { it > 0 }?.toString()
            SongDetailsActivity.open(
                activity, song.title, song.artist, song.thumbnailUrl,
                listOf(
                    R.string.details_album to song.albumName,
                    R.string.details_album_artist to song.albumArtist,
                    R.string.details_genre to song.genre,
                    R.string.details_length to song.durationText,
                    R.string.details_year to words(song.year),
                    R.string.details_track to words(song.trackNumber),
                    R.string.details_format to song.localPath?.substringAfterLast('.', "")?.uppercase()?.takeIf { it.length in 1..5 },
                    R.string.details_size to song.sizeBytes?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(activity, it) },
                    R.string.details_location to LibraryGroups.directoryOf(song)?.let(LibraryGroups::readablePath),
                    R.string.details_added to song.localDateAddedSeconds?.takeIf { it > 0 }
                        ?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it * 1000)) },
                ),
            )
        }

        /** The system's share sheet with the files of [songs] (those on the phone). */
        fun share(activity: Activity, songs: List<Song>) {
            val uris = songs.mapNotNull { it.localUri?.toUri() }
            if (uris.isEmpty()) return
            val send = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
            send.setType("audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                activity.startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
                // Nothing on the phone can take it: nothing to do.
            }
        }
    }
}
