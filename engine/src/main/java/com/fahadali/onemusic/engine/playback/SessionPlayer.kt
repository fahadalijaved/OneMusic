package com.fahadali.onemusic.engine.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.fahadali.onemusic.engine.cast.CastSession
import com.fahadali.onemusic.engine.cast.CastState
import com.fahadali.onemusic.engine.direct.DirectOutput
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt

/**
 * The inner layer of the session's player: the door every outside request comes through (the app, the notification, a headset
 * button, the lock screen, a car), wrapped around one ExoPlayer deck. The service's own programmatic moves go straight to the deck
 * underneath; that asymmetry is what lets [onUserIntent] tell a listener's action from the service's own corrections.
 *
 * What it adds to the deck:
 * - Every transport request, seek and queue edit reports [onUserIntent] (which invalidates a pending queue undo) and is refused
 *   while a party has locked the controls ([PartyGate]).
 * - Shuffle is the app's own ([shuffleEnabled], [onShuffleRequest]): ExoPlayer's shuffle mode is never switched on, because it plays
 *   a hidden random order while the queue shows another.
 * - A seek to a later queue row is a jump ([QueueCoordinator.jumpToQueueItem]), not a plain seek; an earlier row is a plain seek.
 * - Previous on a controller restarts the track past its first seconds, as Back does in the app.
 * - While the songs sound on a TV, the device's volume is the TV's, and a song it is still fetching loads.
 * - While a [RemoteOutput] is active, transport and position are the speaker's.
 *
 * The outer layer ([SwappablePlayer]) is what the media session holds; it moves from one of these to another when the playing deck
 * changes.
 */
@OptIn(UnstableApi::class)
class SessionPlayer(
    deck: Player,
    private val party: PartyGate = PartyGate.None,
    private val remote: RemoteOutput = RemoteOutput.None,
    private val transition: TransitionState = TransitionState.None,
    /** A TV or speaker the songs sound on ([CastSession]); none, they always sound here. */
    private val cast: CastSession? = null,
    /** Lets the music go quiet before a pause; null, it stops at once. */
    private val fade: PauseFade? = null,
    /** What just came through here was the listener's doing. */
    private val onUserIntent: () -> Unit = {},
    /** The app's shuffle switch, which controllers draw their button from. */
    private val shuffleEnabled: () -> Boolean = { false },
    /** A controller asked to flip shuffle; the service turns it into the queue edit. */
    private val onShuffleRequest: () -> Unit = {},
    /** Rows of the queue are about to be put somewhere else by hand. */
    private val onRowsMoved: (List<MediaItem>) -> Unit = {},
) : ForwardingPlayer(deck) {

    /** The listeners registered through this wrapper, so the app's shuffle changes can be announced to them. */
    private val listeners = CopyOnWriteArraySet<Player.Listener>()

    override fun addListener(listener: Player.Listener) {
        listeners += listener
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners -= listener
        super.removeListener(listener)
    }

    /** Whether a request comes to nothing because only a party's host may make it; the listener is told so. */
    private fun locked(): Boolean = party.controlsLocked.also { if (it) party.onRefused() }

    /** A request that interrupts whatever is playing: a transition's visual stops, and the listener's intent is reported. */
    private fun interrupting() {
        fade?.settle()
        transition.cancelVisual()
        onUserIntent()
    }

    /** A request for another track: as [interrupting], and a transition under way is abandoned. */
    private fun skipping() {
        fade?.settle()
        onUserIntent()
        transition.onSkipRequested()
    }

    /** A song that failed leaves the player idle, though still meant to play: the one gone to instead has to be prepared. */
    private fun startAgain() {
        if (!remote.active) wrappedPlayer.startAgainIfFailed()
    }

    // Transport.

    override fun play() {
        if (party.onLockedTransport(true)) return
        onUserIntent()
        if (party.shouldDeferPlay()) return
        if (remote.active) {
            remote.play()
            return
        }
        sound(true)
    }

    override fun pause() {
        if (party.onLockedTransport(false)) return
        pausing()
        if (remote.active) {
            remote.pause()
            return
        }
        sound(false)
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (party.onLockedTransport(playWhenReady)) return
        if (playWhenReady) onUserIntent() else pausing()
        if (playWhenReady && party.shouldDeferPlay()) return
        if (remote.active) {
            if (playWhenReady) remote.play() else remote.pause()
            return
        }
        sound(playWhenReady)
    }

    private fun pausing() {
        transition.cancelVisual()
        onUserIntent()
    }

    /** The deck plays or pauses, by way of [fade] if there is one. */
    private fun sound(plays: Boolean) {
        val deck = wrappedPlayer
        when {
            fade == null -> if (plays) deck.play() else deck.pause()
            plays -> fade.play(deck, deck::play)
            else -> fade.pause(deck, deck::pause)
        }
    }

    /** Paused as far as anybody can see, though the last of the sound is still going. */
    private val goingQuiet get() = fade?.pausing == true

    /** Never refused: stopping is this phone going quiet, which is the listener's own business in any party. */
    override fun stop() {
        fade?.settle()
        transition.cancelVisual()
        if (party.inParty) party.onStopped() else onUserIntent()
        super.stop()
    }

    // Shuffle: the app's, never ExoPlayer's.

    /**
     * A shuffle button outside the app (a car, a headset, another app's controller) asks for ExoPlayer's shuffle mode. That mode is
     * never passed down: the request becomes the app's shuffle, which rearranges the queue itself.
     */
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        if (locked()) return
        if (shuffleModeEnabled != shuffleEnabled()) onShuffleRequest()
    }

    /**
     * The app's shuffle, not ExoPlayer's (always off): what an outside controller draws its button from. Reporting ExoPlayer's
     * would leave a car showing shuffle off, so its next tap would ask for "on" again and shuffle could never be turned off there.
     */
    override fun getShuffleModeEnabled(): Boolean = shuffleEnabled()

    /** The app's shuffle changed; tell the controllers, which never hear it from ExoPlayer. */
    fun onShuffleChanged(enabled: Boolean) {
        listeners.forEach { it.onShuffleModeEnabledChanged(enabled) }
        val events = Player.Events(FlagSet.Builder().add(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED).build())
        listeners.forEach { it.onEvents(this, events) }
    }

    // A party plays every song once and at its own speed: another setting here would pull this phone away from the others. The small
    // changes of speed that keep it in time are not the listener's, and are not shown as such.

    override fun setRepeatMode(repeatMode: Int) {
        if (!party.inParty) super.setRepeatMode(repeatMode)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        if (!party.inParty) super.setPlaybackParameters(playbackParameters)
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (!party.inParty) super.setPlaybackSpeed(speed)
    }

    override fun getPlaybackParameters(): PlaybackParameters = if (party.inParty) PlaybackParameters.DEFAULT else super.getPlaybackParameters()

    // What a remote speaker reports while it plays.

    override fun getPlayWhenReady() = if (remote.active) remote.playWhenReady else super.getPlayWhenReady() && !goingQuiet || party.holdsPlay

    override fun isPlaying() = if (remote.active) remote.isPlaying else super.isPlaying() && !goingQuiet

    override fun getPlaybackState(): Int {
        if (remote.active) return remote.playbackState
        val state = super.getPlaybackState()
        val waits = party.holdsPlay || super.getPlayWhenReady() && (cast?.state?.value as? CastState.There)?.waiting == true
        return if (state == Player.STATE_READY && waits) Player.STATE_BUFFERING else state
    }

    override fun getCurrentPosition() = if (remote.active) remote.positionMs else super.getCurrentPosition()

    override fun getContentPosition() = if (remote.active) remote.positionMs else super.getContentPosition()

    // Seeks.

    override fun seekTo(positionMs: Long) {
        if (locked()) return
        interrupting()
        if (remote.active) {
            remote.seekTo(positionMs)
            return
        }
        super.seekTo(positionMs)
    }

    override fun seekBack() {
        if (locked()) return
        interrupting()
        if (remote.active) {
            remote.seekTo((remote.positionMs - seekBackIncrement).coerceAtLeast(0L))
            return
        }
        super.seekBack()
    }

    override fun seekForward() {
        if (locked()) return
        interrupting()
        if (remote.active) {
            remote.seekTo(remote.positionMs + seekForwardIncrement)
            return
        }
        super.seekForward()
    }

    override fun seekToPrevious() {
        if (locked()) return
        interrupting()
        if (remote.active) {
            remotePrevious()
            return
        }
        super.seekToPrevious()
    }

    override fun seekToDefaultPosition() {
        if (locked()) return
        interrupting()
        if (remote.active) {
            remote.seekTo(0L)
            return
        }
        super.seekToDefaultPosition()
    }

    /**
     * A queue row picked from a system surface (a car, a watch, the system's queue list): a later row is the same jump as [seekTo],
     * started at the row's default position; an earlier one, or the current one, is a plain seek.
     */
    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        if (locked()) return
        val deck = wrappedPlayer
        if (mediaItemIndex <= deck.currentMediaItemIndex || mediaItemIndex >= deck.mediaItemCount) {
            interrupting()
            super.seekToDefaultPosition(mediaItemIndex)
            startAgain()
            return
        }
        skipping()
        QueueCoordinator.jumpToQueueItem(deck, mediaItemIndex, positionMs = C.TIME_UNSET, play = false)
        startAgain()
    }

    /**
     * A seek to another queue row. An earlier row (or the current one) is a plain seek. A later row is a direct choice: the rows
     * between are bypassed and an AutoPlay row becomes the new context, following the one plan in
     * [com.fahadali.onemusic.engine.playback.queue.QueueTimeline.computeJumpOrder], whichever surface asked (the queue page, the
     * notification, a car).
     */
    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        if (locked()) return
        skipping()
        val deck = wrappedPlayer
        if (mediaItemIndex !in 0 until deck.mediaItemCount) return
        if (remote.active && mediaItemIndex == deck.currentMediaItemIndex) {
            remote.seekTo(positionMs)
            return
        }
        if (mediaItemIndex <= deck.currentMediaItemIndex) {
            deck.seekTo(mediaItemIndex, positionMs)
            startAgain()
            return
        }
        QueueCoordinator.jumpToQueueItem(deck, mediaItemIndex, positionMs = positionMs, play = false)
        startAgain()
    }

    /**
     * The queue page's history tap: the row plays again as a fresh play and later history stays history
     * ([QueueCoordinator.replayFromHistory]). Not a [seekTo], which keeps an earlier index a plain backward seek.
     */
    fun replayFromHistory(index: Int): Boolean {
        if (locked()) return false
        if (index !in 0 until wrappedPlayer.currentMediaItemIndex) return false
        skipping()
        return QueueCoordinator.replayFromHistory(wrappedPlayer, index)
    }

    /** Previous from a controller behaves as Back in the app: past the first seconds it restarts the track. */
    override fun seekToPreviousMediaItem() {
        if (locked()) return
        skipping()
        if (remote.active) {
            remotePrevious()
            return
        }
        wrappedPlayer.seekToPrevious()
        startAgain()
    }

    override fun seekToNextMediaItem() {
        if (locked()) return
        skipping()
        wrappedPlayer.seekToNextMediaItem()
        startAgain()
    }

    override fun seekToNext() {
        if (locked()) return
        skipping()
        wrappedPlayer.seekToNext()
        startAgain()
    }

    /** Back, on a remote speaker: restart past the first seconds, else the previous track. */
    private fun remotePrevious() {
        if (remote.positionMs > wrappedPlayer.maxSeekToPreviousPosition || !wrappedPlayer.hasPreviousMediaItem()) {
            remote.seekTo(0L)
        } else {
            wrappedPlayer.seekToPreviousMediaItem()
        }
    }

    // Queue edits: none move the playhead, all are the listener's choice of what plays next.

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) {
        if (locked()) return
        interrupting()
        super.setMediaItems(mediaItems, resetPosition)
    }

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
        if (locked()) return
        interrupting()
        super.setMediaItems(mediaItems, startIndex, startPositionMs)
    }

    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) {
        if (locked()) return
        interrupting()
        super.addMediaItems(index, mediaItems)
    }

    override fun addMediaItems(mediaItems: List<MediaItem>) {
        if (locked()) return
        interrupting()
        super.addMediaItems(mediaItems)
    }

    override fun removeMediaItem(index: Int) {
        if (locked()) return
        interrupting()
        super.removeMediaItem(index)
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        if (locked()) return
        interrupting()
        super.removeMediaItems(fromIndex, toIndex)
    }

    override fun moveMediaItem(currentIndex: Int, newIndex: Int) {
        if (locked()) return
        interrupting()
        if (currentIndex != newIndex && currentIndex in 0 until mediaItemCount) onRowsMoved(listOf(getMediaItemAt(currentIndex)))
        super.moveMediaItem(currentIndex, newIndex)
    }

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) {
        if (locked()) return
        interrupting()
        if (fromIndex != newIndex) onRowsMoved((fromIndex until toIndex.coerceAtMost(mediaItemCount)).map(::getMediaItemAt))
        super.moveMediaItems(fromIndex, toIndex, newIndex)
    }

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>) {
        if (locked()) return
        interrupting()
        super.replaceMediaItems(fromIndex, toIndex, mediaItems)
    }

    override fun clearMediaItems() {
        if (locked()) return
        interrupting()
        super.clearMediaItems()
    }

    // A TV the songs sound on, and a DAC they go to directly, have a volume of their own, and Android's does not reach it: it is the
    // device's volume then, so the phone's keys and the volume panel turn the TV or the DAC itself.

    private val tvLevel: Float? get() = cast?.volume?.value

    private val ownLevel: Float? get() = if (remote.active) null else tvLevel ?: DirectOutput.level.value

    private val own: Boolean get() = ownLevel != null

    private fun step(direction: Int) = if (tvLevel != null) cast!!.stepVolume(direction) else DirectOutput.step(direction)

    /** The volume of the TV or the DAC moved, or ([cameOrWent]) is the device's volume now or no longer. */
    fun onOwnVolumeChanged(cameOrWent: Boolean) {
        if (remote.active) return
        val flags = FlagSet.Builder().add(Player.EVENT_DEVICE_VOLUME_CHANGED)
        if (cameOrWent) flags.addAll(Player.EVENT_AVAILABLE_COMMANDS_CHANGED, Player.EVENT_DEVICE_INFO_CHANGED)
        for (listener in listeners) {
            if (cameOrWent) {
                listener.onAvailableCommandsChanged(availableCommands)
                listener.onDeviceInfoChanged(deviceInfo)
            }
            listener.onDeviceVolumeChanged(deviceVolume, isDeviceMuted)
            listener.onEvents(this, Player.Events(flags.build()))
        }
    }

    override fun getAvailableCommands(): Player.Commands =
        if (own) super.getAvailableCommands().buildUpon().addAll(*DEVICE_VOLUME).build() else super.getAvailableCommands()

    override fun isCommandAvailable(command: Int): Boolean = own && command in DEVICE_VOLUME || super.isCommandAvailable(command)

    override fun getDeviceInfo(): DeviceInfo = if (own) OWN_VOLUME else super.getDeviceInfo()

    override fun getDeviceVolume(): Int = ownLevel?.let { (it * OWN_MAX).roundToInt() } ?: super.getDeviceVolume()

    override fun isDeviceMuted(): Boolean = !own && super.isDeviceMuted()

    override fun setDeviceVolume(volume: Int, flags: Int) = when {
        !own -> super.setDeviceVolume(volume, flags)
        tvLevel != null -> cast!!.setVolume(volume.toFloat() / OWN_MAX)
        else -> DirectOutput.setLevel(volume.toFloat() / OWN_MAX)
    }

    override fun increaseDeviceVolume(flags: Int) {
        if (own) step(+1) else super.increaseDeviceVolume(flags)
    }

    override fun decreaseDeviceVolume(flags: Int) {
        if (own) step(-1) else super.decreaseDeviceVolume(flags)
    }

    override fun setDeviceMuted(muted: Boolean, flags: Int) {
        if (!own) super.setDeviceMuted(muted, flags)
    }

    private companion object {
        const val OWN_MAX = 100
        val OWN_VOLUME: DeviceInfo = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(OWN_MAX).build()
        val DEVICE_VOLUME = intArrayOf(
            Player.COMMAND_GET_DEVICE_VOLUME, Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        )
    }
}

/** Prepares the player when a failure left it idle while it was playing; paused, or idle for any other reason, it stays as it is. */
internal fun Player.startAgainIfFailed() {
    if (playbackState == Player.STATE_IDLE && playWhenReady) prepare()
}
