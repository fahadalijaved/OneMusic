package com.fahadali.onemusic.engine.sound

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.Metadata
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment

/**
 * How loud each song is against the common loudness ([TARGET_LUFS]), in dB over it: what YouTube Music says of a song, what a file's
 * tags say, else what was heard the last time it played. The last [MOST] songs are kept.
 */
class SongLoudness internal constructor(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    /** The gain that brings [songId] to the common loudness; 0 while nothing is known of it. */
    fun gainDb(songId: String): Float {
        if (!prefs.contains(songId)) return 0f
        return (-prefs.getFloat(songId, 0f)).coerceIn(-MOST_DOWN_DB, MOST_UP_DB)
    }

    fun knows(songId: String): Boolean = prefs.contains(songId)

    /** [songId] is [db] louder than the common loudness. */
    fun keep(songId: String, db: Float) {
        if (songId == KEY_SCHEMA || !db.isFinite() || (prefs.contains(songId) && prefs.getFloat(songId, 0f) == db)) return
        val edit = prefs.edit()
        if (prefs.all.size >= MOST) edit.clear()
        edit.putInt(KEY_SCHEMA, SCHEMA_VERSION).putFloat(songId, db).apply()
    }

    /** [songId] was heard at [lufs]. */
    fun heard(songId: String, lufs: Double) = keep(songId, (lufs - TARGET_LUFS).toFloat())

    companion object {
        /** YouTube Music's own, and close to what the other services play at. */
        const val TARGET_LUFS = -14.0
        const val MOST_DOWN_DB = 12f
        const val MOST_UP_DB = 6f
        const val PREFS_NAME = "onemusic_loudness"
        private const val MOST = 4_000
        private const val KEY_SCHEMA = "schema_version"
        private const val SCHEMA_VERSION = 1

        /** ReplayGain counts from -18 LUFS, Opus's own tag from -23. */
        private const val REPLAY_GAIN_LUFS = -18.0
        private const val R128_LUFS = -23.0

        /** What the playing file's tags say, in dB over the common loudness, or null. */
        @OptIn(UnstableApi::class)
        fun tagged(tracks: Tracks): Float? {
            for (group in tracks.groups) for (i in 0 until group.length) {
                val metadata = group.getTrackFormat(i).metadata ?: continue
                tagged(metadata)?.let { return it }
            }
            return null
        }

        @OptIn(UnstableApi::class)
        internal fun tagged(metadata: Metadata): Float? {
            for (i in 0 until metadata.length()) {
                val (name, value) = when (val entry = metadata[i]) {
                    is TextInformationFrame -> (entry.description ?: continue) to (entry.values.firstOrNull() ?: continue)
                    is InternalFrame -> entry.description to entry.text
                    is VorbisComment -> entry.key to entry.value
                    else -> continue
                }
                fromTag(name, value)?.let { return it }
            }
            return null
        }

        internal fun fromTag(name: String, value: String): Float? {
            val number = Regex("[-+]?\\d+([.]\\d+)?").find(value)?.value?.toDoubleOrNull() ?: return null
            val lufs = when (name.uppercase()) {
                "REPLAYGAIN_TRACK_GAIN" -> REPLAY_GAIN_LUFS - number
                "R128_TRACK_GAIN" -> R128_LUFS - number / 256
                else -> return null
            }
            return (lufs - TARGET_LUFS).toFloat()
        }
    }
}
