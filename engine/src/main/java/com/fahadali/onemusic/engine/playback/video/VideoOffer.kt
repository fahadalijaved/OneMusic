package com.fahadali.onemusic.engine.playback.video

import android.os.Bundle

/**
 * What Now Playing's Song / Video switch shows for the current track, as the playback service works it out and sends it to the app's
 * own screens ([com.fahadali.onemusic.engine.playback.SessionCommands.VIDEO_OFFER]).
 */
data class VideoOffer(
    /** The track this is about (the queue row's media id); the page ignores an offer about another song. */
    val mediaId: String? = null,
    /** The switch is shown: the track is a video, or a song YouTube Music pairs with its video. */
    val available: Boolean = false,
    /** The side the switch is on. */
    val mode: VideoMode = VideoMode.SONG,
    /** A frame of the picture is on the screen that has it now. On Video without one, it is still being found, loaded or decoded. */
    val drawn: Boolean = false,
    /** The picture could not be played for this track; the switch went back to Song. A short note, cleared by the next change. */
    val failed: Boolean = false,
    /** The picture's size, once the player knows it; 0 before. */
    val width: Int = 0,
    val height: Int = 0,
) {
    /** The picture's width over its height; 16:9 until the player knows better. */
    val aspect: Float get() = if (width > 0 && height > 0) width.toFloat() / height else DEFAULT_ASPECT

    fun toBundle(): Bundle = Bundle().apply {
        putString(K_MEDIA, mediaId)
        putBoolean(K_AVAILABLE, available)
        putInt(K_MODE, mode.ordinal)
        putBoolean(K_DRAWN, drawn)
        putBoolean(K_FAILED, failed)
        putInt(K_WIDTH, width)
        putInt(K_HEIGHT, height)
    }

    companion object {
        val NONE = VideoOffer()

        const val DEFAULT_ASPECT = 16f / 9f

        /** An offer read back from [toBundle]'s output; [NONE] for a bundle that is not one. */
        fun fromBundle(b: Bundle): VideoOffer {
            if (!b.containsKey(K_AVAILABLE)) return NONE
            return VideoOffer(
                mediaId = b.getString(K_MEDIA),
                available = b.getBoolean(K_AVAILABLE),
                mode = VideoMode.entries.getOrElse(b.getInt(K_MODE)) { VideoMode.SONG },
                drawn = b.getBoolean(K_DRAWN),
                failed = b.getBoolean(K_FAILED),
                width = b.getInt(K_WIDTH),
                height = b.getInt(K_HEIGHT),
            )
        }

        private const val K = "om.video."
        private const val K_MEDIA = K + "media"
        private const val K_AVAILABLE = K + "available"
        private const val K_MODE = K + "mode"
        private const val K_DRAWN = K + "drawn"
        private const val K_FAILED = K + "failed"
        private const val K_WIDTH = K + "width"
        private const val K_HEIGHT = K + "height"
    }
}
