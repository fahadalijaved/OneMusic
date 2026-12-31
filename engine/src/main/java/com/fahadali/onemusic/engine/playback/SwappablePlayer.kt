/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Modified by fahadalijaved, 2026
 */
package com.fahadali.onemusic.engine.playback

import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The outer layer of the session's player: the one Player the media session holds for the whole life of the service.
 *
 * When the playing deck changes (a [Crossfade] hands over to the second deck), [switchTo] points this at the new deck's
 * [SessionPlayer] instead of the session being handed a new player, so a controller that resolved its player at the handoff can never
 * keep driving the deck that went quiet.
 *
 * Its state is projected from the current delegate, and every event of the delegate invalidates that projection, so timeline,
 * metadata, commands and position are always the playing deck's. Requests go back to the delegate's own methods: a seek is
 * dispatched by its command ([dispatchSeek]), never flattened to a raw seekTo, because the inner layer handles next, previous, a jump
 * to a later row and a scrub each in its own way.
 */
@OptIn(UnstableApi::class)
class SwappablePlayer(
    initial: Player,
    looper: Looper = Looper.getMainLooper(),
) : SimpleBasePlayer(looper) {

    @Volatile private var delegate: Player = initial
    @Volatile private var released = false

    /**
     * Why play-when-ready last changed on the delegate. Controllers act on it (audio focus loss, becoming noisy, end of the item),
     * so it is relayed rather than every change being reported as a user request.
     */
    private var playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST

    private val relay = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            playWhenReadyReason = reason
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.onlyVolume()) invalidateState()
        }
    }

    init {
        delegate.addListener(relay)
    }

    /** The player requests go to now. */
    val current: Player get() = delegate

    /**
     * Where a music video's picture goes (Now Playing's surface, sent through its controller), or null. Kept here so it follows the
     * session to whichever deck plays.
     */
    private var videoOutput: Any? = null

    /** Told when a screen gives the player a surface, or another one in its place (true), or takes it back (false). Main thread. */
    var onVideoOutput: ((Boolean) -> Unit)? = null

    /**
     * What stands where the song's name does on the system's controls, or null for the name. It is the display title only: the song
     * keeps its own title, which cars, watches and other programs read. Those that read the display's lines find the artist under it.
     */
    var line: String? = null
        private set

    /** One UI joins the artist to it, and with a few of them the line is out of sight most of the time: without them it stands [alone]. */
    private var alone = false

    fun say(line: String?, alone: Boolean = false) {
        if (this.line == line && this.alone == alone) return
        this.line = line
        this.alone = alone
        refresh()
    }

    private fun saying(line: String, song: MediaMetadata): MediaMetadata =
        song.buildUpon().setDisplayTitle(line).setSubtitle(song.artist).apply { if (alone) setArtist(null) }.build()

    /** What the inner layer shows changed without the deck saying so (a party holds a start, or no longer does). */
    fun refresh() {
        if (!released) invalidateState()
    }

    /** Points this at [next] (another deck's inner layer). Nothing changes for the session or its controllers. */
    fun switchTo(next: Player) {
        if (released || next === delegate) return
        delegate.removeListener(relay)
        videoOutput?.let { delegate.clearVideoSurface() }
        delegate = next
        next.addListener(relay)
        videoOutput?.let { output -> setOutput(next, output) }
        invalidateState()
    }

    /**
     * Hands the session from the [outgoing] deck to the [incoming] one, in the one order that never leaves the app holding two audio
     * focus requests, or none: the outgoing deck gives up focus and becoming-noisy first, then the incoming deck takes them, then the
     * service's listeners move ([moveListeners]), and only then do requests go to the incoming deck's inner layer ([wrap]).
     */
    fun adopt(
        outgoing: ExoPlayer,
        incoming: ExoPlayer,
        audioAttributes: AudioAttributes,
        moveListeners: () -> Unit,
        wrap: (ExoPlayer) -> Player,
    ) = handOff(outgoing, incoming, audioAttributes, moveListeners) { switchTo(wrap(incoming)) }

    override fun getState(): State {
        if (released) return State.Builder().build()
        val p = delegate
        val timeline = p.currentTimeline
        return State.Builder()
            .setAvailableCommands(p.availableCommands)
            .setPlayWhenReady(p.playWhenReady, playWhenReadyReason)
            .setPlaybackState(projectedPlaybackState(timeline.isEmpty, p.playbackState))
            .setPlaybackSuppressionReason(p.playbackSuppressionReason)
            .setPlayerError(p.playerError)
            .setRepeatMode(p.repeatMode)
            .setShuffleModeEnabled(p.shuffleModeEnabled)
            .setIsLoading(p.isLoading)
            .setSeekBackIncrementMs(p.seekBackIncrement)
            .setSeekForwardIncrementMs(p.seekForwardIncrement)
            .setMaxSeekToPreviousPositionMs(p.maxSeekToPreviousPosition)
            .setPlaybackParameters(p.playbackParameters)
            .setTrackSelectionParameters(p.trackSelectionParameters)
            .setAudioAttributes(p.audioAttributes)
            .setAudioSessionId(p.audioSessionId)
            // Full, whatever a fade (a crossfade, the sleep timer) has the deck at: that volume isn't the listener's.
            .setVolume(1f)
            .setDeviceInfo(p.deviceInfo)
            .setDeviceVolume(p.deviceVolume)
            .setIsDeviceMuted(p.isDeviceMuted)
            .setPlaylist(
                if (timeline.isEmpty) timeline else QueueOrderTimeline(timeline),
                p.currentTracks,
                line?.let { saying(it, p.mediaMetadata) } ?: p.mediaMetadata,
            )
            .setPlaylistMetadata(p.playlistMetadata)
            .setCurrentMediaItemIndex(p.currentMediaItemIndex)
            .setContentPositionMs { delegate.currentPosition }
            .setContentBufferedPositionMs { delegate.bufferedPosition }
            .setTotalBufferedDurationMs { delegate.totalBufferedDuration }
            .build()
    }

    private fun done(): ListenableFuture<*> = Futures.immediateVoidFuture()

    /** play() and pause() rather than the setter: the inner layer gives play() a path of its own (a party, a remote speaker). */
    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) delegate.play() else delegate.pause()
        return done()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        delegate.prepare()
        return done()
    }

    override fun handleStop(): ListenableFuture<*> {
        delegate.stop()
        return done()
    }

    /** Releases the delegate, once. */
    override fun handleRelease(): ListenableFuture<*> {
        if (!released) {
            released = true
            delegate.removeListener(relay)
            delegate.release()
            invalidateState()
        }
        return done()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        delegate.repeatMode = repeatMode
        return done()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        delegate.shuffleModeEnabled = shuffleModeEnabled
        return done()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        delegate.playbackParameters = playbackParameters
        return done()
    }

    override fun handleSetTrackSelectionParameters(trackSelectionParameters: TrackSelectionParameters): ListenableFuture<*> {
        delegate.trackSelectionParameters = trackSelectionParameters
        return done()
    }

    override fun handleSetPlaylistMetadata(playlistMetadata: MediaMetadata): ListenableFuture<*> {
        delegate.playlistMetadata = playlistMetadata
        return done()
    }

    override fun handleSetVolume(volume: Float): ListenableFuture<*> {
        delegate.volume = volume
        return done()
    }

    override fun handleSetVolume(volume: Float, volumeOperationType: Int): ListenableFuture<*> {
        delegate.volume = volume
        return done()
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> {
        delegate.setDeviceVolume(deviceVolume, flags)
        return done()
    }

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        delegate.increaseDeviceVolume(flags)
        return done()
    }

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        delegate.decreaseDeviceVolume(flags)
        return done()
    }

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        delegate.setDeviceMuted(muted, flags)
        return done()
    }

    override fun handleSetAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean): ListenableFuture<*> {
        delegate.setAudioAttributes(audioAttributes, handleAudioFocus)
        return done()
    }

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        dispatchSetMediaItems(delegate, mediaItems, startIndex, startPositionMs)
        return done()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        delegate.addMediaItems(index, mediaItems)
        return done()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        delegate.moveMediaItems(fromIndex, toIndex, newIndex)
        return done()
    }

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        delegate.replaceMediaItems(fromIndex, toIndex, mediaItems)
        return done()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        delegate.removeMediaItems(fromIndex, toIndex)
        return done()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        dispatchSeek(delegate, mediaItemIndex, positionMs, seekCommand)
        return done()
    }

    /** A screen's surface for a music video's picture: to the playing deck, which shows the picture when it plays one. */
    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        if (released) return done()
        val another = this.videoOutput !== videoOutput
        this.videoOutput = videoOutput
        setOutput(delegate, videoOutput)
        if (another) onVideoOutput?.invoke(true)
        return done()
    }

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        if (videoOutput != null && videoOutput !== this.videoOutput) return done()
        val had = this.videoOutput != null
        this.videoOutput = null
        if (!released) delegate.clearVideoSurface()
        if (had) onVideoOutput?.invoke(false)
        return done()
    }

    companion object {

        /** [output] (whatever kind of surface a controller sent) on [player]. */
        internal fun setOutput(player: Player, output: Any) {
            when (output) {
                is Surface -> player.setVideoSurface(output)
                is SurfaceHolder -> player.setVideoSurfaceHolder(output)
                is SurfaceView -> player.setVideoSurfaceView(output)
                is TextureView -> player.setVideoTextureView(output)
            }
        }

        /** [adopt]'s order of steps, with the facade's switch as [switchSession]. */
        internal fun handOff(
            outgoing: ExoPlayer,
            incoming: ExoPlayer,
            audioAttributes: AudioAttributes,
            moveListeners: () -> Unit,
            switchSession: () -> Unit,
        ) {
            setSessionOwner(outgoing, audioAttributes, owns = false)
            setSessionOwner(incoming, audioAttributes, owns = true)
            moveListeners()
            switchSession()
        }

        /**
         * Gives [deck] the session's audio focus and becoming-noisy handling, or takes them away. Only the deck the session is on may
         * hold them: two focus-handling players in one process fight (the second taking focus pauses the first), and unplugging
         * headphones should pause the song being listened to.
         */
        fun setSessionOwner(deck: ExoPlayer, audioAttributes: AudioAttributes, owns: Boolean) {
            deck.setAudioAttributes(audioAttributes, /* handleAudioFocus = */ owns)
            deck.setHandleAudioBecomingNoisy(owns)
        }

        /**
         * The state the facade reports for the delegate's [playbackState]. SimpleBasePlayer refuses a state other than idle or ended
         * over an empty playlist, and a remote speaker can report one while the phone's queue is already empty, so that pair reads
         * as idle.
         */
        internal fun projectedPlaybackState(timelineEmpty: Boolean, playbackState: Int): Int =
            if (timelineEmpty && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED) {
                Player.STATE_IDLE
            } else {
                playbackState
            }

        /**
         * A new list for [delegate]. SimpleBasePlayer passes [C.INDEX_UNSET] for setMediaItems(items, resetPosition = true); handed to
         * ExoPlayer as an index that means the opposite (keep the current index and position) and throws when the new list is
         * shorter, so it becomes the reset-position call.
         */
        internal fun dispatchSetMediaItems(delegate: Player, mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
            if (startIndex == C.INDEX_UNSET) {
                delegate.setMediaItems(mediaItems, /* resetPosition = */ true)
            } else {
                delegate.setMediaItems(mediaItems, startIndex, startPositionMs)
            }
        }

        /**
         * SimpleBasePlayer reduces every seek-like request to an index and a position. Each [seekCommand] goes back to the matching
         * method of [delegate] instead, so the inner layer's own handling of each applies.
         */
        internal fun dispatchSeek(delegate: Player, mediaItemIndex: Int, positionMs: Long, seekCommand: Int) {
            when (seekCommand) {
                Player.COMMAND_SEEK_TO_NEXT -> delegate.seekToNext()
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> delegate.seekToNextMediaItem()
                Player.COMMAND_SEEK_TO_PREVIOUS -> delegate.seekToPrevious()
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> delegate.seekToPreviousMediaItem()
                Player.COMMAND_SEEK_BACK -> delegate.seekBack()
                Player.COMMAND_SEEK_FORWARD -> delegate.seekForward()
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> delegate.seekTo(positionMs)
                Player.COMMAND_SEEK_TO_DEFAULT_POSITION ->
                    if (mediaItemIndex == C.INDEX_UNSET || mediaItemIndex == delegate.currentMediaItemIndex) {
                        delegate.seekToDefaultPosition()
                    } else {
                        delegate.seekToDefaultPosition(mediaItemIndex)
                    }
                else ->
                    if (mediaItemIndex == C.INDEX_UNSET) delegate.seekTo(positionMs) else delegate.seekTo(mediaItemIndex, positionMs)
            }
        }
    }
}
