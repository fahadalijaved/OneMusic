package com.fahadali.onemusic.engine.playback.video

import com.fahadali.onemusic.engine.playback.stream.StreamQuality
import com.fahadali.onemusic.engine.runtime.NetworkState

/**
 * How big a music video's picture may be. The picture is an adaptive video-only stream merged with the song's own audio, so this
 * only bounds the picture: the audio keeps the streaming quality setting.
 *
 *  - Wi-Fi (unmetered): at most [WIFI_HEIGHT] (720p), plenty for a picture the width of the phone.
 *  - Mobile data or any metered connection: at most [METERED_HEIGHT] (480p), and [SAVER_HEIGHT] (360p) when the mobile streaming
 *    quality is set to Low.
 *  - Offline: the lower of the two, like the audio ceiling, so whichever connection comes back gets nothing over its own.
 *
 * Heights are the short side of the picture, which is what "720p" means for a portrait video too.
 */
object VideoQuality {
    const val WIFI_HEIGHT = 720
    const val METERED_HEIGHT = 480
    const val SAVER_HEIGHT = 360

    /** The tallest picture to ask for on [network], with the mobile streaming quality [mobileLevel] ([StreamQuality]). */
    fun maxHeightFor(network: NetworkState, mobileLevel: String): Int {
        val metered = if (mobileLevel == StreamQuality.LOW) SAVER_HEIGHT else METERED_HEIGHT
        return when (network) {
            NetworkState.UNMETERED -> WIFI_HEIGHT
            NetworkState.METERED -> metered
            NetworkState.OFFLINE -> minOf(WIFI_HEIGHT, metered)
        }
    }

    /**
     * The height to ask for, given every height the video is offered at ([offered], any order; empty when not known yet): the
     * tallest one not over [cap], or the smallest offered when all are over it (a 1080p-only upload still plays, just above the
     * cap). [cap] itself when nothing is known.
     */
    fun pick(offered: List<Int>, cap: Int): Int {
        val heights = offered.filter { it > 0 }
        if (heights.isEmpty()) return cap
        return heights.filter { it <= cap }.maxOrNull() ?: heights.min()
    }

    /** "720p" for a [width] x [height] picture (the short side), or null when its size is not known. */
    fun label(width: Int, height: Int): String? {
        val short = when {
            width > 0 && height > 0 -> minOf(width, height)
            height > 0 -> height
            else -> return null
        }
        return "${short}p"
    }
}
