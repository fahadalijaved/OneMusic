package com.fahadali.onemusic.ui.player.lyrics

import android.view.Choreographer

/**
 * The lyrics' one frame callback. It is posted only while every gate is open: the view is [attached], the lyrics are [shown] (on
 * screen, the sheet settled open), the screen is [started], and the song is [playing] or a settle animation is in flight
 * ([settling]). When playback pauses one last frame is drawn and nothing more is posted; closing any other gate takes the callback
 * back at once. A paused, hidden or stopped screen does no per-frame work at all.
 */
class LyricsFrameLoop(
    private val target: Target,
    private val choreographer: () -> Choreographer = { Choreographer.getInstance() },
) : Choreographer.FrameCallback {

    /** What the loop drives. */
    fun interface Target {
        /** One frame at Choreographer's [frameTimeNanos]. */
        fun onLyricsFrame(frameTimeNanos: Long)
    }

    var attached = false
        set(value) {
            field = value
            sync()
        }

    var shown = false
        set(value) {
            field = value
            sync()
        }

    var started = false
        set(value) {
            field = value
            sync()
        }

    var playing = false
        set(value) {
            field = value
            sync()
        }

    var settling = false
        set(value) {
            field = value
            sync()
        }

    /** Whether a frame callback is posted right now. */
    var posted = false
        private set

    /** Frames run (tests). */
    var frames = 0
        private set

    /** The gates that hold whatever the song does. */
    private val visible: Boolean get() = attached && shown && started

    private val wanted: Boolean get() = visible && (playing || settling)

    private fun sync() {
        when {
            wanted -> post()
            // Paused while a frame was already asked for: that frame still runs (the last one), and posts nothing after it.
            posted && visible -> Unit
            posted -> {
                choreographer().removeFrameCallback(this)
                posted = false
            }
        }
    }

    private fun post() {
        if (posted) return
        posted = true
        choreographer().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        posted = false
        if (!visible) return
        frames++
        target.onLyricsFrame(frameTimeNanos)
        if (wanted) post()
    }

    /** Takes the callback back (detached, stopped). */
    fun stop() {
        if (posted) choreographer().removeFrameCallback(this)
        posted = false
    }
}
