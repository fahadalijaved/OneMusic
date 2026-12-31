package com.fahadali.onemusic.engine.net

/**
 * What the app tells the network engine at start, held apart from the engine itself: setting these on the main thread in
 * `Application.onCreate` loads no HTTP client and no engine object (those are made on first use, off the main thread). The engine's
 * objects read them from here ([Http.appVersion], the innertube language, the stream resolver's ceiling and Premium, InnerTubeX's
 * debug lines).
 */
object EngineConfig {
    /** The app's version name, for the `OneMusic/<version>` agent on non-YouTube requests. */
    @Volatile
    var appVersion: String = ""

    /** The app's own language when the listener picked one apart from the system's; null follows the JVM default. */
    @Volatile
    var appLanguage: () -> String? = { null }

    /** Whether InnerTubeX's DEBUG lines reach the track log (debug builds). */
    @Volatile
    var debugLogging: Boolean = false

    /** The stream bitrate ceiling in force, read at each resolve. */
    @Volatile
    var maxKbps: () -> Int = { Int.MAX_VALUE }

    /** Whether the listener says their account has YouTube Premium, read at each resolve. */
    @Volatile
    var premiumAudio: () -> Boolean = { false }
}
