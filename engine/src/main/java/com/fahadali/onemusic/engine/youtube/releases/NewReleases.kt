package com.fahadali.onemusic.engine.youtube.releases

import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import java.io.File
import java.time.ZoneId
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** An album, EP or single that was not on an artist's page at the look before. */
@Serializable
data class Release(
    /** Its page on YouTube Music. */
    @SerialName("i") val id: String,
    @SerialName("t") val title: String,
    @SerialName("n") val artist: String,
    @SerialName("a") val art: String? = null,
    /** When it was found (epoch milliseconds). */
    @SerialName("f") val found: Long = 0L,
)

/** What an artist's page listed so far. */
@Serializable
data class LookedAt(
    /** When it was asked for last, answered or not. */
    @SerialName("c") val checked: Long,
    @SerialName("k") val known: List<String>,
    /** It has answered: from then on what is not [known] is new. */
    @SerialName("s") val seen: Boolean = true,
)

@Serializable
data class ReleasesFile(val artists: Map<String, LookedAt> = emptyMap(), val found: List<Release> = emptyList())

/**
 * Finds what the followed artists put out: looks at their pages, one request each, and compares the releases there with those of the last
 * look ([FILE_NAME]). The first look at an artist only remembers. A release counts when it is of this year as well: YouTube also moves old
 * albums in and out of a page.
 */
class NewReleases(
    file: File,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
    /** An artist's page by its id; null when it did not come. */
    private val page: suspend (String) -> ArtistPage?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val gapMs: Long = GAP_MS,
) {
    private val store = JsonFileStore(file, ReleasesFile.serializer(), SCHEMA_VERSION, ::ReleasesFile, scope, io)

    /** The last ones found, newest first. */
    suspend fun found(): List<Release> = store.load().found

    /**
     * Looks at up to [PER_RUN] of [artists] (their page ids and names), those not looked at for longest first. [fresh] gets what is new of
     * each artist, once it is kept: a run that is stopped has lost and repeats nothing. [whole]: these are all that are followed, so what
     * is kept of anybody else can go.
     */
    suspend fun check(artists: Map<String, String>, whole: Boolean = true, fresh: suspend (List<Release>) -> Unit) {
        val before = store.load()
        if (store.readOnly.value) return
        if (whole && before.artists.keys.any { it !in artists }) store.update { it.copy(artists = it.artists.filterKeys(artists::containsKey)) }
        var failures = 0
        for ((index, id) in artists.keys.sortedBy { before.artists[it]?.checked ?: 0L }.take(PER_RUN).withIndex()) {
            if (index > 0) delay(gapMs)
            val looked = page(id)
            if (looked == null) {
                // No network, YouTube wants to be left alone, or the page is gone: the next run begins with the others.
                store.update { it.copy(artists = it.artists + (id to (it.artists[id]?.copy(checked = clock()) ?: LookedAt(clock(), emptyList(), seen = false)))) }
                if (++failures >= GIVE_UP) break
                continue
            }
            failures = 0
            val new = store.edit { file -> compared(file, id, artists[id].orEmpty(), looked) }.orEmpty()
            if (new.isNotEmpty()) {
                // On the disk first: told once, it is not told again though the app ends right after.
                store.flush()
                fresh(new)
            }
        }
        store.flush()
    }

    private fun compared(file: ReleasesFile, id: String, name: String, page: ArtistPage): Pair<ReleasesFile, List<Release>> {
        val now = clock()
        val listed = page.sections.flatMap { it.items }.filter { it.browseId?.startsWith(RELEASE) == true }.distinctBy { it.browseId }
        val last = file.artists[id]
        val known = last?.known.orEmpty()
        val announced = file.found.mapTo(HashSet()) { it.id }
        val new = if (last?.seen != true) emptyList() else listed
            .filter { it.browseId !in known && it.browseId !in announced && isRecent(it.subtitle, now) }
            .map { Release(it.browseId!!, it.title, page.name ?: name, it.thumbnailUrl, now) }
        val kept = LookedAt(now, (listed.mapNotNull { it.browseId } + known).distinct().take(MAX_KNOWN))
        return file.copy(artists = file.artists + (id to kept), found = (new + file.found).take(MAX_FOUND)) to new
    }

    private fun isRecent(line: String, now: Long): Boolean {
        // Not LocalDate.ofInstant: Android has it from 14 on only.
        val today = Instant.ofEpochMilli(now).atZone(zone()).toLocalDate()
        return isOfThisYear(line, today)
    }

    companion object {
        const val FILE_NAME = "releases.json"
        const val SCHEMA_VERSION = 1

        /** Twice a day this is a hundred and twenty artists: more are looked at every second or third day. */
        const val PER_RUN = 60
        const val GIVE_UP = 3
        const val GAP_MS = 800L
        private const val MAX_KNOWN = 200
        private const val MAX_FOUND = 50
        internal const val RELEASE = "MPREb"
        private val YEAR = Regex("""\p{Nd}{4}""")

        /** "Single • 2026": of this year; in January the last one's still count. One without a year is not known to be new. */
        internal fun isOfThisYear(line: String, today: LocalDate): Boolean {
            val year = YEAR.findAll(line).lastOrNull()?.value?.toIntOrNull() ?: return false
            return year >= today.year || today.monthValue == 1 && year == today.year - 1
        }
    }
}
