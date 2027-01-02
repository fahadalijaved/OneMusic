package com.fahadali.onemusic.widget

import android.content.SharedPreferences
import androidx.media3.common.Player

/**
 * What the widgets draw: the current song as the playback service last published it. Kept in [WidgetStore] because a widget outlives
 * the app's process: it is on the home screen after the app is gone, after a restart, and before the service has started.
 *
 * [playing] follows the player's play-when-ready, not whether sound is coming out yet: a tap on play shows pause at once, while a
 * stream is still being found, as the notification does.
 */
data class NowPlaying(
    val mediaId: String?,
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String? = null,
    val playing: Boolean = false,
    val hasNext: Boolean = false,
    val liked: Boolean = false,
    val canLike: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    /** One of the player's repeat modes. */
    val repeat: Int = Player.REPEAT_MODE_OFF,
    /** The next songs in the queue (at most [UP_NEXT]), for the large widget. */
    val upNext: List<Line> = emptyList(),
    /** What the queue was made from: a list's key, or its name for one without ([from]). */
    val from: String? = null,
) {
    /** A song's title and artist, and its cover. */
    data class Line(val title: String, val artist: String, val art: String? = null)

    val idle: Boolean get() = mediaId == null

    /** How far through the song, 0 to [PROGRESS_MAX]; 0 when its length is not known. */
    val progress: Int
        get() = if (durationMs <= 0L) 0 else (positionMs.coerceIn(0L, durationMs) * PROGRESS_MAX / durationMs).toInt()

    fun write(prefs: SharedPreferences) {
        prefs.edit().apply {
            putString(K_ID, mediaId)
            putString(K_TITLE, title)
            putString(K_ARTIST, artist)
            putString(K_ART, artworkUrl)
            putBoolean(K_PLAYING, playing)
            putBoolean(K_NEXT, hasNext)
            putBoolean(K_LIKED, liked)
            putBoolean(K_CAN_LIKE, canLike)
            putLong(K_POSITION, positionMs)
            putLong(K_DURATION, durationMs)
            putBoolean(K_SHUFFLE, shuffle)
            putInt(K_REPEAT, repeat)
            putString(K_FROM, from)
            for (i in 0 until UP_NEXT) {
                val line = upNext.getOrNull(i)
                putString("$K_UP_NEXT${i}_title", line?.title)
                putString("$K_UP_NEXT${i}_artist", line?.artist)
                putString("$K_UP_NEXT${i}_art", line?.art)
            }
        }.apply()
    }

    companion object {
        val EMPTY = NowPlaying(mediaId = null)

        const val UP_NEXT = 6
        const val PROGRESS_MAX = 1000

        /** [NowPlaying.from] of a queue made from the list [key], or from one that has only a [title] (Favourites). */
        fun from(key: String?, title: String?): String? = key ?: title?.let { "=$it" }

        fun read(prefs: SharedPreferences): NowPlaying {
            val id = prefs.getString(K_ID, null) ?: return EMPTY
            return NowPlaying(
                mediaId = id,
                title = prefs.getString(K_TITLE, "").orEmpty(),
                artist = prefs.getString(K_ARTIST, "").orEmpty(),
                artworkUrl = prefs.getString(K_ART, null),
                playing = prefs.getBoolean(K_PLAYING, false),
                hasNext = prefs.getBoolean(K_NEXT, false),
                liked = prefs.getBoolean(K_LIKED, false),
                canLike = prefs.getBoolean(K_CAN_LIKE, false),
                positionMs = prefs.getLong(K_POSITION, 0L),
                durationMs = prefs.getLong(K_DURATION, 0L),
                shuffle = prefs.getBoolean(K_SHUFFLE, false),
                repeat = prefs.getInt(K_REPEAT, Player.REPEAT_MODE_OFF),
                from = prefs.getString(K_FROM, null),
                upNext = (0 until UP_NEXT).mapNotNull { i ->
                    prefs.getString("$K_UP_NEXT${i}_title", null)?.let {
                        Line(it, prefs.getString("$K_UP_NEXT${i}_artist", "").orEmpty(), prefs.getString("$K_UP_NEXT${i}_art", null))
                    }
                },
            )
        }

        private const val K_ID = "np_media_id"
        private const val K_TITLE = "np_title"
        private const val K_ARTIST = "np_artist"
        private const val K_ART = "np_artwork"
        private const val K_PLAYING = "np_playing"
        private const val K_NEXT = "np_has_next"
        private const val K_LIKED = "np_liked"
        private const val K_CAN_LIKE = "np_can_like"
        private const val K_POSITION = "np_position"
        private const val K_DURATION = "np_duration"
        private const val K_SHUFFLE = "np_shuffle"
        private const val K_REPEAT = "np_repeat"
        private const val K_FROM = "np_from"
        private const val K_UP_NEXT = "np_up_next_"
    }
}
