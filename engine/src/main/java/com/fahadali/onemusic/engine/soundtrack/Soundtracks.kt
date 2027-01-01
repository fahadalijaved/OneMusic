package com.fahadali.onemusic.engine.soundtrack

import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.withoutDisliked
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.youtube.LikeState
import com.fahadali.onemusic.engine.youtube.OnlineMusic
import com.fahadali.onemusic.engine.youtube.match.lookForSeed
import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.releases.NewReleases
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Music put together for the listener at a tap. */
enum class Soundtrack {
    /** Like what they play most, but nothing they have played. */
    NEW_TO_YOU,

    /** Hours of what goes with the songs they play most, those among it. */
    LONG_MIX,

    /** The newest releases of the artists they play most. */
    YOUR_ARTISTS,

    /** For the time of day ([Mood]). */
    MOOD,
}

/** What music is for at a time of day: a button among YouTube Music's moods. [params] name it, the same in every language. */
enum class Mood(val params: String) {
    /** Feel good. */
    WAKE("ggMPOg1uXzZQbDB5eThLRTQ3"),
    FOCUS("ggMPOg1uX0NvNGNhWThMYWRh"),

    /** Chill. */
    RELAX("ggMPOg1uX1JOQWZFeDByc2Jm"),
    SLEEP("ggMPOg1uX1MxaFQ3Z0JMZkN4");

    companion object {
        fun at(hour: Int): Mood = when (hour) {
            in 5..10 -> WAKE
            in 11..16 -> FOCUS
            in 17..21 -> RELAX
            else -> SLEEP
        }
    }
}

/** The network side of [Soundtracks], as plain functions, so tests use fakes. */
data class SoundtrackFetchers(
    /** The songs that go with one: its radio. */
    val radio: suspend (videoId: String) -> Result<List<Song>> = { OnlineMusic.radio(it) },
    /** A song on the phone as YouTube Music has it; null: it has not. */
    val seedFor: suspend (Song) -> Result<Song?> = { lookForSeed(it) },
    val artistNamed: suspend (name: String) -> Result<String?> = { OnlineMusic.findArtistPageId(it) },
    val artist: suspend (browseId: String) -> Result<ArtistPage> = { OnlineMusic.artistLanding(it) },
    val moodShelves: suspend (Mood) -> Result<List<HomeShelf>> = { OnlineMusic.moodGenreShelves(MOODS, it.params) },
    /** The songs of an album or a playlist. */
    val songsOf: suspend (browseId: String) -> Result<List<Song>> = { OnlineMusic.allSongs(it) },
) {
    private companion object {
        const val MOODS = "FEmusic_moods_and_genres_category"
    }
}

/** A mix. Without [songs] it could not be made: some of what was asked for did not come ([missed]: no network), or there is nothing to go by. */
class Mix(val songs: List<Song>, val missed: Boolean = false)

/** What was put together, each for its day. */
@Serializable
data class SoundtracksFile(val kept: Map<String, Kept> = emptyMap()) {
    @Serializable
    data class Kept(@SerialName("d") val day: String, @SerialName("s") val songs: List<StoredSong>)
}

/**
 * Makes the [Soundtrack]s from what the listener plays most and has marked as a favourite. Each is made once a day and kept ([FILE_NAME]): the
 * same tap later in the day plays the same music, at once and without the network; the next day's is another one.
 */
class Soundtracks(
    file: File,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val history: suspend () -> List<StoredBucket>,
    private val favourites: suspend () -> List<StoredSong>,
    private val fetch: SoundtrackFetchers = SoundtrackFetchers(),
    private val likeOf: (String) -> LikeStatus? = { LikeState.overrides.value[it] },
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val store = JsonFileStore(file, SoundtracksFile.serializer(), SCHEMA_VERSION, ::SoundtracksFile, scope, io)

    /** Today's [kind]; [mood] is which one, of [Soundtrack.MOOD]. */
    suspend fun of(kind: Soundtrack, mood: Mood): Mix {
        val day = today()
        val key = if (kind == Soundtrack.MOOD) "$kind:$mood" else kind.name
        val kept = store.load().kept[key]?.takeIf { it.day == day.toString() }?.songs.orEmpty()
        // Without what the listener has come to dislike since it was made.
        withoutDisliked(kept.map { it.toSong("") }, likeOf).takeIf { it.isNotEmpty() }?.let { return Mix(it) }
        val maker = Maker(mood, day, chance = Random(day.toEpochDay() * Soundtrack.entries.size + kind.ordinal))
        val made = withTimeoutOrNull(PATIENCE_MS) { withContext(io) { maker.make(kind) } } ?: return Mix(emptyList(), missed = true)
        if (made.isEmpty()) return Mix(made, maker.missed)
        // Cut short by the network it is good for now, not for the day.
        if (maker.missed && made.size < ENOUGH) return Mix(made)
        store.update { file ->
            file.copy(kept = file.kept.filterValues { it.day == day.toString() } + (key to SoundtracksFile.Kept(day.toString(), made.map(StoredSong::of))))
        }
        return Mix(made)
    }

    /** What a day begins with: what the listener's artists put out on a Friday, when releases come, else something new to them; what can be had, or what goes with the hour ([mood]). */
    suspend fun ofTheDay(mood: Mood): Pair<Soundtrack, List<Song>>? {
        val first = if (today().dayOfWeek == DayOfWeek.FRIDAY) listOf(Soundtrack.YOUR_ARTISTS) else emptyList()
        for (kind in first + Soundtrack.NEW_TO_YOU + Soundtrack.LONG_MIX + Soundtrack.MOOD) {
            val songs = of(kind, mood).songs
            if (songs.size >= ENOUGH) return kind to songs
        }
        return null
    }

    suspend fun flush() = store.flush()

    /** One mix in the making. [chance] is the same all day and another the next. */
    private inner class Maker(private val mood: Mood, private val day: LocalDate, private val chance: Random) {
        /** Something that was asked for did not come. */
        @Volatile
        var missed = false
            private set

        suspend fun make(kind: Soundtrack): List<Song> = when (kind) {
            Soundtrack.NEW_TO_YOU -> newToYou()
            Soundtrack.LONG_MIX -> longMix()
            Soundtrack.YOUR_ARTISTS -> yourArtists()
            Soundtrack.MOOD -> ofMood()
        }

        private fun <T> Result<T>.orMissed(): T? = getOrElse { missed = true; null }

        private suspend fun newToYou(): List<Song> {
            val months = history()
            val hearts = favourites()
            val known = HashSet<String>()
            for (track in months.flatMap { it.tracks }) known.also { it += track.id }.add(nameOf(track.title, track.artist))
            for (song in hearts) known.also { it += song.id }.add(nameOf(song.title, song.artist.orEmpty()))
            val radios = all(seeds(months, hearts)) { fetch.radio(it.videoId).orMissed() }
            return pick(radios, NEW_SONGS, perArtist = PER_ARTIST) { it.videoId !in known && nameOf(it.title, it.artist) !in known }
        }

        private suspend fun longMix(): List<Song> {
            val seeds = seeds(history(), favourites())
            val radios = all(seeds) { seed -> fetch.radio(seed.videoId).orMissed()?.let { listOf(seed) + it } }
            return pick(radios, MIX_SONGS)
        }

        private suspend fun yourArtists(): List<Song> {
            val ids = favourites().filter { it.artistId != null && it.artist != null }.associate { it.artist!! to it.artistId!! }
            val names = recent(history(), day).flatMap { it.artists }.groupBy { it.name }.mapValues { (_, heard) -> heard.sumOf { it.ms } }
                .entries.sortedByDescending { it.value }.map { it.key }.ifEmpty { ids.keys.toList() }.filter { it.isNotBlank() }.take(ARTISTS)
            val each = all(names) { name ->
                val page = (ids[name] ?: fetch.artistNamed(name).orMissed())?.let { fetch.artist(it).orMissed() } ?: return@all null
                val newest = page.sections.flatMap { it.items }
                    .filter { it.browseId?.startsWith(NewReleases.RELEASE) == true && NewReleases.isOfThisYear(it.subtitle, day) }
                    .distinctBy { it.browseId }.take(RELEASES_EACH)
                newest.flatMap { release -> songsOf(release)?.take(SONGS_EACH).orEmpty() }
            }
            return pick(each, NEW_SONGS)
        }

        /** One of the mood's playlists, in an order of its own. */
        private suspend fun ofMood(): List<Song> {
            val lists = fetch.moodShelves(mood).orMissed().orEmpty().flatMap { it.items }.filter { it.browseId?.startsWith(PLAYLIST) == true }
                .distinctBy { it.browseId }.take(PLAYLISTS).shuffled(chance)
            for (list in lists.take(TRIES)) {
                val songs = pick(listOfNotNull(songsOf(list)?.shuffled(chance)), MOOD_SONGS)
                if (songs.size >= ENOUGH) return songs
            }
            return emptyList()
        }

        private suspend fun songsOf(item: ShelfItem): List<Song>? = fetch.songsOf(item.browseId!!).orMissed()
            ?.map { song -> if (song.thumbnailUrl.isNullOrBlank()) song.copy(thumbnailUrl = item.thumbnailUrl) else song }

        /** A few of the songs played most lately, favourites where there are too few of those; files on the phone as YouTube Music has them. */
        private suspend fun seeds(months: List<StoredBucket>, hearts: List<StoredSong>): List<Song> {
            val played = recent(months, day).flatMap { it.tracks }.filter { it.title.isNotBlank() }.groupBy { it.id }.values
                .sortedByDescending { heard -> heard.sumOf { it.plays } }.take(MOST_PLAYED).map { it.first() }
                .map { StoredSong(id = it.id, uri = it.id.takeIf { id -> id.startsWith("content:") }, title = it.title, artist = it.artist, album = it.album, artworkUrl = it.art) }
            val from = (played.shuffled(chance) + hearts.shuffled(chance)).distinctBy { it.id }.take(SEEDS)
            return all(from) { stored -> stored.toSong("").let { if (it.isOnline()) it else fetch.seedFor(it).orMissed() } }.filter { likeOf(it.videoId) != LikeStatus.DISLIKE }
        }
    }

    /** This month and the one before it. */
    private fun recent(months: List<StoredBucket>, day: LocalDate): List<StoredBucket> {
        val from = YearMonth.from(day).minusMonths(1).toString()
        return months.filter { it.month >= from }.ifEmpty { months }
    }

    /** The first of each list, then the second of each; each song once, nothing disliked. */
    private fun pick(lists: List<List<Song>>, most: Int, perArtist: Int = Int.MAX_VALUE, wanted: (Song) -> Boolean = { true }): List<Song> {
        val seen = HashSet<String>()
        val of = HashMap<String, Int>()
        val out = ArrayList<Song>()
        for (at in 0 until (lists.maxOfOrNull { it.size } ?: 0)) for (song in withoutDisliked(lists.mapNotNull { it.getOrNull(at) }, likeOf)) {
            if (out.size == most) return out
            if (!song.isOnline() || song.isVideo || !wanted(song)) continue
            val name = nameOf(song.title, song.artist)
            if (song.videoId in seen || name in seen) continue
            val artist = name.substringAfterLast(BY)
            if (of.getOrDefault(artist, 0) >= perArtist) continue
            of[artist] = of.getOrDefault(artist, 0) + 1
            seen += song.videoId
            seen += name
            out += song
        }
        return out
    }

    /** [of] of each, a few at a time, in the same order; what did not come is left out. */
    private suspend fun <A, B : Any> all(from: List<A>, of: suspend (A) -> B?): List<B> = coroutineScope {
        val gate = Semaphore(AT_ONCE)
        from.map { one -> async { gate.withPermit { of(one) } } }.awaitAll().filterNotNull()
    }

    companion object {
        const val FILE_NAME = "soundtracks.json"
        private const val SCHEMA_VERSION = 1

        /** Fewer songs than this are no soundtrack for a day. */
        private const val ENOUGH = 5
        private const val PATIENCE_MS = 25_000L
        private const val AT_ONCE = 4
        private const val SEEDS = 5
        private const val MOST_PLAYED = 15
        private const val NEW_SONGS = 50
        private const val PER_ARTIST = 3
        private const val MIX_SONGS = 150
        private const val MOOD_SONGS = 100
        private const val ARTISTS = 8
        private const val RELEASES_EACH = 2
        private const val SONGS_EACH = 4
        private const val PLAYLISTS = 24
        private const val TRIES = 3
        private const val PLAYLIST = "VL"
        private const val BY = "\u0000"
        private val BRACKETS = Regex("""[(\[].*?[)\]]""")
        private val NO_LETTERS = Regex("""[^\p{L}\p{M}\p{N}]+""")
        private val CREDITS = Regex("""\s*(?:,|&|\bfeat\b|\bft\b|•)\s*""", RegexOption.IGNORE_CASE)

        /** A song by its name, however it is written: "Halo (Live)" by "Ada, Ben" is "Halo" by "Ada". */
        internal fun nameOf(title: String, artist: String): String {
            fun plain(words: String) = words.replace(NO_LETTERS, "").lowercase(Locale.ROOT)
            val name = plain(title.replace(BRACKETS, " ")).ifEmpty { plain(title) }.ifEmpty { title }
            return name + BY + plain(CREDITS.split(artist).firstOrNull().orEmpty())
        }
    }
}
