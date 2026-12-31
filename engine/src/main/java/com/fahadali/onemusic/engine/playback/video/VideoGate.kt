package com.fahadali.onemusic.engine.playback.video

/**
 * When the picture is loaded and shown, and when the music carries on as audio alone.
 *
 * The picture needs somewhere to go: Now Playing hands the player a surface while it is on screen in Video mode, and takes it back
 * when the page closes, the app goes to the background or the screen locks ([onSurface]). Without a surface the video track is
 * switched off, so the song keeps playing from the same stream without spending a byte on video; with one again, it is switched
 * back on and the picture picks up at the playhead.
 *
 * A surface that goes away is given [graceMs] to come back before the track is switched off: a fold, a turn of the phone or a
 * theme change recreates the page and its surface within a frame or two, and switching off and on again for that would cost a
 * reload of the picture for nothing. The Song side of the switch, on the other hand, turns the picture off at once.
 *
 * Plain state, no clock or thread of its own: the playback service feeds it and asks [decide] (main thread).
 */
class VideoGate(private val graceMs: Long = GRACE_MS) {

    /** What to do now. */
    data class Decision(
        /** The player's video track should be on (loading and rendering the picture). */
        val videoOn: Boolean,
        /** The track wants its picture and the screen is there for it, but the player is not playing the picture source yet. */
        val needsPicture: Boolean,
        /** Ask again this many ms from now (the grace ends); null when nothing is pending. */
        val recheckInMs: Long?,
    )

    private var surface = false
    private var lostAt = NEVER

    /** Whether a surface is attached now. */
    val hasSurface: Boolean get() = surface

    /** A surface was attached ([attached]) or taken back, at [nowMs]. */
    fun onSurface(attached: Boolean, nowMs: Long) {
        if (attached == surface) return
        surface = attached
        lostAt = if (attached) NEVER else nowMs
    }

    /**
     * The decision for a track in [mode], whose picture source the player is playing ([merged]) or not, at [nowMs]. [available]:
     * the track has a picture at all (false after a picture failed, or for a song with no video).
     */
    fun decide(mode: VideoMode, available: Boolean, merged: Boolean, nowMs: Long): Decision {
        if (mode != VideoMode.VIDEO || !available) return Decision(videoOn = false, needsPicture = false, recheckInMs = null)
        if (surface) return Decision(videoOn = merged, needsPicture = !merged, recheckInMs = null)
        if (lostAt == NEVER) return Decision(videoOn = false, needsPicture = false, recheckInMs = null)
        val left = lostAt + graceMs - nowMs
        return if (left > 0 && merged) {
            Decision(videoOn = true, needsPicture = false, recheckInMs = left)
        } else {
            Decision(videoOn = false, needsPicture = false, recheckInMs = null)
        }
    }

    companion object {
        /** Long enough for the page to be made again after a fold or a turn; short enough not to stream video to a locked phone. */
        const val GRACE_MS = 1_500L

        private const val NEVER = Long.MIN_VALUE
    }
}
