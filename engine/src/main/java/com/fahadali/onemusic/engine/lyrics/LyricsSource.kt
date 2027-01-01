package com.fahadali.onemusic.engine.lyrics

/**
 * Where lyrics can come from.
 *
 * [EMBEDDED] is the song's own file (a song on the phone, or a download): always asked first, never listed in Settings, never a
 * network request. The others are network sources; the listener turns them on and orders them in Settings ([word] is how
 * `Keys.LYRICS_SOURCES` and the cache name each one, so it never changes once shipped). Their names and descriptions shown in the
 * app are app strings.
 */
enum class LyricsSource(
    /** The stable name in settings, the cache and the per-song choices. */
    val word: String,
    /** Whether it can answer word by word (only then is waiting on it worth it once a line-timed answer is in). */
    val wordSynced: Boolean,
    /** Whether asking it is a network request. */
    val network: Boolean = true,
) {
    EMBEDDED("embedded", wordSynced = true, network = false),
    YOUTUBE_MUSIC("youtube_music", wordSynced = false),
    LRCLIB("lrclib", wordSynced = false),
    LRC_RED("lrc_red", wordSynced = true),
    KUGOU("kugou", wordSynced = false),
    NETEASE("netease", wordSynced = true),
    ;

    companion object {
        /** The network sources a listener can turn on and order, in the order a fresh install lists them. */
        val offered: List<LyricsSource> = listOf(YOUTUBE_MUSIC, LRCLIB, LRC_RED, KUGOU, NETEASE)

        /** What a fresh install asks: YouTube Music, then LRCLIB. Other sources are opt-in. */
        val DEFAULT_WORDS: List<String> = listOf(YOUTUBE_MUSIC.word, LRCLIB.word)

        /** The source named [word]; null for a word this version does not know. */
        fun of(word: String?): LyricsSource? = entries.firstOrNull { it.word == word }

        /** The sources turned on in [words] (the setting), in its order; unknown words and the file's own lyrics are skipped. */
        fun enabled(words: List<String>): List<LyricsSource> =
            words.mapNotNull(::of).filter { it in offered }.distinct()

        /**
         * Every offered source for the Settings list: the ones turned on first, in [words]' order, then the rest in [offered] order
         * (so a source added in a later version lands at the end, off).
         */
        fun ordered(words: List<String>): List<LyricsSource> {
            val on = enabled(words)
            return on + offered.filterNot { it in on }
        }
    }
}
