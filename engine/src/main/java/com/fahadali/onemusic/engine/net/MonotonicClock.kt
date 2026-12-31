package com.fahadali.onemusic.engine.net

/**
 * Milliseconds on a monotonic clock. The app installs
 * `SystemClock.elapsedRealtime`, which keeps counting through deep sleep; unit
 * tests keep the JVM's own.
 */
object MonotonicClock {
    private val origin = System.nanoTime()

    @Volatile
    var nowMs: () -> Long = { (System.nanoTime() - origin) / 1_000_000L }
}
