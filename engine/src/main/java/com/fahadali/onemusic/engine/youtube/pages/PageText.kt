package com.fahadali.onemusic.engine.youtube.pages

import com.fahadali.onemusic.engine.youtube.model.BrowseType
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import java.util.Locale

/**
 * The words an online page's header is made of. The engine has no resources: the app passes its strings in through this, so the
 * rules below test on the JVM and the words stay translatable.
 */
interface PageStrings {
    val album: String
    val playlist: String
    val artist: String

    /** "12 songs" (a plural). */
    fun songCount(count: Int): String

    /** "12 episodes", of a podcast. */
    fun episodeCount(count: Int): String = songCount(count)
}

/** What kind of release an artist page's "Latest release" is. */
enum class ReleaseKind { ALBUM, SINGLE, EP }

/** Separators between names in a credit: a comma, `&`, `x`, `and`, `feat.`, `ft.` or `with`. */
private val CREDIT_SEPARATOR = Regex(""",\s|\s&\s|\s(?:x|and|feat\.?|ft\.?|with)\s""", RegexOption.IGNORE_CASE)

/** Whether [this] reads as several artists credited together rather than one name. */
fun String.looksLikeCredit(): Boolean = CREDIT_SEPARATOR.containsMatchIn(this)

private val RELEASE_YEAR = Regex("""\b(19|20)\d{2}\b""")
private val EP_WORD = Regex("""\bep\b""")

/**
 * The newest release on an artist's shelves: an album, or a single or EP out after it. Playlists, videos and related artists
 * share these shelves and are skipped (only an `MPRE…` id is a release). Newest by the year in the card's subtitle, which is all a
 * card says about when; ties and cards with no year keep YouTube's order, which lists albums first.
 */
fun List<HomeShelf>.topRelease(): ShelfItem? =
    asSequence()
        .flatMap { it.items.asSequence() }
        .filter { it.browseId?.startsWith("MPRE") == true }
        .withIndex()
        .maxWithOrNull(
            compareBy<IndexedValue<ShelfItem>> { it.value.releaseYear() ?: 0 }
                .thenByDescending { it.index },
        )?.value

/** The year in a card's subtitle ("Album • 2024"), or null when it states none. */
fun ShelfItem.releaseYear(): Int? = RELEASE_YEAR.find(subtitle)?.value?.toIntOrNull()

/** Single or EP where the card says so, otherwise album: what "Latest release" calls it. */
fun ShelfItem.releaseKind(): ReleaseKind {
    val kind = subtitle.lowercase(Locale.ROOT)
    return when {
        kind.contains("single") -> ReleaseKind.SINGLE
        EP_WORD.containsMatchIn(kind) -> ReleaseKind.EP
        else -> ReleaseKind.ALBUM
    }
}

/** The two lines under an online page's title: who it is by, and what it is ("Single · 2024", "34 songs"). */
data class HeaderLines(val credit: String, val meta: String)

/** What a page plainly is, by its picture and its songs. */
private val PLAIN_KINDS = setOf("album", "playlist", "artist")

/** Subtitle words that say what a page is rather than who made it. */
private val KIND_WORDS = setOf("album", "single", "ep", "playlist", "artist", "podcast", "episode", "song", "video")

/**
 * Splits the one subtitle a browse page or card hands over ("Album • Some Artist • 2023", or just "Some Artist") into the credit
 * line and the meta line. Everything is optional: a home card often knows neither artist nor year. The kind word is the page's
 * own when it states one, otherwise [type]'s label; [trackCount] is added when known ([podcast]: its episodes).
 */
fun headerLines(subtitle: String, type: BrowseType, trackCount: Int, text: PageStrings, podcast: Boolean = false): HeaderLines {
    val parts = subtitle.split("•", "·").map { it.trim() }.filter { it.isNotEmpty() }
    val year = parts.lastOrNull { it.length == 4 && it.all(Char::isDigit) }
    val kind = parts.firstOrNull { it.lowercase(Locale.ROOT) in KIND_WORDS }
    val credit = parts.filter { it != year && it != kind }.joinToString(", ")
    val meta = listOfNotNull(
        // An album looks like an album: only what a page is besides (a single, an EP) is said.
        kind?.takeIf { it.lowercase(Locale.ROOT) !in PLAIN_KINDS }?.capitalizeWords(),
        year,
        trackCount.takeIf { it > 0 }?.let { if (podcast) text.episodeCount(it) else text.songCount(it) },
    ).joinToString(" · ")
    return HeaderLines(credit, meta)
}

/** What [this] kind of page is called; null for [BrowseType.OTHER], which has no word of its own. */
fun BrowseType.localizedLabel(text: PageStrings): String? = when (this) {
    BrowseType.ALBUM -> text.album
    BrowseType.PLAYLIST -> text.playlist
    BrowseType.ARTIST -> text.artist
    BrowseType.OTHER -> null
}

/** "playlist" → "Playlist", "10 songs" → "10 Songs". */
private fun String.capitalizeWords(): String =
    split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.getDefault()) } }
