package com.fahadali.onemusic.engine.playback

import android.os.Bundle
import androidx.core.os.bundleOf
import com.fahadali.onemusic.engine.lyrics.LyricLine

/**
 * One UI asking the playing app for its song's lyrics (its lock screen and media surfaces). It sends the media session the custom
 * action [REQUEST], naming the track by the media id the session gave it, and listens for the session event [RESULT] with the words:
 * plain text, one line of the song on each line. No lyrics is an empty answer, so nothing waits for one.
 *
 * Whether One UI asks every app or only some is up to it; without a request nothing here runs.
 */
internal object SystemLyrics {

    private const val PREFIX = "com.samsung.android.servicebox.mediasession."

    /** The action One UI sends, with [EXTRA_MEDIA_ID]. */
    const val REQUEST = PREFIX + "action.REQUEST_LYRIC"

    /** The event it waits for, with [EXTRA_MEDIA_ID] and [EXTRA_LYRIC]. */
    const val RESULT = PREFIX + "action.RESULT_LYRIC"

    const val EXTRA_MEDIA_ID = PREFIX + "extra.MEDIA_ID"
    const val EXTRA_LYRIC = PREFIX + "extra.LYRIC"

    /** The most characters sent: an answer crosses to another process, where a very long one would be refused whole. */
    const val MAX_CHARS = 20_000

    /** Whether a request for [requested] is about [playing] (a request that names no track means the one playing). */
    fun isFor(requested: String?, playing: String): Boolean = requested.isNullOrEmpty() || requested == playing

    /** [lines] as One UI takes them: the words only, instrumental gaps left out. */
    fun text(lines: List<LyricLine>): String {
        val out = StringBuilder()
        for (line in lines) {
            val words = line.text.trim()
            if (words.isEmpty()) continue
            if (out.length + words.length + 1 > MAX_CHARS) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(words)
        }
        return out.toString()
    }

    fun answer(mediaId: String, lyric: String): Bundle = bundleOf(EXTRA_MEDIA_ID to mediaId, EXTRA_LYRIC to lyric)
}
