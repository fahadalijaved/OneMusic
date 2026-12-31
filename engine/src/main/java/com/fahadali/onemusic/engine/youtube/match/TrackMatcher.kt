package com.fahadali.onemusic.engine.youtube.match

import com.fahadali.onemusic.engine.model.Song
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Finds the YouTube Music track that is a song on the phone (a radio or AutoPlay seeded by a local file), or the song a music video
 * promotes: what to search for, and which search row really is the recording.
 *
 * A title is taken apart into the title proper ([TitleParts.core], must agree), the words that mean another take ([TitleParts.versions]:
 * remix, live, acoustic; must agree both ways) and the packaging dropped with brackets and dashes ([TitleParts.context]: a film, "Official
 * Video"; only a tie-break). Artist and length are then checked: a shared credit when both sides name one, a length within
 * [DURATION_LIMIT_SEC]. Latin letters are compared without their accents ("Şımarık" files "Simarik"); other scripts keep their marks.
 */
object TrackMatcher {

    /** The recording looked for, as much as the queue knows of it. */
    data class Target(
        val title: String,
        val artist: String = "",
        /** Length in whole seconds; null when unknown. */
        val durationSec: Int? = null,
        val album: String? = null,
        val isExplicit: Boolean? = null,
        /** A music video: its length includes the picture's intro and outro. */
        val isVideo: Boolean = false,
    )

    fun targetOf(song: Song) = Target(song.title, song.artist, secondsOf(song.durationText), song.albumName, song.isExplicit, song.isVideo)

    /**
     * What to type into the search, best first: the title without its packaging and the lead artist, then the title alone (for rows
     * credited to someone else, a composer or a film). Never the raw title: "Song (From "Film")" finds nothing filed as "Song".
     */
    fun queries(target: Target): List<String> {
        val title = parseTitle(target.title, target.artist).let { (it.words + it.versions).joinToString(" ") }
        if (title.isBlank()) return emptyList()
        val artist = primaryArtist(target.artist)
        return (if (artist.isBlank()) listOf(title) else listOf("$title $artist", title)).distinct()
    }

    /** The best of [candidates] that is [target], or null when none is (a normal answer). */
    fun best(candidates: List<Song>, target: Target): Song? =
        candidates.mapNotNull { c -> score(c, target)?.let { c to it } }
            .let { scored ->
                // Rows naming the artist asked for push out any that only agree on length.
                val credited = scored.filter { (c, _) -> artistScore(target.artist, c.artist) != null }
                credited.ifEmpty { scored }
            }
            .maxByOrNull { it.second }?.first

    /** Whether [candidate] is the recording [title] by [artist] (of [durationSec] seconds when known). */
    fun matches(candidate: Song, title: String, artist: String, durationSec: Int? = null): Boolean =
        score(candidate, Target(title, artist, durationSec)) != null

    /** How sure [candidate] is [target], or null when it is not. */
    fun score(candidate: Song, target: Target): Int? {
        val wanted = parseTitle(target.title, target.artist)
        val got = parseTitle(candidate.title, candidate.artist)
        if (wanted.core.isBlank() || got.core.isBlank()) return null
        val sameTitle = when {
            wanted.core == got.core -> true
            isTranslationMatch(wanted, got) -> true
            wanted.core.length <= 3 || got.core.length <= 3 -> false
            else -> wanted.core.contains(got.core) || got.core.contains(wanted.core)
        }
        if (!sameTitle || wanted.versions != got.versions) return null
        val artist = artistScore(target.artist, candidate.artist)
        val duration = durationScore(target.durationSec, secondsOf(candidate.durationText), videoDrift = artist != null) ?: return null
        // Credits naming different people: only a length equal to the second vouches for the same master (never for a video).
        val credit = artist ?: CREDITS_DISAGREE.takeIf { !target.isVideo && withinSeconds(candidate, target, CREDIT_OVERRIDE_SEC) } ?: return null
        val explicit = when {
            target.isExplicit == null || candidate.isExplicit == null -> 0
            target.isExplicit != candidate.isExplicit -> return null
            else -> EXPLICIT_EXACT
        }
        val album = if (albumKey(target.album)?.let { it == albumKey(candidate.albumName) } == true) ALBUM_EXACT else 0
        val context = if (wanted.context.any { it in got.context }) CONTEXT_SHARED else 0
        return BASE + credit + duration + explicit + album + context
    }

    /** Whether [candidate] states a length within [seconds] of [target]'s. */
    fun withinSeconds(candidate: Song, target: Target, seconds: Int): Boolean {
        val wanted = target.durationSec ?: return false
        val got = secondsOf(candidate.durationText) ?: return false
        return abs(wanted - got) <= seconds
    }

    /** "3:45" or "1:02:03" in whole seconds; null for anything else. */
    fun secondsOf(text: String?): Int? {
        val parts = text?.trim()?.split(':')?.takeIf { it.size in 2..3 } ?: return null
        val numbers = parts.map { it.trim().toIntOrNull() ?: return null }
        return numbers.fold(0) { total, part -> total * 60 + part }.takeIf { it > 0 }
    }

    /** A title in its parts: the words of the title proper and their [core] (what identity is compared on), takes, packaging. */
    internal data class TitleParts(val words: List<String>, val core: String, val versions: Set<String>, val context: Set<String>)

    internal fun parseTitle(raw: String, artist: String = ""): TitleParts {
        val versions = sortedSetOf<String>()
        val context = mutableSetOf<String>()
        var text = normalize(raw)
        // Bracketed asides, innermost first: "(From "Film")", "[Official Audio]", "(Live at the Hall)".
        repeat(PASSES) {
            if (!BRACKETED.containsMatchIn(text)) return@repeat
            text = BRACKETED.replace(text) { match ->
                classify(match.groupValues[1], versions, context)
                " "
            }
        }
        // A bracket left open (a title cut short) takes the rest of the line with it.
        text.indexOfFirst { it == '(' || it == '[' }.takeIf { it >= 0 }?.let { open ->
            classify(text.substring(open), versions, context)
            text = text.substring(0, open)
        }
        // "Title - Film", "Song | Official Video"; "Artist - Title" when the head is only the artist's name.
        repeat(PASSES) {
            val dash = DASH.find(text) ?: return@repeat
            val head = text.substring(0, dash.range.first)
            val tail = text.substring(dash.range.last + 1)
            text = if (isArtistName(head, artist)) {
                classify(head, versions, context)
                tail
            } else {
                classify(tail, versions, context)
                head
            }
        }
        text = text.replace(FEATURING, " ")
        val cjk = containsCjk(text)
        var words = text.split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() && it !in JOINING_WORDS }
        // "Song Full Audio", "Song Instrumental": an upload's trailing label without brackets, never down to nothing.
        while (words.size > 1) {
            val last = words.last()
            if (last in TRAILING_NOISE) words = words.dropLast(1)
            else if (last in TRAILING_TAKES) {
                versions += last
                words = words.dropLast(1)
            } else break
        }
        val core = if (cjk) text.replace(CJK_GAPS, "") else foldLatin(words.joinToString(""))
        return TitleParts(words, core, versions, context)
    }

    /** Files a dropped segment under [versions] (a take) or [context] (packaging). */
    private fun classify(segment: String, versions: MutableSet<String>, context: MutableSet<String>) {
        val words = segment.split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }
        if (words.isEmpty() || words.joinToString("") in NEUTRAL_SEGMENTS) return
        val marks = words.filter { it in VERSION_WORDS }
        if (marks.isNotEmpty()) {
            versions += marks
            return
        }
        context += words.filter { (it.length > 2 || containsCjk(it)) && it !in NOISE_WORDS }
    }

    /**
     * The same title in another script: one core CJK only, the other Latin, and the other's aside that core in full ("東京 (Tōkyō)"
     * files the upload "Tōkyō"). Asides in the same script never count.
     */
    internal fun isTranslationMatch(wanted: TitleParts, got: TitleParts): Boolean {
        val wantedCjk = containsCjk(wanted.core) && !hasLatin(wanted.core)
        val gotCjk = containsCjk(got.core) && !hasLatin(got.core)
        if (!((wantedCjk && hasLatin(got.core)) || (gotCjk && hasLatin(wanted.core)))) return false
        return foldLatin(wanted.context.joinToString("")) == got.core || foldLatin(got.context.joinToString("")) == wanted.core
    }

    /** NFKC and lower case; `&` as "and"; CJK brackets as plain ones. */
    internal fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).replace("&", " and ").replace(CJK_OPEN, "(").replace(CJK_CLOSE, ")")

    /**
     * Latin letters without their accents, for comparing only. Turkish dotless ı is mapped by hand (it has no decomposition). Other
     * scripts keep their marks: a Hindi vowel sign tells two words apart.
     */
    internal fun foldLatin(text: String): String = buildString(text.length) {
        text.forEach { c ->
            when {
                c == 'ı' -> append('i')
                c.code < 0x80 || Character.UnicodeScript.of(c.code) != Character.UnicodeScript.LATIN -> append(c)
                else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD).forEach {
                    if (Character.getType(it) != Character.NON_SPACING_MARK.toInt()) append(it)
                }
            }
        }
    }

    /** The first credited artist, unless it only names a kind ("Song", "Video"). */
    internal fun primaryArtist(artist: String): String {
        val primary = normalize(artist).split(ARTIST_SEPARATORS).firstOrNull()?.trim().orEmpty()
        return primary.takeUnless { it in KIND_LABELS }.orEmpty()
    }

    /** Whether both credits name one of the same artists (whole words: "Queen" is not in "Queensryche"). */
    fun sharesArtist(wanted: String, got: String): Boolean {
        val want = artistNames(wanted)
        val have = artistNames(got)
        return want.isNotEmpty() && have.isNotEmpty() && want.any { w -> have.any { h -> runOf(w, h) || runOf(h, w) } }
    }

    private fun artistScore(wanted: String, got: String): Int? {
        val want = artistNames(wanted)
        val have = artistNames(got)
        if (want.isEmpty() || have.isEmpty()) return 0
        if (!sharesArtist(wanted, got)) return null
        return if (want == have) ARTIST_EXACT else ARTIST_SHARED
    }

    private fun artistNames(value: String): Set<List<String>> = foldLatin(normalize(value))
        .split(ARTIST_SEPARATORS)
        .map { name -> name.split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.length > 1 } }
        .filter { it.isNotEmpty() }
        .toSet()

    private fun runOf(outer: List<String>, inner: List<String>): Boolean {
        if (inner.isEmpty() || inner.size > outer.size) return false
        return (0..outer.size - inner.size).any { at -> outer.subList(at, at + inner.size) == inner }
    }

    private fun durationScore(wanted: Int?, got: Int?, videoDrift: Boolean): Int? {
        if (wanted == null || got == null) return 0
        val drift = abs(wanted - got)
        return when {
            drift > DURATION_LIMIT_SEC && videoDrift && drift <= VIDEO_LIMIT_SEC -> 0
            drift > DURATION_LIMIT_SEC -> null
            drift <= DURATION_TIGHT_SEC -> DURATION_TIGHT
            else -> DURATION_LOOSE
        }
    }

    private fun albumKey(value: String?): String? {
        var text = normalize(value.orEmpty()).trim()
        if (text.isEmpty()) return null
        repeat(PASSES) { text = BRACKETED.replace(text, " ") }
        return text.split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() && it !in ALBUM_NOISE }
            .joinToString("").takeIf { it.isNotEmpty() }
    }

    private fun isArtistName(text: String, artist: String): Boolean {
        if (artist.isBlank()) return false
        val words = text.split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val credited = normalize(artist).split(WORD_SPLIT).map { it.replace(NON_ALNUM, "") }.filter { it.isNotEmpty() }.toSet()
        return words.all { it in credited }
    }

    private fun containsCjk(text: String): Boolean = text.any { Character.UnicodeBlock.of(it) in CJK_BLOCKS }

    private fun hasLatin(text: String): Boolean = LATIN.containsMatchIn(text)

    /** Past this, two tracks sharing a title are not one recording. */
    const val DURATION_LIMIT_SEC = 30

    private const val VIDEO_LIMIT_SEC = 90
    private const val DURATION_TIGHT_SEC = 3
    private const val CREDIT_OVERRIDE_SEC = 2
    private const val BASE = 100
    private const val ARTIST_EXACT = 25
    private const val ARTIST_SHARED = 10
    private const val CREDITS_DISAGREE = -30
    private const val DURATION_TIGHT = 40
    private const val DURATION_LOOSE = 15
    private const val ALBUM_EXACT = 35
    private const val EXPLICIT_EXACT = 20
    private const val CONTEXT_SHARED = 20
    private const val PASSES = 3

    private val CJK_BLOCKS = setOf(
        Character.UnicodeBlock.HIRAGANA,
        Character.UnicodeBlock.KATAKANA,
        Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS,
        Character.UnicodeBlock.HANGUL_SYLLABLES,
    )
    private val BRACKETED = Regex("""[(\[]([^()\[\]]*)[)\]]""")
    private val DASH = Regex("""\s+[-–—|]+\s+""")
    private val FEATURING = Regex("""\b(feat|ft|featuring|with)\b.*""")
    private val WORD_SPLIT = Regex("""[\s.·~〜]+""")
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]""")
    private val LATIN = Regex("[a-z0-9]")
    private val CJK_GAPS = Regex("""[\s\p{Punct}・～〜ー-]+""")
    private val CJK_OPEN = Regex("[「『【〈《〔［｛]")
    private val CJK_CLOSE = Regex("[」』】〉》〕］｝]")
    private val ARTIST_SEPARATORS =
        Regex("""\s*(?:[,&/;·|、，×]|\band\b|\bx\b|\bvs\.?\b|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b)\s*""")

    private val VERSION_WORDS = setOf(
        "remix", "remixes", "rmx", "refix", "flip", "bootleg", "mashup", "medley", "live", "concert", "unplugged", "acoustic",
        "instrumental", "karaoke", "vocals", "vocal", "acapella", "acappella", "backing", "stems", "stem", "cover", "demo", "reprise",
        "remake", "rework", "extended", "edit", "version", "mix", "dub", "vip", "session", "sessions", "sped", "slowed", "reverb",
        "nightcore", "lofi", "orchestral", "symphonic", "part", "pt", "chapter",
        "カバー", "カラオケ", "リミックス", "ライブ", "アコースティック", "インスト", "バージョン", "翻唱", "现场", "混音", "커버", "라이브", "리믹스",
    )
    private val TRAILING_TAKES = setOf("instrumental", "karaoke", "acapella", "acappella", "remix", "rmx", "nightcore")
    private val NEUTRAL_SEGMENTS = setOf(
        "albumversion", "originalversion", "originalmix", "singleversion", "radioversion", "radioedit", "stereoversion",
        "monoversion", "studioversion", "fullversion", "standardversion", "explicitversion", "deluxeversion", "originaltrack",
    )
    private val KIND_LABELS = setOf("música", "musica", "vídeo", "video", "song", "album", "álbum", "artista", "artist")
    private val NOISE_WORDS = setOf(
        "official", "video", "audio", "lyrics", "lyric", "lyrical", "visualizer", "song", "songs", "full", "music", "the", "and",
        "from", "feat", "ft", "featuring", "with", "new", "latest", "free", "download", "remaster", "remastered", "explicit", "clean",
        "bonus", "track", "deluxe", "original", "album", "single", "hd", "hq", "4k", "mp3",
    )
    private val ALBUM_NOISE = setOf("album", "deluxe", "edition", "expanded", "remaster", "remastered", "version", "explicit", "clean", "bonus", "anniversary")
    private val TRAILING_NOISE = setOf("song", "songs", "video", "audio", "lyrics", "lyric", "lyrical", "official", "full", "hd", "hq", "4k", "mp3", "ost", "soundtrack")
    private val JOINING_WORDS = setOf("and")
}
