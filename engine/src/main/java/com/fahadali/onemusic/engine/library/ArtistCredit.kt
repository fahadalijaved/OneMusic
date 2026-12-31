package com.fahadali.onemusic.engine.library

/**
 * The lead artist of a credit: who a song is filed under in the Artists tab and in listening history.
 *
 * Split on punctuation and feature markers (`,`, `&`, `x`, `feat.`, `ft.`, `featuring`), which is how the files and catalogues
 * join two artists. " and " and " with " are left alone: they are as often part of a band's own name ("Florence and the Machine").
 * A name is still split wrongly now and then ("Simon & Garfunkel"); not splitting would give every collaboration a row of its own.
 */
object ArtistCredit {

    private val separators = Regex(
        """\s*,\s*|\s+&\s+|\s*＆\s*|\s+x\s+|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+""",
        RegexOption.IGNORE_CASE,
    )

    @Volatile private var last: Pair<String, String?>? = null

    /** The first artist named in [credit], or null for a blank one. Remembers the last answer: playback asks about one credit often. */
    fun primary(credit: String): String? {
        last?.let { (raw, name) -> if (raw == credit) return name }
        val name = credit.split(separators).firstOrNull { it.isNotBlank() }?.trim()?.takeIf { it.isNotEmpty() }
        last = credit to name
        return name
    }
}
