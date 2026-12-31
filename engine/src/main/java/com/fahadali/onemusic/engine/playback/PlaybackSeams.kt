package com.fahadali.onemusic.engine.playback

/*
 * Seams for features that reach into the player's every door: a shared listening party and a remote speaker (Cast, a watch), which
 * arrive in later phases, and a crossfade between tracks ([Crossfade]). The session player and the queue code call these instead of
 * the features themselves, so each plugs in without the transport code changing. Each has a "none" that does nothing.
 */

/** A shared listening party, when this phone is in one. */
interface PartyGate {
    /** Whether this phone is in a party. */
    val inParty: Boolean

    /** Whether the party's host has taken the controls: transport and queue edits are refused here. */
    val controlsLocked: Boolean

    /** Something the listener did locally (a skip, a queue edit) that the party should hear about. */
    fun onLocalIntent()

    /** Whether a play should wait for the party to start everyone at once (the party starts the player itself). */
    fun shouldDeferPlay(): Boolean

    /** A play or pause while the controls are locked; true when the party handled it and the player must not. */
    fun onLockedTransport(playing: Boolean): Boolean

    /**
     * Play was asked for and the party is about to start everyone: the deck waits, and controllers see a player that loads rather than
     * one that is paused.
     */
    val holdsPlay: Boolean

    /** The service itself changed what follows the song: more of a long list, AutoPlay's songs. Not the listener's doing, but the others need it. */
    fun onQueueChanged()

    /** The listener stopped the music, more than pausing it: this phone goes quiet, the party goes on. */
    fun onStopped()

    /** Something was asked for that [controlsLocked] refuses. */
    fun onRefused()

    /** Whether AutoPlay adds songs from this phone: in a party only its host's does, for everybody. */
    val addsAutoplay: Boolean

    /** No party: nothing is locked, deferred or reported. */
    object None : PartyGate {
        override val inParty = false
        override val controlsLocked = false
        override fun onLocalIntent() = Unit
        override fun shouldDeferPlay() = false
        override fun onLockedTransport(playing: Boolean) = false
        override val holdsPlay = false
        override fun onQueueChanged() = Unit
        override fun onStopped() = Unit
        override fun onRefused() = Unit
        override val addsAutoplay = true
    }
}

/**
 * A speaker other than the phone (Cast, a watch). While it is [active] the phone's own player is paused and its clock is stale, so
 * transport and position are the speaker's; the queue, the metadata and the commands stay the phone's.
 */
interface RemoteOutput {
    val active: Boolean
    val playWhenReady: Boolean
    val isPlaying: Boolean

    /** A Media3 Player.STATE_* value. */
    val playbackState: Int
    val positionMs: Long

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)

    /** No remote speaker: the phone plays. */
    object None : RemoteOutput {
        override val active = false
        override val playWhenReady = false
        override val isPlaying = false
        override val playbackState = 1 // Player.STATE_IDLE
        override val positionMs = 0L
        override fun play() = Unit
        override fun pause() = Unit
        override fun seekTo(positionMs: Long) = Unit
    }
}

/** A transition between tracks that takes time (a crossfade). */
interface TransitionState {
    /** Whether a transition into the next track is under way. */
    fun isTransitioning(): Boolean

    /** The listener asked for another track: a transition under way is abandoned. */
    fun onSkipRequested()

    /** Something interrupted playback (a pause, a seek, a queue edit): any visual of a transition stops. */
    fun cancelVisual()

    /** No transitions: tracks follow each other directly. */
    object None : TransitionState {
        override fun isTransitioning() = false
        override fun onSkipRequested() = Unit
        override fun cancelVisual() = Unit
    }
}

/** Where more of a long context comes from (the next page of a playlist). Local contexts have none. */
fun interface ContinuationSource {
    /** The page after [token], or null when there is none or it could not be read. */
    suspend fun more(token: String): Page?

    class Page(val songs: List<com.fahadali.onemusic.engine.model.Song>, val nextToken: String?)
}
