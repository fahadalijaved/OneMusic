package com.fahadali.onemusic.engine.playback.stream

/**
 * The streaming quality ladder (YouTube only): the values of Keys.STREAM_QUALITY_WIFI and Keys.STREAM_QUALITY_MOBILE, and the
 * bitrate ceiling each puts on the resolver.
 *
 *  - [LOW]: Opus around 50-70 kbps, about 30 MB an hour.
 *  - [NORMAL]: AAC 128 or Opus up to 130 kbps, about 60 MB an hour.
 *  - [HIGH]: the best stream there is (Opus around 160 kbps; 256 kbps with Premium), about 75 MB an hour.
 */
object StreamQuality {
    const val LOW = "low"
    const val NORMAL = "normal"
    const val HIGH = "high"

    val ALL = listOf(LOW, NORMAL, HIGH)

    /** The bitrate ceiling of [level]; anything not on the ladder reads as [HIGH]. */
    fun maxKbps(level: String): Int = when (level) {
        LOW -> LOW_KBPS
        NORMAL -> NORMAL_KBPS
        else -> Int.MAX_VALUE
    }

    const val LOW_KBPS = 64
    const val NORMAL_KBPS = 130
}
