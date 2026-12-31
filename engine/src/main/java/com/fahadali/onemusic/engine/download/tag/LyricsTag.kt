package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsResult
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.parse.toEnhancedLrc
import com.fahadali.onemusic.engine.lyrics.parse.toLrc
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.DebugLog as Log
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** The lyrics a download writes into its file ([LyricsTag]); [None] writes none. */
fun interface DownloadLyrics {
    /** [song]'s lyrics ready to embed, or null (none, turned off, or the lookup failed). Never throws but for cancellation. */
    suspend fun find(song: Song): LyricsTag.Embeddable?

    companion object {
        val None = DownloadLyrics { null }
    }
}

/**
 * The lyrics to write into a song being downloaded, as LRC text: the same lookup the player makes ([LyricsRepository.forTrack]: the
 * same sources, in the same order, through the same cache, so the player finds them later with no request), turned into the two
 * strings [MediaTagger] puts in a file.
 *
 * A download is the moment: the lyrics are fetched over the connection already good enough for the audio, and they land in the file,
 * so they play offline, survive the app's data being cleared, and go with the song if it is copied off the phone.
 *
 * Gated on Settings > Lyrics > Save lyrics with downloads ([Keys.LYRICS_IN_DOWNLOADS]); the sources asked are the ones turned on there.
 * Never throws for anything but cancellation: a download that otherwise worked is never undone by a lyrics server being down.
 */
class LyricsTag(
    private val repository: () -> LyricsRepository,
    private val settings: SettingsStore,
    private val timeoutMs: Long = LOOKUP_MS,
) : DownloadLyrics {

    /**
     * One song's lyrics in the two forms a file holds: [plain] (LRC, or plain lines) in the container's own lyrics field where every
     * player looks, and [enhanced] (the word timings kept) in OneMusic's own field, null when the source was not word-synced.
     */
    class Embeddable(val plain: String, val enhanced: String?)

    override suspend fun find(song: Song): Embeddable? {
        if (!settings[Keys.LYRICS_IN_DOWNLOADS]) return null
        val found = try {
            withTimeoutOrNull(timeoutMs) { repository().forTrack(LyricsTrack.of(song)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "no lyrics to save: ${e.javaClass.simpleName}")
            null
        }
        return (found as? LyricsResult.Found)?.let { embeddable(it.lines) }
    }

    companion object {
        private const val TAG = "OM/Lyrics"

        /**
         * How long a finished download may wait on its lyrics. It is started with the transfer, so by the time the file is ready the
         * answer has usually been in for a while; this is the ceiling for when it has not (a short song on a fast connection, a
         * source that stopped answering), after which the song is saved without lyrics.
         */
        const val LOOKUP_MS = 30_000L

        /**
         * The most LRC one song may put in its file: a long song's sheet is a few thousand characters, so this is a ceiling on a
         * malformed answer, not a judgement on songs. The word-timed form gets twice as much (its stamps roughly double it).
         */
        const val MAX_LRC_CHARS = 64_000

        /** [lines] as what goes into a file, or null when there is nothing worth writing. */
        fun embeddable(lines: List<LyricLine>): Embeddable? {
            // An instrumental, or timing with no words, would be a column of bare stamps: not lyrics.
            if (lines.none { it.text.isNotBlank() }) return null
            val lrc = lines.toLrc()
            if (lrc.isBlank()) return null
            if (lrc.length > MAX_LRC_CHARS) {
                Log.w(TAG, "lyrics of ${lrc.length} chars not saved")
                return null
            }
            val enhanced = lines.toEnhancedLrc().takeIf { it.isNotBlank() && it.length <= MAX_LRC_CHARS * 2 }
            return Embeddable(lrc, enhanced)
        }
    }
}
