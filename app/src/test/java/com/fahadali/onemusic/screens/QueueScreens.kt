package com.fahadali.onemusic.screens

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.session.SessionResult
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackRuntime
import com.fahadali.onemusic.engine.playback.client.PlaybackClient
import com.fahadali.onemusic.engine.playback.client.SessionConnector
import com.fahadali.onemusic.engine.playback.client.SessionLink
import com.fahadali.onemusic.engine.playback.queue.QueueUndoNotice
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.player.queue.QueueActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.MainScope
import org.junit.Assert.assertTrue

/**
 * The queue page on a player that keeps its queue: two songs played, the current one, two added with Play next, then the rest of the
 * Tracks tab. Also with the songs played before shown, with only the current song left, and with the Undo snackbar of a removal.
 */
object QueueScreens {

    /** The made-up songs as a queue: [user] rows after [current] were added by the user, the rest are the Tracks tab's. */
    fun queue(current: Int = 2, user: Int = 2, count: Int = LibraryScreens.songs().size): List<Song> =
        LibraryScreens.songs().take(count).mapIndexed { i, song ->
            song.copy(
                playbackSource = "Tracks",
                queueEntryId = "entry-$i",
                queueTier = if (i in current + 1..current + user) QueueTier.USER_QUEUE else QueueTier.CONTEXT,
            )
        }

    /** A player with a queue that seeks, moves and removes, and remembers what it was asked. */
    class LivePlayer(songs: List<Song>, index: Int, private var playing: Boolean = true) : SimpleBasePlayer(Looper.getMainLooper()) {
        val items: MutableList<MediaItem> = songs.map { it.toMediaItem() }.toMutableList()
        private val uids: MutableList<String> = songs.indices.map { "u$it" }.toMutableList()
        var current = index
            private set
        val log = ArrayList<String>()

        /** What came with each command in [log]. */
        val sent = ArrayList<Bundle>()

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
            .setPlaylist(items.mapIndexed { i, it -> MediaItemData.Builder(uids[i]).setMediaItem(it).setDurationUs(212_000_000).build() })
            .setCurrentMediaItemIndex(current)
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(if (items.isEmpty()) Player.STATE_ENDED else Player.STATE_READY)
            .setContentPositionMs(74_000)
            .build()

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            log += "seek $mediaItemIndex"
            if (mediaItemIndex in items.indices) current = mediaItemIndex
            return Futures.immediateVoidFuture()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            log += if (playWhenReady) "play" else "pause"
            playing = playWhenReady
            return Futures.immediateVoidFuture()
        }

        /** The service took row [index] out (a removal the page is offering to undo). */
        fun removeRow(index: Int) {
            val playingItem = items[current]
            items.removeAt(index)
            uids.removeAt(index)
            current = items.indexOf(playingItem)
            invalidateState()
        }

        override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
            log += "move $fromIndex $newIndex"
            val playingItem = items[current]
            val moved = items.subList(fromIndex, toIndex).toList()
            val movedUids = uids.subList(fromIndex, toIndex).toList()
            repeat(toIndex - fromIndex) { items.removeAt(fromIndex); uids.removeAt(fromIndex) }
            items.addAll(newIndex, moved)
            uids.addAll(newIndex, movedUids)
            current = items.indexOf(playingItem)
            return Futures.immediateVoidFuture()
        }
    }

    /** A session link to [player] whose commands all succeed, remembered in [player]'s log. */
    class LiveLink(override val player: LivePlayer) : SessionLink {
        override val sessionExtras: Bundle = Bundle()
        override fun send(action: String, args: Bundle): ListenableFuture<SessionResult> {
            player.log += "command ${action.substringAfterLast('.')}"
            player.sent += args
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
        override fun release() = Unit
    }

    fun usePlayer(player: LivePlayer) {
        Screens.app().graph.playbackClient = PlaybackClient(SessionConnector { Futures.immediateFuture(LiveLink(player)) }, MainScope())
    }

    private fun open(name: String, seed: () -> Unit, after: (QueueActivity) -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        seed()
        ActivityScenario.launch<QueueActivity>(Intent(Screens.app(), QueueActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settleUntil { Screens.app().graph.playbackClient.snapshot.value.connected }
                Screens.settle(800)
                after(a)
                Screens.settle(600)
                val texts = Screens.texts(a.window.decorView)
                println("SCREENS $name: $texts")
                assertTrue("$name shows the queue: $texts", texts.contains("Queue"))
                Screens.shot(a, name)
            }
        }
    }

    fun playing() = open("queue", { usePlayer(LivePlayer(queue(), 2)) })

    /** Paused, scrolled up to the songs played before (the page itself opens at the song playing now). */
    fun history() = open("queue-history", {
        Screens.app().graph.settings[Keys.SHOW_QUEUE_HISTORY] = true
        usePlayer(LivePlayer(queue(), 2, playing = false))
    }) { a -> a.findViewById<androidx.recyclerview.widget.RecyclerView>(com.fahadali.onemusic.R.id.queue_list).scrollToPosition(0) }

    fun onlyCurrent() = open("queue-only-current", { usePlayer(LivePlayer(queue(current = 0, user = 0, count = 1), 0)) })

    /** The second song of Next in queue was removed: it has left the queue, and the snackbar offers it back. */
    fun undo() {
        val player = LivePlayer(queue(), 2)
        open("queue-undo", { usePlayer(player) }) { a ->
            player.removeRow(4)
            a.graph.runtime[PlaybackRuntime.QUEUE_UNDO_NOTICE] = QueueUndoNotice("t", "${LibraryScreens.songs()[4].title} removed")
        }
    }

    /**
     * Offline: the phone's songs, then YouTube Music songs of which only one is on the phone (whole in the song cache): the others are
     * dimmed, "Not available offline".
     */
    fun offline() = open("queue_offline", {
        val local = queue(current = 1, user = 0, count = 4)
        val online = OnlineFakes.likedSongs().take(5).mapIndexed { i, song ->
            song.copy(playbackSource = "Tracks", queueEntryId = "online-$i", queueTier = QueueTier.CONTEXT)
        }
        OnlineFakes.install(offline = true)
        OfflineFakes.install(cached = listOf(online[2]))
        usePlayer(LivePlayer(local + online, 1))
    })

    /** The queue being edited: check boxes and handles, two songs picked, and what can be done with them. */
    fun editing() = open("queue-editing", { usePlayer(LivePlayer(queue(), 2)) }) { a ->
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(com.fahadali.onemusic.R.id.queue_list)
        val rows = (0 until list.childCount).map(list::getChildAt).filter { it.findViewById<android.view.View>(com.fahadali.onemusic.R.id.queue_more)?.isShown == true }
        assertTrue(rows[2].performLongClick())
        Screens.settle(600)
        rows[4].performClick()
        Screens.settle(600)
    }

    /** Nothing queued: that, and the way to the songs. */
    fun empty() = open("queue-empty", { usePlayer(LivePlayer(emptyList(), 0)) })

    /** A song still to come, its More tapped: its menu, with Remove from queue. */
    fun rowMenu() = open("queue-row-menu", { usePlayer(LivePlayer(queue(), 2)) }) { a ->
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(com.fahadali.onemusic.R.id.queue_list)
        val row = (0 until list.childCount).map(list::getChildAt).last { it.findViewById<android.view.View>(com.fahadali.onemusic.R.id.queue_more)?.isShown == true && it.bottom < list.height * 0.6f }
        assertTrue("its More opens it", row.findViewById<android.view.View>(com.fahadali.onemusic.R.id.queue_more).performClick())
        Screens.settle(600)
    }

    /** A YouTube Music song still to come, its More tapped: the longest menu a queue song has. */
    fun onlineRowMenu() = open("queue-row-menu-online", {
        val local = queue(current = 1, user = 0, count = 3)
        val online = OnlineFakes.likedSongs().take(5).mapIndexed { i, song ->
            song.copy(
                playbackSource = "Tracks", queueEntryId = "online-$i", queueTier = QueueTier.CONTEXT,
                albumId = "MPREb_queue0000$i", albumName = song.albumName ?: "Lanterns", artistId = "UCqueue000000000000000$i",
            )
        }
        OnlineFakes.install()
        DownloadsScreens.install(DownloadsScreens.FakePort(com.fahadali.onemusic.engine.download.DownloadSnapshot(loaded = true)))
        usePlayer(LivePlayer(local + online, 1))
    }) { a ->
        val list = a.findViewById<androidx.recyclerview.widget.RecyclerView>(com.fahadali.onemusic.R.id.queue_list)
        val row = (0 until list.childCount).map(list::getChildAt).last { it.findViewById<android.view.View>(com.fahadali.onemusic.R.id.queue_more)?.isShown == true && it.bottom < list.height * 0.6f }
        assertTrue("its More opens it", row.findViewById<android.view.View>(com.fahadali.onemusic.R.id.queue_more).performClick())
        Screens.settle(600)
    }

    /** The queue's more menu, open, with YouTube Music songs still to come: Download queue. */
    fun downloadMenu() = open("queue_menu_download", {
        val local = queue(current = 1, user = 0, count = 3)
        val online = OnlineFakes.likedSongs().take(5).mapIndexed { i, song ->
            song.copy(playbackSource = "Tracks", queueEntryId = "online-$i", queueTier = QueueTier.CONTEXT)
        }
        OnlineFakes.install()
        DownloadsScreens.install(DownloadsScreens.FakePort(com.fahadali.onemusic.engine.download.DownloadSnapshot(loaded = true)))
        usePlayer(LivePlayer(local + online, 1))
    }) { a ->
        a.findViewById<dev.oneuiproject.oneui.layout.ToolbarLayout>(com.fahadali.onemusic.R.id.queue_frame).toolbar.showOverflowMenu()
        Screens.settle(600)
    }
}
