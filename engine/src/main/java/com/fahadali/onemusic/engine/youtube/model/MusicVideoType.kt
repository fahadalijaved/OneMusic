package com.fahadali.onemusic.engine.youtube.model

import com.fahadali.onemusic.engine.model.Song

/**
 * What YouTube Music says a track is, as `musicVideoType` names it: on the watch endpoint of every queue row of a `next` response
 * (`watchEndpointMusicSupportedConfigs.watchEndpointMusicConfig.musicVideoType`) and in a `player` response's `videoDetails`.
 *
 * [ATV] is a catalogue song: its "video" is the cover standing still. [OMV] is the artist's official music video, [UGC] any other
 * upload, [OFFICIAL_SOURCE_MUSIC] a video from an artist's own channel that is not the official one. Those three have a picture worth
 * showing ([hasPicture]).
 */
enum class MusicVideoType(val wire: String) {
    ATV("MUSIC_VIDEO_TYPE_ATV"),
    OMV("MUSIC_VIDEO_TYPE_OMV"),
    UGC("MUSIC_VIDEO_TYPE_UGC"),
    OFFICIAL_SOURCE_MUSIC("MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC"),
    PODCAST_EPISODE("MUSIC_VIDEO_TYPE_PODCAST_EPISODE"),
    PRIVATELY_OWNED_TRACK("MUSIC_VIDEO_TYPE_PRIVATELY_OWNED_TRACK"),
    ;

    /** A video with a moving picture, as opposed to a song, an episode or an upload of a song. */
    val hasPicture: Boolean get() = this == OMV || this == UGC || this == OFFICIAL_SOURCE_MUSIC

    companion object {
        /** The type [wire] names, or null for none or one this build does not know. */
        fun of(wire: String?): MusicVideoType? = wire?.let { w -> entries.firstOrNull { it.wire == w } }
    }
}

/**
 * The two halves of YouTube Music's Song / Video switch for one track, read off a `next` response: the track's own type, the other
 * half as a queue row, its type, and how the two line up in time (from the track's side). [other]'s `isVideo` is set from the
 * types, so it can stand in a queue row as it is.
 */
data class SongVideoPair(
    val ownType: MusicVideoType?,
    val other: Song,
    val otherType: MusicVideoType?,
    val timeMap: VersionTimeMap?,
) {
    /** The track itself is the video half (its type says so, or the other half is the song). */
    val ownIsVideo: Boolean get() = ownType?.hasPicture ?: (otherType == MusicVideoType.ATV)

    /** The same pair seen from [other]'s side, [own] being the track this one was read for. */
    fun reversed(own: Song): SongVideoPair = SongVideoPair(
        ownType = otherType,
        other = own.copy(isVideo = ownIsVideo, isVideoOrigin = ownIsVideo),
        otherType = ownType,
        timeMap = timeMap?.inverted(),
    )
}
