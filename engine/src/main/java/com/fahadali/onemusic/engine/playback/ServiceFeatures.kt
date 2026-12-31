package com.fahadali.onemusic.engine.playback

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.playback.queue.BoundedContextPersistence
import com.fahadali.onemusic.engine.playback.queue.LastPlayed
import com.fahadali.onemusic.engine.playback.queue.isAtQueueEnd
import com.fahadali.onemusic.engine.settings.Keys
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The sleep timer's side in the service. A timed stop waits for its deadline, fading the volume out over the last half minute when
 * Settings say so ([Keys.SLEEP_TIMER_FADE_OUT]), then pauses whatever is sounding and puts the volume back. "After this song" pauses
 * when the queue moves on by itself (repeat-one counts). "After the queue" pauses as the queue's last song ends ([isAtQueueEnd]), so
 * neither AutoPlay nor repeat carries on. A queue that runs out spends the timer.
 *
 * Setting the timer again restarts the wait on the new deadline; cancelling it stops the fade and puts the volume back.
 */
class SleepTimerFeature(
    private val timer: SleepTimer,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : ServiceFeature {

    private val jobs = mutableListOf<Job>()
    private var host: ServiceHost? = null

    /** Whether the song playing was the queue's last when the queue last changed: asked before the player has moved on from it. */
    private var atQueueEnd = false

    /** On the player itself: by the time an event reaches a feature, the song that ended may have left the queue. */
    private val queueEnd = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val ended = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            if (!ended || !atQueueEnd || !timer.afterQueue.value) return
            timer.cancel()
            host?.let(::pause)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(*QUEUE_EVENTS)) atQueueEnd = player.isAtQueueEnd()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying && timer.deadline.value?.let(::isLongPast) == true) timer.cancel()
        }
    }

    override fun onAttach(host: ServiceHost) {
        this.host = host
        atQueueEnd = host.player.isAtQueueEnd()
        host.addDeckListener(queueEnd)
        jobs += host.scope.launch {
            timer.deadline.collectLatest { deadline -> if (deadline != null) runDown(host, deadline) }
        }
        jobs += host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    is PlaybackEvent.TrackChanged -> if (event.previousEnded && timer.onTrackEnded()) pause(host)
                    PlaybackEvent.QueueEnded -> timer.cancel()
                    else -> Unit
                }
            }
        }
    }

    override fun onDetach() {
        host?.removeDeckListener(queueEnd)
        host = null
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    private suspend fun runDown(host: ServiceHost, deadline: Long) {
        var faded: ExoPlayer? = null
        try {
            val fadeMs = if (host.settings[Keys.SLEEP_TIMER_FADE_OUT]) SleepTimer.FADE_OUT_DURATION_MS else 0L
            val wait = (deadline - clock() - fadeMs).coerceAtLeast(0L)
            if (wait > 0) delay(wait)
            // The phone slept through it, so nothing was playing: music started since then is not for this timer to stop.
            if (isLongPast(deadline)) return timer.cancel()
            val left = deadline - clock()
            if (fadeMs > 0 && left > 0) {
                val start = clock()
                val length = left.coerceAtMost(fadeMs)
                while (true) {
                    val elapsed = clock() - start
                    val remaining = (length - elapsed).coerceAtLeast(0L)
                    val deck = host.player
                    deck.volume = SleepTimer.calculateFadeVolume(remaining, length, fadeOutEnabled = true)
                    faded = deck
                    if (elapsed >= length) break
                    delay(FADE_STEP_MS)
                }
            }
            pause(host)
            timer.cancel()
        } finally {
            faded?.volume = 1f
        }
    }

    /** While music plays the phone is awake and the wait ends on time. */
    private fun isLongPast(deadline: Long): Boolean = clock() - deadline > LONG_PAST_MS

    /** Through the session's player, so the pause reaches whatever is sounding (a remote speaker as much as the phone). */
    private fun pause(host: ServiceHost) {
        // In a party only this phone goes to sleep: the others listen on.
        if (host.party.inParty) return host.player.pause()
        sleepPauseTarget(host.sessionPlayer, host.player)?.pause()
    }

    companion object {
        /** How often the fade-out sets the volume. */
        private const val LONG_PAST_MS = 5_000L

        const val FADE_STEP_MS = 100L

        /** What can make another song the queue's last. */
        private val QUEUE_EVENTS = intArrayOf(
            Player.EVENT_TIMELINE_CHANGED,
            Player.EVENT_MEDIA_ITEM_TRANSITION,
            Player.EVENT_REPEAT_MODE_CHANGED,
            Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
        )
    }
}

/**
 * The settings that apply to a deck while it plays: skip silence, play speed and pitch, put on the deck as soon as they change (the stored
 * values were put on it when it was built). In a party they wait until it is over.
 */
class PlayerSettingsFeature : ServiceFeature {

    private val jobs = mutableListOf<Job>()

    override fun onAttach(host: ServiceHost) {
        jobs += host.scope.launch {
            host.settings.flow(Keys.SKIP_SILENCE).collect { if (!host.party.inParty) host.player.skipSilenceEnabled = it }
        }
        jobs += host.scope.launch {
            combine(host.settings.flow(Keys.PLAY_SPEED), host.settings.flow(Keys.PITCH), PlayerFactory::playbackParameters).collect { wanted ->
                if (!host.party.inParty && host.player.playbackParameters != wanted) host.player.playbackParameters = wanted
            }
        }
    }

    override fun onDetach() {
        jobs.forEach { it.cancel() }
        jobs.clear()
    }
}

/**
 * Saving the queue so the app comes back to it: the queue around the current track ([LastPlayed], at most its recent history and
 * the next stretch) whenever its contents change, the current track and position when a track starts or stops and every
 * [PROGRESS_SAMPLE_MS] while playing, and a bounded context's own state with it ([BoundedContexts]). [restore] puts the saved queue
 * back when the service starts, without preparing it.
 */
internal class LastPlayedFeature(
    private val bounded: BoundedContexts,
    private val party: PartyGate,
) : ServiceFeature {

    /** Where the saved slice starts in the player's queue: saved indices count from here. */
    private var persistedQueueStart = 0
    private val jobs = mutableListOf<Job>()

    /** Puts the saved queue into [deck] (the bounded context first, else the plain queue). False when nothing was saved. */
    fun restore(deck: ExoPlayer): Boolean {
        persistedQueueStart = 0
        if (bounded.restore(deck)) return true
        val last = LastPlayed.load() ?: return false
        // A saved row with nothing to play from (no file, no YouTube Music address) would stop the player taking the queue at all.
        val items = last.songs.map { it.toMediaItem() }
        val playable = items.indices.filter { items[it].localConfiguration != null }
        if (playable.isEmpty()) return false
        val kept = playable.indexOf(last.index)
        val index = if (kept >= 0) kept else playable.indexOfFirst { it > last.index }.coerceAtLeast(0)
        deck.setMediaItems(playable.map(items::get), index, if (kept >= 0) last.positionMs else 0L)
        return true
    }

    /** Saves the queue around the current track (written in the background). An empty queue forgets the saved one. */
    fun saveQueue(deck: ExoPlayer) {
        if (party.inParty) return
        if (deck.mediaItemCount == 0) {
            persistedQueueStart = 0
            LastPlayed.clear()
            BoundedContextPersistence.clear()
            return
        }
        val range = LastPlayed.window(deck.mediaItemCount, deck.currentMediaItemIndex)
        if (range.isEmpty()) return
        persistedQueueStart = range.first
        LastPlayed.saveQueue(
            songs = range.map { deck.getMediaItemAt(it).toSong() },
            index = deck.currentMediaItemIndex - range.first,
        )
        bounded.saveSnapshot(deck)
        savePlaybackState(deck)
    }

    /** As [saveQueue], written before returning: after a deliberate edit, coming back to the queue before it would be wrong. */
    fun saveQueueNow(deck: ExoPlayer) {
        if (party.inParty) return
        if (deck.mediaItemCount == 0) {
            persistedQueueStart = 0
            LastPlayed.clearImmediately()
            BoundedContextPersistence.clearImmediately()
            return
        }
        persistedQueueStart = LastPlayed.window(deck.mediaItemCount, deck.currentMediaItemIndex).first
        LastPlayed.saveQueueImmediately(
            songs = (0 until deck.mediaItemCount).map { deck.getMediaItemAt(it).toSong() },
            index = deck.currentMediaItemIndex,
            positionMs = deck.currentPosition,
        )
        bounded.saveSnapshot(deck, immediately = true)
    }

    /** Saves the current track and position only (cheap). */
    fun savePlaybackState(deck: ExoPlayer) {
        if (party.inParty || deck.mediaItemCount == 0) return
        bounded.savePlaybackState(deck)
        LastPlayed.savePlaybackState(index = deck.currentMediaItemIndex - persistedQueueStart, positionMs = deck.currentPosition)
        deck.currentMediaItem?.let { LastPlayed.saveLength(it.mediaId, deck.duration) }
    }

    override fun onAttach(host: ServiceHost) {
        jobs += host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    is PlaybackEvent.TrackChanged, is PlaybackEvent.PlayingChanged -> savePlaybackState(host.player)
                    PlaybackEvent.QueueChanged -> saveQueue(host.player)
                    PlaybackEvent.Tick -> if (host.player.isPlaying) savePlaybackState(host.player)
                    PlaybackEvent.QueueEnded -> Unit
                }
            }
        }
    }

    override fun onDetach() {
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    companion object {
        /** How often the position is saved while playing: on the service's shared tick. */
        const val PROGRESS_SAMPLE_MS = PlaybackEvent.PROGRESS_TICK_MS
    }
}
