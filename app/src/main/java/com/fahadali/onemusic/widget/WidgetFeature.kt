package com.fahadali.onemusic.widget

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.os.PowerManager
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.canFavourite
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.graph
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Where the widgets get their updates: the playback service tells them, as things happen, and nothing polls. A new song, play or
 * pause, the queue, the heart, a cover that has loaded and the phone's dark mode each redraw them (changes close together are drawn
 * once). The progress line moves with the service's shared progress tick (every few seconds), only while music plays, the screen is
 * on and a widget shows the line. With no widget on the home screen none of this does any work.
 *
 * When the service stops, the widgets are drawn paused, so they never show a pause button for music that has gone.
 */
class WidgetFeature(
    private val sink: Sink,
    private val favourites: FavouritesStore? = null,
) : ServiceFeature {

    /** Where the state goes: the home screen's widgets ([MusicWidgets]), or a test's record. */
    interface Sink {
        fun hasWidgets(): Boolean
        fun showsProgress(): Boolean
        suspend fun publish(state: NowPlaying)
        fun publishNow(state: NowPlaying)

        /** Another wallpaper: what does not change with the player is drawn again as well. */
        fun wallpaperChanged() = Unit
    }

    /** The home screen's widgets. */
    class HomeScreen(context: Context) : Sink {
        private val app = context.applicationContext
        // The Quick Settings button counts as one: it is drawn from the same state.
        override fun hasWidgets() = MusicWidgets.ids(app).isNotEmpty() || WidgetStore.hasTile(app) || PlaylistWidgets.ids(app).isNotEmpty() || ListeningWidgets.ids(app).isNotEmpty()
        override fun showsProgress() = MusicWidgets.anyShowsProgress(app)
        override fun wallpaperChanged() = ListeningWidgets.refresh(app)
        override suspend fun publish(state: NowPlaying) {
            WidgetStore.saveNowPlaying(app, state)
            MusicWidgets.update(app, state = state)
            MusicTile.update(app)
            ListeningWidgets.heard(app, state)
            // Beside this: a cover that takes its time holds nothing else up.
            app.graph.appScope.launch { PlaylistWidgets.playerChanged(app, state) }
        }

        override fun publishNow(state: NowPlaying) {
            WidgetStore.saveNowPlaying(app, state)
            MusicWidgets.updateNow(app, state)
            MusicTile.update(app)
            ListeningWidgets.heard(app, state)
            // Its covers take a moment to read: the app goes on for that long.
            app.graph.appScope.launch { PlaylistWidgets.playerChanged(app, state) }
        }
    }

    private var host: ServiceHost? = null
    private val jobs = mutableListOf<Job>()
    private var pending: Job? = null

    /** Something changed while the widgets were being drawn: once more. */
    private var again = false

    /** The song whose widgets are being drawn now, while they are. */
    private var drawing: String? = null
    private var unwatch: () -> Unit = {}

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_TIMELINE_CHANGED,
                    Player.EVENT_REPEAT_MODE_CHANGED,
                )
            ) {
                schedule()
            }
        }
    }

    private val configuration = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = schedule()

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    override fun onAttach(host: ServiceHost) {
        this.host = host
        host.addDeckListener(listener)
        host.context.registerComponentCallbacks(configuration)
        unwatch = WidgetWallpaper.watch(host.context) {
            schedule()
            sink.wallpaperChanged()
        }
        jobs += host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    PlaybackEvent.Tick -> if (screenOn(host.context) && sink.showsProgress()) schedule()
                    else -> schedule()
                }
            }
        }
        jobs += host.scope.launch { QueueShuffle.enabled.drop(1).collect { schedule() } }
        favourites?.let { store -> jobs += host.scope.launch { store.ids.drop(1).collect { schedule() } } }
        // The restored queue, as the service starts.
        schedule()
    }

    override fun onDetach() {
        val host = host ?: return
        jobs.forEach { it.cancel() }
        jobs.clear()
        pending?.cancel()
        pending = null
        host.removeDeckListener(listener)
        host.context.unregisterComponentCallbacks(configuration)
        unwatch()
        if (sink.hasWidgets()) sink.publishNow(snapshot(host.player).copy(playing = false))
        this.host = null
    }

    /** Draws the widgets once, a moment from now, however many changes come in meanwhile. */
    private fun schedule() {
        val host = host ?: return
        again = true
        // A song that was skipped meanwhile isn't waited for, nor its cover.
        val skipped = drawing != null && drawing != host.player.currentMediaItem?.mediaId
        if (pending?.isActive == true && !skipped) return
        pending?.cancel()
        drawing = null
        pending = host.scope.launch {
            while (again) {
                delay(COALESCE_MS)
                again = false
                if (!sink.hasWidgets()) return@launch
                val state = snapshot(host.player)
                drawing = state.mediaId
                sink.publish(state)
                drawing = null
            }
        }
    }

    /** What the widgets show of [player] now. */
    fun snapshot(player: Player): NowPlaying {
        val item = player.currentMediaItem ?: return NowPlaying.EMPTY
        val meta = item.mediaMetadata
        val song = item.toSong()
        val canLike = favourites != null && canFavourite(song)
        val timeline = player.currentTimeline
        val upNext = ArrayList<NowPlaying.Line>(NowPlaying.UP_NEXT)
        if (!timeline.isEmpty) {
            var index = player.currentMediaItemIndex
            while (upNext.size < NowPlaying.UP_NEXT) {
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
                if (index == C.INDEX_UNSET) break
                val next = player.getMediaItemAt(index).mediaMetadata
                upNext += NowPlaying.Line(next.title?.toString().orEmpty(), next.artist?.toString().orEmpty(), next.artworkUri?.toString())
            }
        }
        return NowPlaying(
            mediaId = item.mediaId,
            title = (meta.title ?: meta.displayTitle)?.toString().orEmpty(),
            artist = (meta.artist ?: meta.albumArtist)?.toString().orEmpty(),
            artworkUrl = meta.artworkUri?.toString(),
            playing = !Util.shouldShowPlayButton(player, false),
            hasNext = player.hasNextMediaItem(),
            liked = canLike && favourites?.isFavourite(song) == true,
            canLike = canLike,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0L) ?: 0L,
            // The app's own shuffle: the player's is never used, and says off.
            shuffle = QueueShuffle.enabled.value,
            repeat = player.repeatMode,
            upNext = upNext,
            from = NowPlaying.from(song.playbackSourceId, song.playbackSource),
        )
    }

    private fun screenOn(context: Context): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false

    companion object {
        /** Changes this close together are drawn once. */
        const val COALESCE_MS = 150L
    }
}
