package com.fahadali.onemusic.engine.lyrics

/** How finely a song's lyrics are timed. */
enum class LyricsSync {
    /** Each word (or syllable) has its own time: the sweep runs word by word. */
    WORD,

    /** Each line has a time: a line lights up whole when it starts. */
    LINE,

    /** Plain text, no times: shown as a page to read. */
    NONE,
    ;

    companion object {
        fun of(lines: List<LyricLine>): LyricsSync = when {
            lines.any { it.isWordSynced || it.background?.isWordSynced == true } -> WORD
            lines.any { it.timeMs > 0L } -> LINE
            else -> NONE
        }
    }
}

/** Where one source stands for a song, for the source sheet's rows. */
enum class ProviderState {
    /** Not asked (turned off, or the race was won before it answered). */
    NOT_FETCHED,

    /** Asked; no answer yet. */
    FETCHING,

    /** It has lyrics for this song. */
    FOUND,

    /** It has none (or could not be reached). */
    NOT_FOUND,
}

/** What a lookup came to. */
sealed interface LyricsResult {

    /**
     * Lyrics, from [source]. [others] says how every source asked fared, so the source sheet can offer the rest without asking
     * again.
     */
    data class Found(
        val source: LyricsSource,
        val lines: List<LyricLine>,
        val sync: LyricsSync = LyricsSync.of(lines),
        val others: Map<LyricsSource, ProviderState> = emptyMap(),
    ) : LyricsResult

    /** No source had any; [tried] lists the ones asked. */
    data class NotFound(val tried: List<LyricsSource>) : LyricsResult

    /** Offline (no network, a captive portal, or Offline mode) and nothing kept for this song. Never cached. */
    data object Offline : LyricsResult

    /** Something unexpected went wrong. The screens treat it as not found; it is never cached. */
    data object Error : LyricsResult
}
