package com.fahadali.onemusic.ui.player.lyrics

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsSync

/** What the lyrics view shows (its states; see [LyricsView.show]). */
sealed interface LyricsContent {

    /** Still looking, with nothing kept for this song: the One UI spinner. */
    data object Loading : LyricsContent

    /**
     * Lyrics for the song with [key] (a new key is a new song: the list is placed afresh). [subs]: a translation or pronunciation drawn
     * small under each line, index for index with [lines] (null: none). [original]: the lines as their source has them, when [lines] are those
     * in other letters.
     */
    data class Lines(
        val key: String,
        val lines: List<LyricLine>,
        val sync: LyricsSync = LyricsSync.of(lines),
        val subs: List<LyricLine>? = null,
        val original: List<LyricLine> = lines,
    ) : LyricsContent

    /** No source has lyrics for this song. */
    data object NotFound : LyricsContent

    /** Offline with nothing kept for this song; [offlineMode] when Offline mode is the reason. */
    data class Offline(val offlineMode: Boolean) : LyricsContent

    /** The song has no words. */
    data object Instrumental : LyricsContent
}
