package com.fahadali.onemusic.engine.playback.stream

import java.util.concurrent.CopyOnWriteArrayList

/** The stream a resolve settled on: what a "stream info" row shows. [via] names the path that found it. */
data class StreamInfo(
    val videoId: String,
    val kbps: Int,
    val mimeType: String,
    val via: String,
)

/** A step of finding a track's stream, as the stream status names it while the listener waits. */
enum class ResolveStep {
    /** Asking YouTube's player clients for the track's streams. */
    ASKING,

    /** Checking that the address picked really serves bytes. */
    CHECKING,

    /** The fallback: reading the track's own page for its streams. */
    EXTRACTING,
}

/**
 * Where the resolver reports the stream it picked for each track, and the steps it takes to find one. The container carries no
 * bitrate, so this is the only place the real figure is known. [onStreamPicked] is set once by whoever publishes it (the runtime
 * state); [listeners] are added and removed by the playback service. Everything here is called on the resolver's threads, so a
 * listener only hands the value on.
 */
object StreamEvents {
    @Volatile
    var onStreamPicked: ((StreamInfo) -> Unit)? = null

    /** Hears every step and pick; each method has an empty default. */
    interface Listener {
        fun stepStarted(videoId: String, step: ResolveStep) = Unit
        fun stepFinished(videoId: String, step: ResolveStep, tookMs: Long) = Unit
        fun picked(info: StreamInfo) = Unit
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun picked(info: StreamInfo) {
        onStreamPicked?.invoke(info)
        for (l in listeners) l.picked(info)
    }

    fun stepStarted(videoId: String, step: ResolveStep) {
        for (l in listeners) l.stepStarted(videoId, step)
    }

    fun stepFinished(videoId: String, step: ResolveStep, tookMs: Long) {
        for (l in listeners) l.stepFinished(videoId, step, tookMs)
    }
}

/** The stream the resolver picked last, for a "stream info" row; null until one was picked this run. */
val LAST_STREAM = com.fahadali.onemusic.engine.runtime.RuntimeKey<StreamInfo?>("last_stream", null)
