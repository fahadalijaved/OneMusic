package com.fahadali.onemusic.engine.playback.video

/** The two sides of the Song / Video switch. */
enum class VideoMode { SONG, VIDEO }

/**
 * Song or Video, per track, for this session (the life of the playback service).
 *
 * "Play songs instead of music videos" ([preferSongs]) decides the default: on, every track plays as its song (a music video is
 * heard as the song it is of, and shows the cover); off, a music video plays as a video. A song (a catalogue track) is a song by
 * default either way: YouTube Music does not turn a song into its video unless asked.
 *
 * The switch overrides the default for the track it is used on ([choose]), and for the other half of its pair, so going from the
 * song to its video and back lands on the same choice. The override is remembered until the service stops, so a track that comes
 * round again (repeat, going back) plays the way it was last chosen.
 */
class VideoChoice(private val preferSongs: () -> Boolean) {

    private val chosen = HashMap<String, VideoMode>()

    /** How [videoId] plays: the switch's choice for it, else the default for a track that [isVideo] (or not). */
    fun modeFor(videoId: String, isVideo: Boolean): VideoMode =
        chosen[videoId] ?: defaultFor(isVideo)

    /** The default for a track that [isVideo]: a video when it is one and songs are not preferred. */
    fun defaultFor(isVideo: Boolean): VideoMode = if (isVideo && !preferSongs()) VideoMode.VIDEO else VideoMode.SONG

    /** The switch set [mode] for every id in [ids] (a track and the other half of its pair). */
    fun choose(mode: VideoMode, vararg ids: String?) {
        for (id in ids) if (id != null) chosen[id] = mode
    }

    /** Whether [videoId] was switched to [VideoMode.VIDEO] by hand in this session. */
    fun choseVideo(videoId: String): Boolean = chosen[videoId] == VideoMode.VIDEO

    /** Forgets every choice (a new session). */
    fun clear() = chosen.clear()
}
