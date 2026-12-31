package com.fahadali.onemusic.ui.youtube

import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.Menu
import android.view.View
import android.view.MenuItem
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.QueueAddResult
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.UiState
import com.fahadali.onemusic.engine.youtube.pages.OnlineTarget
import com.fahadali.onemusic.engine.youtube.pages.PageState
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.common.aboveFloating
import com.fahadali.onemusic.ui.library.AddToPlaylistActivity
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PinItem
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shell.openPage
import com.fahadali.onemusic.engine.download.DownloadCollection
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.downloads.DownloadMarks
import com.fahadali.onemusic.ui.downloads.DownloadMenus
import com.fahadali.onemusic.ui.library.RowMenu
import com.fahadali.onemusic.ui.library.SongDetailsActivity
import com.fahadali.onemusic.ui.library.SongPages
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * A YouTube Music card's menu (long press, or a row's More options), One UI's popup at the card: Play next, Add to queue, Add to
 * playlist (the playlists on this phone), Go to album, Go to artist, Share and Details. Items that do not apply are left out: Go to
 * album where the card does not say its album, Add to playlist for a page. A song's menu starts with Start radio. A song, album or
 * playlist offers Download (Remove download once it is here, Cancel download while it comes in).
 */
class CardActions(private val activity: FragmentActivity, private val queueTitle: String) {

    /** One more item for a menu ([CardActions.show]): an owned playlist's Remove from playlist, the queue's Remove from queue. */
    class Extra(val id: Int, val title: Int, val run: () -> Unit)

    /**
     * Play next ([next]) and Add to queue ([last], called [lastTitle]) for a song that stands in the queue already: the queue moves its
     * row, where the menu would add the song. Null: left out, there is nowhere to move it.
     */
    class Queued(val next: (() -> Unit)?, val last: (() -> Unit)?, val lastTitle: Int)

    /** [card]'s menu at [anchor] (with [extras] at its end; [queued] for a song of the queue); false when the card has none. */
    fun show(card: ShelfCard, anchor: View, extras: List<Extra> = emptyList(), queued: Queued? = null): Boolean {
        val song = card.song
        val page = (card.target as? CardTarget.Page)?.target
        val kept = (card.target as? CardTarget.Kept)?.key
        if (kept != null) return keptMenu(card, kept, anchor)
        if (song == null && page == null) return false
        val menu = PopupMenu(activity, anchor).menu
        val playsSongs = song != null || page?.kind == BrowseType.ALBUM || page?.kind == BrowseType.PLAYLIST
        if (song != null) menu.add(Menu.NONE, R.id.menu_start_radio, 0, R.string.menu_start_radio)
        if (playsSongs) {
            if (queued == null || queued.next != null) menu.add(Menu.NONE, R.id.menu_play_next, 0, R.string.menu_play_next)
            if (queued == null || queued.last != null) menu.add(Menu.NONE, R.id.menu_add_to_queue, 1, queued?.lastTitle ?: R.string.menu_add_to_queue)
        }
        if (song != null) menu.add(Menu.NONE, R.id.menu_add_to_playlist, 2, R.string.menu_add_to_playlist)
        // A song on this phone leads to the library's pages, and shares its file.
        val pages = song?.let(::SongPages)
        val onPhone = song != null && !song.isOnline()
        if (pages?.hasAlbum == true) menu.add(Menu.NONE, R.id.menu_go_to_album, 3, R.string.menu_go_to_album)
        if (pages?.hasArtist == true) menu.add(Menu.NONE, R.id.menu_go_to_artist, 4, R.string.menu_go_to_artist)
        if (!onPhone || song?.localUri != null) menu.add(Menu.NONE, R.id.menu_share, 5, R.string.menu_share)
        menu.add(Menu.NONE, R.id.menu_details, 6, R.string.menu_details)
        val download = downloadItem(song, page)
        download?.let { menu.add(Menu.NONE, R.id.menu_download, 5, it.title) }
        val pin = page?.let { PinItem.add(menu, 5, activity, it.browseId) }
        extras.forEachIndexed { i, extra -> menu.add(Menu.NONE, extra.id, 10 + i, extra.title) }
        val pick: (MenuItem) -> Unit = { item ->
            extras.firstOrNull { it.id == item.itemId }?.run?.invoke()
            when (item.itemId) {
                R.id.menu_start_radio -> song?.let { Radio.start(activity, it, anchor) }
                R.id.menu_pin -> if (page != null) pin?.toggle { Pin(page.browseId, card.title, card.line, card.art, online = true, round = page.kind == BrowseType.ARTIST) }
                R.id.menu_play_next -> if (queued != null) queued.next?.invoke() else queue(card, next = true)
                R.id.menu_add_to_queue -> if (queued != null) queued.last?.invoke() else queue(card, next = false)
                R.id.menu_add_to_playlist -> song?.let { AddToPlaylistActivity.open(activity, listOf(it)) }
                R.id.menu_go_to_album -> activity.lifecycleScope.launch { pages?.album(activity)?.let(activity::openPage) }
                R.id.menu_go_to_artist -> activity.lifecycleScope.launch { pages?.artist(activity)?.let(activity::openPage) }
                R.id.menu_share -> if (onPhone && song != null) LibraryMenus.share(activity, listOf(song)) else share(card)
                R.id.menu_details -> if (onPhone) activity.lifecycleScope.launch { pages?.let { LibraryMenus.details(activity, it.known(activity)) } } else details(card)
                R.id.menu_download -> download(card, download, anchor)
            }
        }
        RowMenu.show(activity, anchor, menu, pick)
        return true
    }

    /** A pinned page of the phone's own music: its More options are on the page; here it can be unpinned. */
    private fun keptMenu(card: ShelfCard, key: String, anchor: View): Boolean {
        val menu = PopupMenu(activity, anchor).menu
        val pin = PinItem.add(menu, 0, activity, key)
        RowMenu.show(activity, anchor, menu) {
            pin.toggle { Pin(key, card.title, card.line, card.art, round = card.kind == CardKind.CIRCLE) }
        }
        return true
    }

    /** The card's download item: a YouTube Music song's, or an album's or playlist's; none for an artist or a song on the phone. */
    private fun downloadItem(song: Song?, page: OnlineTarget?): DownloadMenus.Item? {
        val snapshot = activity.graph.downloadsPort.snapshot.value
        if (song != null) return DownloadMenus.forSong(song, snapshot)
        if (page == null || (page.kind != BrowseType.ALBUM && page.kind != BrowseType.PLAYLIST)) return null
        return DownloadMenus.forCollection(DownloadMarks.of(snapshot, emptyMap()).collection(page.browseId))
    }

    private fun download(card: ShelfCard, item: DownloadMenus.Item?, anchor: View) {
        val downloads = DownloadActions(activity) { anchor.rootView.findViewById(android.R.id.content) }
        val song = card.song
        if (song != null) {
            when (item) {
                DownloadMenus.Item.DOWNLOAD -> downloads.download(listOf(song))
                DownloadMenus.Item.REMOVE -> downloads.confirmRemove(setOf(song.videoId))
                DownloadMenus.Item.CANCEL -> downloads.cancel(setOf(song.videoId))
                null -> Unit
            }
            return
        }
        val target = (card.target as? CardTarget.Page)?.target ?: return
        when (item) {
            DownloadMenus.Item.DOWNLOAD -> activity.lifecycleScope.launch {
                val songs = songsOf(target)
                val kind = if (target.kind == BrowseType.ALBUM) DownloadCollection.KIND_ALBUM else DownloadCollection.KIND_PLAYLIST
                val collection = DownloadCollection(target.browseId, card.title, card.subtitle.ifBlank { null }, card.art, kind)
                downloads.download(songs, collection)
            }
            DownloadMenus.Item.REMOVE -> downloads.confirmRemoveCollection(target.browseId)
            DownloadMenus.Item.CANCEL -> downloads.cancelCollection(target.browseId)
            null -> Unit
        }
    }

    /** Adds the card's song, or the songs of its album or playlist, after the one playing ([next]) or at the end of the queue. */
    private fun queue(card: ShelfCard, next: Boolean) {
        val graph = activity.graph
        val source = QueueSource(queueTitle, PlaybackSourceType.HOME)
        activity.lifecycleScope.launch {
            val song = card.song
            val added = if (song != null) {
                graph.playbackActions.addToQueue(song, next, source) != QueueAddResult.FAILED
            } else {
                val target = (card.target as? CardTarget.Page)?.target ?: return@launch
                val songs = songsOf(target)
                if (songs.isEmpty()) false else !graph.playbackActions.addAllToQueue(songs, next, source).failed
            }
            tellQueued(added, next)
        }
    }

    /** [songs] into the queue together, after the one playing ([next]) or at its end. */
    fun queue(songs: List<Song>, next: Boolean) {
        if (songs.isEmpty()) return
        activity.lifecycleScope.launch {
            val source = QueueSource(queueTitle, PlaybackSourceType.HOME)
            tellQueued(!activity.graph.playbackActions.addAllToQueue(songs, next, source).failed, next)
        }
    }

    private fun tellQueued(added: Boolean, next: Boolean) {
        val message = when {
            !added -> R.string.ytm_queue_failed
            next -> R.string.ytm_queued_next
            else -> R.string.ytm_queued
        }
        val page = activity.findViewById<View>(android.R.id.content)
        Snackbar.make(page, message, Snackbar.LENGTH_SHORT)
            .apply { if (added) setAction(R.string.queue_view) { QueueActivity.open(activity) } }
            .aboveFloating(page)
            .show()
    }

    /** The first page of songs of an album or playlist (none when it cannot be had now). */
    private suspend fun songsOf(target: OnlineTarget): List<Song> {
        val state = activity.graph.onlinePages.open(target).first { it !is PageState.Loading && !(it is PageState.Ready && it.page.songs is UiState.Loading) }
        val songs = (state as? PageState.Ready)?.page?.songs
        return (songs as? UiState.Success)?.data.orEmpty()
    }

    private fun share(card: ShelfCard) = share(linkOf(card), card.title)

    /** Shares [link] (a YouTube Music address) through the system's share sheet. */
    fun share(link: String?, title: String) {
        link ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link).putExtra(Intent.EXTRA_TITLE, title)
        try {
            activity.startActivity(Intent.createChooser(send, activity.getString(R.string.ytm_share_chooser)))
        } catch (_: ActivityNotFoundException) {
            Unit
        }
    }

    /** The card's Details, on a page of their own. */
    fun details(card: ShelfCard) {
        val kind = when (val target = card.target) {
            is CardTarget.Play -> if (target.song.isVideo) R.string.card_kind_video else R.string.card_kind_song
            is CardTarget.Page -> when (target.target.kind) {
                BrowseType.ALBUM -> R.string.card_kind_album
                BrowseType.ARTIST -> R.string.card_kind_artist
                else -> R.string.card_kind_playlist
            }
            else -> return
        }
        SongDetailsActivity.open(activity, card.title, detailsArtist(card).orEmpty(), card.art, listOf(R.string.ytm_details_kind to activity.getString(kind)))
    }

    companion object {
        private const val SITE = "https://music.youtube.com"

        /**
         * Details' Artist line: a song's or video's artist, an album's (its line is "Album • Artist • 2024"); none for a playlist (its
         * line names its owner and size) or an artist.
         */
        fun detailsArtist(card: ShelfCard): String? = when (val target = card.target) {
            is CardTarget.Play -> target.song.artist.ifBlank { null }
            is CardTarget.Page -> if (target.target.kind != BrowseType.ALBUM) {
                null
            } else {
                val parts = card.subtitle.split(" • ").map { it.trim() }.filter { it.isNotEmpty() }
                (if (parts.size > 1) parts[1] else parts.firstOrNull())
            }
            else -> null
        }
        /** The YouTube Music address of a page. */
        fun linkOf(target: OnlineTarget): String? = linkOf(ShelfCard("", com.fahadali.onemusic.ui.shelf.CardKind.SQUARE, "", "", null, CardTarget.Page(target)))

        /** The YouTube Music address of [song]. */
        fun linkOf(song: Song): String = "$SITE/watch?v=${song.videoId}"

        /** The YouTube Music address of [card]'s song or page. */
        fun linkOf(card: ShelfCard): String? = when (val target = card.target) {
            is CardTarget.Play -> "$SITE/watch?v=${target.song.videoId}"
            is CardTarget.Page -> {
                val id = target.target.browseId
                when {
                    id.startsWith("VL") -> "$SITE/playlist?list=${id.removePrefix("VL")}"
                    id.startsWith("PL") || id.startsWith("OLAK") -> "$SITE/playlist?list=$id"
                    id.startsWith("UC") -> "$SITE/channel/$id"
                    else -> "$SITE/browse/$id"
                }
            }
            else -> null
        }
    }
}
