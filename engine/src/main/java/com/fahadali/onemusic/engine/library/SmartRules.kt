package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.model.Song
import java.util.Locale
import kotlin.random.Random
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a playlist that fills itself takes ([Playlist.rules]): songs all of these are true of, in [order], at most [limit]. A rule that is
 * null (or false) asks nothing.
 */
@Serializable
data class SmartRules(
    /** Added to the phone, or to the favourites, in the last days. */
    @SerialName("a") val addedDays: Int? = null,
    /** Played this often at least; 0: never played. */
    @SerialName("p") val plays: Int? = null,
    /** Not played in the last days. */
    @SerialName("n") val restedDays: Int? = null,
    @SerialName("f") val favourites: Boolean = false,
    /** Only songs on the phone (files and downloads). */
    @SerialName("h") val onPhone: Boolean = false,
    /** Part of the artist's name. */
    @SerialName("ar") val artist: String? = null,
    @SerialName("g") val genre: String? = null,
    /** Released in this year or later, and in this one or earlier. */
    @SerialName("yf") val yearFrom: Int? = null,
    @SerialName("yt") val yearTo: Int? = null,
    @SerialName("o") val order: Order = Order.ADDED,
    @SerialName("l") val limit: Int = DEFAULT_LIMIT,
) {
    @Serializable
    enum class Order { ADDED, MOST_PLAYED, LONGEST_RESTED, TITLE, SHUFFLED }

    /** A song that may be taken, and what is known of it. [added], [last]: seconds since 1970, 0 for not known, or never. */
    class Candidate(val song: Song, val added: Long, val plays: Int, val last: Long, val favourite: Boolean, val onPhone: Boolean)

    /** Whether anything is asked at all: without a rule it is every song there is. */
    val any: Boolean get() = copy(order = Order.ADDED, limit = DEFAULT_LIMIT) != SmartRules()

    /** As text, for a page that goes away and comes back; [parse] reads it. */
    fun write(): String = Json.encodeToString(serializer(), this)

    private fun takes(c: Candidate, now: Long): Boolean {
        fun within(at: Long, days: Int) = at > 0 && at >= now - days * DAY
        if (addedDays != null && !within(c.added, addedDays)) return false
        if (plays != null && (if (plays == 0) c.plays > 0 else c.plays < plays)) return false
        if (restedDays != null && within(c.last, restedDays)) return false
        if (favourites && !c.favourite || onPhone && !c.onPhone) return false
        if (!artist.isNullOrBlank() && !c.song.artist.contains(artist.trim(), ignoreCase = true)) return false
        if (!genre.isNullOrBlank() && LibraryGroups.genresOf(c.song).none { it.equals(genre, ignoreCase = true) }) return false
        val year = c.song.year
        if (yearFrom != null && (year == null || year < yearFrom)) return false
        if (yearTo != null && (year == null || year > yearTo)) return false
        return true
    }

    /** The songs of [candidates] these rules take, [now] in seconds. A shuffled one is mixed anew every day, not at every look. */
    fun pick(candidates: Collection<Candidate>, now: Long): List<Song> {
        val taken = candidates.filter { takes(it, now) }
        val ordered = when (order) {
            Order.ADDED -> taken.sortedByDescending { it.added }
            Order.MOST_PLAYED -> taken.sortedWith(compareByDescending<Candidate> { it.plays }.thenByDescending { it.last })
            Order.LONGEST_RESTED -> taken.sortedBy { it.last }
            Order.TITLE -> taken.sortedBy { it.song.title.lowercase(Locale.ROOT) }
            Order.SHUFFLED -> taken.sortedBy { it.song.storeKey }.shuffled(Random(now / DAY))
        }
        return ordered.take(limit).map { it.song }
    }

    companion object {
        const val DEFAULT_LIMIT = 100

        /** What [write] wrote; null if it is anything else. */
        fun parse(text: String): SmartRules? = runCatching { Json.decodeFromString(serializer(), text) }.getOrNull()

        private const val DAY = 86_400L
    }
}
