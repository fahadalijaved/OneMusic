package com.fahadali.onemusic.engine.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.fahadali.onemusic.engine.runtime.RuntimeState
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow

/**
 * What the playback service offers the features plugged into it ([ServiceFeature]): the player, its events, the service's scope
 * and the stores. Everything here is used on the main thread, where the player lives.
 */
interface ServiceHost {
    val context: Context
    val settings: SettingsStore
    val runtime: RuntimeState

    /** Lives as long as the service; cancelled when it is destroyed. Main thread. */
    val scope: CoroutineScope

    /**
     * The deck the session is on. It changes when a crossfade moves the session to the other deck ([Crossfade]), so ask for it each
     * time, and listen to it with [addDeckListener].
     */
    val player: ExoPlayer

    /** [listener] hears the deck the session is on, whichever that is: it moves along when the session does. */
    fun addDeckListener(listener: Player.Listener) = player.addListener(listener)

    fun removeDeckListener(listener: Player.Listener) = player.removeListener(listener)

    /** As [addDeckListener], for the deck's analytics. */
    @OptIn(UnstableApi::class)
    fun addDeckAnalytics(listener: AnalyticsListener) = player.addAnalyticsListener(listener)

    @OptIn(UnstableApi::class)
    fun removeDeckAnalytics(listener: AnalyticsListener) = player.removeAnalyticsListener(listener)

    /**
     * What controllers see: a request through it is the listener's own, and pausing it pauses whatever is sounding (a remote
     * speaker, later, as much as the phone).
     */
    val sessionPlayer: Player

    /** The player's events, as the service saw them, in order. */
    val events: SharedFlow<PlaybackEvent>

    /** Publishes the session's buttons again (a feature changed what one of them shows). */
    fun refreshButtons() = Unit

    /** A shared listening party, when the phone is in one. */
    val party: PartyGate get() = PartyGate.None

    /**
     * [line] stands where the song's name does on the system's own controls (notification, lock screen, One UI's Now Bar), until it is
     * null again. False where it can't: while a car shows the name.
     */
    fun sayForTitle(line: String?): Boolean = false

    /** Whether AutoPlay may add to the queue now: a bounded context only lets it once its last track is current. */
    fun autoplayAllowed(): Boolean = true
}

/** Whether the only thing that changed is the volume: a fade sets it many times a second, and nothing on screen follows it. */
internal fun Player.Events.onlyVolume(): Boolean = size() == 1 && contains(Player.EVENT_VOLUME_CHANGED)

/** Something that happened to playback, as features hear it. */
sealed interface PlaybackEvent {

    /**
     * Another track became the one playing. [previousEnded]: the queue moved on by itself (the last track finished, or repeat
     * started it again), not a skip or a queue edit.
     */
    data class TrackChanged(val item: MediaItem?, val previousEnded: Boolean) : PlaybackEvent

    /** Sound started or stopped coming out. */
    data class PlayingChanged(val playing: Boolean) : PlaybackEvent

    /** The queue's contents changed (an edit, a new queue). */
    data object QueueChanged : PlaybackEvent

    /** The last track of the queue finished with nothing after it. */
    data object QueueEnded : PlaybackEvent

    /**
     * Every [PROGRESS_TICK_MS] while sound comes out: one shared tick for every feature that follows progress (saving the position,
     * listening history), so the service wakes once for all of them.
     */
    data object Tick : PlaybackEvent

    companion object {
        const val PROGRESS_TICK_MS = 5_000L
    }
}

/**
 * A part of playback that is not the player itself (the sleep timer, saving the queue, the settings that apply to a playing deck).
 * The service attaches every feature once its player exists and detaches them, in reverse order, before it is destroyed.
 */
interface ServiceFeature {
    fun onAttach(host: ServiceHost)
    fun onDetach()
}
