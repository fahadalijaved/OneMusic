package com.fahadali.onemusic.ui.player.now

import android.content.Intent
import android.net.Uri
import android.view.Menu
import android.view.View
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultCaller
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.forEach
import androidx.lifecycle.lifecycleScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.browse.BrowsePageFragment
import com.fahadali.onemusic.ui.common.SubPages
import com.fahadali.onemusic.ui.common.MenuValue
import com.fahadali.onemusic.ui.common.snack
import com.fahadali.onemusic.ui.downloads.DownloadActions
import com.fahadali.onemusic.ui.downloads.DownloadMenus
import com.fahadali.onemusic.ui.library.SetAsActivity
import com.fahadali.onemusic.ui.library.SongPages
import com.fahadali.onemusic.ui.library.delete.SongDeletion
import com.fahadali.onemusic.ui.library.edit.EditSongActivity
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.oneui95.PopupMenu
import com.fahadali.onemusic.ui.player.lyrics.LyricsOffsetSheet
import com.fahadali.onemusic.ui.player.lyrics.LyricsSourceSheet
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shell.openPage
import com.fahadali.onemusic.ui.youtube.CardActions
import com.fahadali.onemusic.ui.youtube.Radio
import kotlinx.coroutines.launch

/**
 * Now Playing's More options, as One UI 9.5's player has them: a popup menu at its button. It holds what the song can do (radio, its album
 * and artist, where it is played from, download, share, details) and what the player can (sleep timer, play speed), with the lyrics' and
 * the queue's own while they show. After a name stands what it is set to, where that is anything ("Play speed 1.5x"). Items that do not
 * apply are left out, and what belongs together is behind one item ([Group]), so that the menu stays short.
 */
class NowPlayingMenu(
    private val activity: AppCompatActivity,
    private val viewModel: NowPlayingViewModel,
    private val lyrics: NowPlayingLyrics,
    private val queue: NowPlayingQueue,
    /** The player's page: messages show on it, not on the screen under it. */
    private val page: View,
) {
    /** Items that one [entry] stands for; it opens them in a popup of their own, in the menu's place. */
    enum class Group(val entry: Int, val items: Set<Int>) {
        GO(R.id.np_menu_go, setOf(R.id.np_menu_album, R.id.np_menu_artist, R.id.np_menu_source, R.id.np_menu_related)),
        LYRICS(R.id.np_menu_lyrics, setOf(R.id.np_menu_lyrics_timing, R.id.np_menu_lyrics_source, R.id.np_menu_lyrics_translate, R.id.np_menu_lyrics_share)),
    }

    /** [only]: that group's items instead of the menu. */
    fun open(anchor: View, song: Song?, only: Group? = null) {
        val popup = PopupMenu(activity, anchor)
        popup.menuInflater.inflate(R.menu.now_playing, popup.menu)
        val download = fill(popup.menu, song, only)
        popup.setOnMenuItemClickListener { picked ->
            val group = Group.entries.firstOrNull { it.entry == picked.itemId }
            // Once this one has begun to close.
            if (group != null) anchor.post { if (anchor.isAttachedToWindow) open(anchor, song, group) } else pick(picked.itemId, song, download)
            true
        }
        popup.show()
    }

    /** Leaves in [menu] what applies to [song] now, each with what it is set to. Returns what its download item does. */
    fun fill(menu: Menu, song: Song?, only: Group? = null): DownloadMenus.Item? {
        val download = song?.let { DownloadMenus.forSong(it, activity.graph.downloadsPort.snapshot.value) }
        fun show(id: Int, shown: Boolean) = menu.findItem(id).setVisible(shown)
        val pages = song?.let(::SongPages)
        show(R.id.np_menu_album, pages?.hasAlbum == true)
        show(R.id.np_menu_artist, pages?.hasArtist == true)
        show(R.id.np_menu_source, pages?.source() != null)
        value(menu, R.id.np_menu_source, song?.playbackSource)
        download?.let { menu.findItem(R.id.np_menu_download).setTitle(it.title) }
        show(R.id.np_menu_delete, song?.localUri != null)
        show(R.id.np_menu_set_as, song != null && SetAsActivity.takes(song))
        show(R.id.np_menu_edit, song != null && EditSongActivity.takes(song))

        val timer = viewModel.sleepTimer
        val left = timer.remainingMs()
        value(
            menu, R.id.np_menu_sleep_timer,
            when {
                timer.afterTrack.value -> activity.getString(R.string.menu_value_after_song)
                timer.tracksLeft.value != null -> timer.tracksLeft.value!!.let { activity.resources.getQuantityString(R.plurals.queue_song_count, it, it) }
                timer.afterQueue.value -> activity.getString(R.string.menu_value_after_queue)
                left != null -> PlayerTime.format(left)
                else -> null
            },
        )
        val party = activity.graph.party.state.value
        // Everyone in a session hears it at the same speed, and a TV plays songs at their own.
        if (party.inParty) value(menu, R.id.np_menu_together, activity.resources.getQuantityString(R.plurals.listen_together_people, party.members.size, party.members.size))
        value(menu, R.id.np_menu_play_speed, viewModel.speed.value.takeIf { it != 1f }?.let { PlaySpeedSheet.label(activity, it) })

        menu.setGroupVisible(R.id.np_menu_group_lyrics, lyrics.menuShown)
        show(R.id.np_menu_lyrics_share, lyrics.canShare)
        value(menu, R.id.np_menu_lyrics_translate, if (activity.graph.settings[Keys.LYRICS_TRANSLATE]) activity.getString(R.string.menu_value_on) else null)
        menu.setGroupVisible(R.id.np_menu_group_queue, queue.on)
        menu.findItem(R.id.np_menu_queue_clear).isEnabled = queue.canClear
        val settings = activity.graph.settings
        val pinned = if (settings[Keys.PLAYER_ACTIONS]) PlayerAction.buttons(settings) else emptyList()
        val hidden = settings[Keys.PLAYER_MENU_HIDDEN]
        for (action in PlayerAction.entries) {
            val shown = action !in pinned && action.key !in hidden && (!viewModel.state.value.spotify || action.supportsConnect)
            if (action.fromMenu) {
                show(action.id, shown && available(action.id, song, download))
            } else if (shown && only == null) {
                val button = page.findViewById<View>(action.id)
                menu.add(Menu.NONE, action.id, Menu.NONE, button.contentDescription ?: activity.getString(action.title))
                    .isEnabled = button.isEnabled
            }
        }
        gather(menu, only)
        return download
    }

    /** Puts what belongs together behind its group's item, where there is more than one of it; or leaves only one group's items. */
    private fun gather(menu: Menu, only: Group?) {
        if (only != null) return menu.forEach { if (it.itemId !in only.items) it.isVisible = false }
        for (group in Group.entries) {
            val there = group.items.map(menu::findItem).filter { it.isVisible }
            menu.findItem(group.entry).isVisible = there.size > 1
            if (there.size > 1) there.forEach { it.isVisible = false }
        }
    }

    /** [value] after the item's name, small and grey; null or blank: the name alone. */
    private fun value(menu: Menu, id: Int, value: String?) {
        val item = menu.findItem(id)
        item.title = MenuValue.title(activity, item.title ?: return, value)
    }

    private fun available(id: Int, song: Song?, download: DownloadMenus.Item?) = when (id) {
        R.id.np_menu_radio, R.id.np_menu_details, R.id.np_menu_share -> song != null && (song.localUri != null || song.isOnline())
        R.id.np_menu_related -> song?.isOnline() == true
        R.id.np_menu_download -> download != null
        R.id.np_menu_play_speed -> !activity.graph.party.state.value.inParty && !activity.graph.cast.away
        else -> true
    }

    fun updateShortcuts(song: Song?) {
        val download = song?.let { DownloadMenus.forSong(it, activity.graph.downloadsPort.snapshot.value) }
        for (action in PlayerAction.menuActions) {
            val button = page.findViewById<View>(action.id)
            if (button.visibility != View.VISIBLE) continue
            button.isEnabled = available(action.id, song, download)
            button.alpha = if (button.isEnabled) 1f else 0.38f
            if (action == PlayerAction.DOWNLOAD) button.contentDescription = activity.getString(download?.title ?: action.title)
        }
    }

    fun pickShortcut(id: Int, song: Song?) {
        val download = song?.let { DownloadMenus.forSong(it, activity.graph.downloadsPort.snapshot.value) }
        if (available(id, song, download)) pick(id, song, download)
    }

    private fun pick(item: Int, song: Song?, download: DownloadMenus.Item?) {
        val sheets = activity.supportFragmentManager
        when (item) {
            R.id.np_menu_customise -> SettingsActivity.open(activity, SettingsActivity.Page.PLAYER, SubPages.Place.END)
            R.id.np_queue, R.id.np_lyrics, R.id.np_favourite, R.id.np_output, R.id.np_add -> page.findViewById<View>(item).performClick()
            R.id.np_menu_lyrics_timing -> LyricsOffsetSheet().show(sheets, LyricsOffsetSheet.TAG)
            R.id.np_menu_lyrics_source -> LyricsSourceSheet().show(sheets, LyricsSourceSheet.TAG)
            R.id.np_menu_lyrics_translate -> lyrics.toggleTranslation()
            R.id.np_menu_lyrics_share -> lyrics.startPicking()
            R.id.np_menu_queue_open -> QueueActivity.open(activity)
            R.id.np_menu_queue_clear -> queue.clear()
            R.id.np_menu_sleep_timer -> SleepTimerSheet.show(activity)
            R.id.np_menu_together -> SettingsActivity.open(activity, SettingsActivity.Page.LISTEN_TOGETHER, SubPages.Place.MIDDLE)
            R.id.np_menu_settings -> SubPages.open(activity, Intent(activity, SettingsActivity::class.java), SubPages.Place.END)
            R.id.np_menu_play_speed -> PlaySpeedSheet().show(sheets, PlaySpeedSheet.TAG)
            else -> song?.let { onSong(item, it, download) }
        }
    }

    private fun onSong(item: Int, song: Song, download: DownloadMenus.Item?) {
        when (item) {
            R.id.np_menu_radio -> Radio.start(activity, song, page)
            R.id.np_menu_related -> BrowsePageFragment.openRelated(activity, song)
            R.id.np_menu_album -> activity.lifecycleScope.launch { SongPages(song).album(activity)?.let(activity::openPage) }
            R.id.np_menu_artist -> activity.lifecycleScope.launch { SongPages(song).artist(activity)?.let(activity::openPage) }
            R.id.np_menu_source -> SongPages(song).source()?.let(activity::openPage)
            R.id.np_menu_download -> download(song, download)
            R.id.np_menu_share -> if (song.isOnline()) CardActions(activity, song.title).share(CardActions.linkOf(cardOf(song)), song.title)
            else LibraryMenus.share(activity, listOf(song))
            R.id.np_menu_edit -> EditSongActivity.open(activity, song)
            R.id.np_menu_set_as -> SetAsActivity.open(activity, song)
            R.id.np_menu_delete -> song.localUri?.let { deletion.delete(listOf(Uri.parse(it))) }
            R.id.np_menu_details -> if (song.isOnline()) CardActions(activity, song.title).details(cardOf(song)) else LibraryMenus.details(activity, song)
        }
    }

    /** Made with the page, which may be after the screen has started: the answers of the system's dialogs come by the screen's registry. */
    private val deletion = SongDeletion(
        object : ActivityResultCaller {
            private var made = 0
            override fun <I, O> registerForActivityResult(contract: ActivityResultContract<I, O>, callback: ActivityResultCallback<O>) =
                activity.activityResultRegistry.register("now_playing:delete:${made++}", contract, callback)

            override fun <I, O> registerForActivityResult(contract: ActivityResultContract<I, O>, registry: ActivityResultRegistry, callback: ActivityResultCallback<O>) =
                registry.register("now_playing:delete:${made++}", contract, callback)
        },
        { activity },
    ) { deleted, failed ->
        if (deleted > 0) {
            activity.graph.librarySource.refresh()
            page.snack(activity.resources.getQuantityString(R.plurals.songs_deleted_count, deleted, deleted))
        } else if (failed > 0) page.snack(R.string.delete_failed)
    }

    private fun download(song: Song, item: DownloadMenus.Item?) {
        val downloads = DownloadActions(activity) { page }
        when (item) {
            DownloadMenus.Item.DOWNLOAD -> downloads.download(listOf(song))
            DownloadMenus.Item.REMOVE -> downloads.confirmRemove(setOf(song.videoId))
            DownloadMenus.Item.CANCEL -> downloads.cancel(setOf(song.videoId))
            null -> Unit
        }
    }

    private fun cardOf(song: Song) =
        ShelfCard("song:${song.videoId}", CardKind.SQUARE, song.title, song.artist, song.thumbnailUrl, CardTarget.Play(song))
}
