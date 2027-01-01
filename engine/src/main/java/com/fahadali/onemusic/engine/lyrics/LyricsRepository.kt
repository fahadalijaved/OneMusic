package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.source.KuGouSource
import com.fahadali.onemusic.engine.lyrics.source.LyricsSourceClient
import com.fahadali.onemusic.engine.net.DebugLog as Log
import com.fahadali.onemusic.engine.net.OfflineModeException
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where the player gets a song's lyrics ([forTrack]).
 *
 * In order:
 *  1. **The song's own file** (a song on the phone, a download): timed lyrics in it end the lookup. Plain words in it are kept as a
 *     fallback that timed lines from a network source still beat.
 *  2. **The source the listener picked** for this song in the source sheet ([LyricsChoices]), if any: only that one is asked.
 *  3. **What is cached** ([LyricsCache]) from an earlier lookup: no request at all.
 *  4. **A race of the sources turned on** in Settings (`Keys.LYRICS_SOURCES`, in its order). All are asked at once and their answers
 *     taken in that order: timed lines beat plain words, and word-by-word timing beats line timing, whichever source gave it. Each
 *     source has [sourceBudgetMs] (12 s), the whole race [totalBudgetMs] (20 s); what is in by then is the answer.
 *
 * Every network answer gets the same last pass ([withBackgroundVocals]), and an instrumental's "pure music" notice counts as no lyrics.
 * Offline (no network, a captive portal, Offline mode, or every request refused) with nothing kept is [LyricsResult.Offline], which is
 * never cached; nor is a miss where a source could not be reached.
 *
 * All work runs on [io]; nothing here touches the main thread.
 */
class LyricsRepository(
    private val sources: List<LyricsSourceClient>,
    private val embedded: EmbeddedLyrics,
    private val cache: LyricsCache,
    private val choices: LyricsChoices,
    private val settings: SettingsStore,
    private val offline: () -> Boolean,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val sourceBudgetMs: Long = SOURCE_BUDGET_MS,
    private val totalBudgetMs: Long = TOTAL_BUDGET_MS,
) {

    /**
     * Lines a source gave when asked on its own ([fetchOne]), so picking it in the source sheet shows them at once. A few songs
     * only, in memory.
     */
    private val alternates = object : LinkedHashMap<String, MutableMap<LyricsSource, List<LyricLine>>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableMap<LyricsSource, List<LyricLine>>>) =
            size > ALTERNATES_KEPT
    }

    /** [track]'s lyrics. [force] skips the cache (and anything kept from an earlier ask): "Search again". */
    suspend fun forTrack(track: LyricsTrack, force: Boolean = false): LyricsResult = withContext(io) {
        try {
            lookup(track, force)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "lyrics lookup failed (${e.javaClass.simpleName})")
            LyricsResult.Error
        }
    }

    /**
     * Asks [source] alone for [track] (a row in the source sheet the race did not reach), and keeps its lines so picking it shows them
     * at once.
     */
    suspend fun fetchOne(track: LyricsTrack, source: LyricsSource): ProviderState = withContext(io) {
        val lines = when (source) {
            LyricsSource.EMBEDDED -> track.localUri?.let { embedded.read(it)?.lines }
            else -> {
                val client = sources.firstOrNull { it.source == source } ?: return@withContext ProviderState.NOT_FOUND
                if (offline()) return@withContext ProviderState.NOT_FOUND
                (ask(client, track) as? Outcome.Lines)?.lines
            }
        }
        if (lines == null) return@withContext ProviderState.NOT_FOUND
        synchronized(alternates) { alternates.getOrPut(track.key) { mutableMapOf() }[source] = lines }
        ProviderState.FOUND
    }

    /** Picks [source] for [track] from now on; null goes back to the automatic choice. Look the song up again to see it. */
    suspend fun choose(track: LyricsTrack, source: LyricsSource?) {
        choices.setSource(track.key, source)
    }

    /** "Search again": forgets what is cached for [track] and the source picked for it (its timing offset stays). */
    suspend fun forget(track: LyricsTrack) {
        withContext(io) { cache.remove(track.key) }
        synchronized(alternates) { alternates.remove(track.key) }
        choices.setSource(track.key, null)
    }

    private suspend fun lookup(track: LyricsTrack, force: Boolean): LyricsResult {
        choices.load()
        val key = track.key

        // 1. The file's own lyrics.
        val file = track.localUri?.let { embedded.read(it) }
        val fileLines = file?.lines?.takeUnless(KuGouSource::isInstrumentalNotice)
        val chosen = choices.sourceOf(key)
        if (fileLines != null && (chosen == LyricsSource.EMBEDDED || chosen == null && EmbeddedLyrics.isSynced(fileLines))) {
            return LyricsResult.Found(LyricsSource.EMBEDDED, fileLines)
        }
        val asked = if (track.isrc == null && file?.isrc != null) track.copy(isrc = file.isrc) else track
        val enabled = LyricsSource.enabled(settings[Keys.LYRICS_SOURCES])

        // 2. The source picked for this song.
        if (chosen != null && chosen != LyricsSource.EMBEDDED) {
            chosenAnswer(asked, chosen, force)?.let { return it }
        }

        // 3. The cache, while it still answers for the sources turned on.
        if (!force) {
            when (val entry = cache.read(key)) {
                is LyricsCache.Entry.Found -> if (entry.result.source in enabled) {
                    val cached = entry.result
                    val missing = enabled.filter { it.wordSynced && it !in cached.others && it != cached.source }
                    // Ask only newly enabled word sources. Keep the cached lyrics even if that request fails.
                    var best = cached
                    if (cached.sync != LyricsSync.WORD && missing.isNotEmpty() && !offline()) {
                        val lookup = race(asked, missing)
                        val upgrade = lookup.best?.takeIf { it.sync == LyricsSync.WORD || cached.sync == LyricsSync.NONE && it.sync == LyricsSync.LINE }
                        best = (upgrade ?: cached).copy(others = cached.others + lookup.states)
                        if (lookup.best != null || lookup.definitive) cache.write(key, best)
                    }
                    return if (best.sync == LyricsSync.NONE && fileLines != null) {
                        LyricsResult.Found(LyricsSource.EMBEDDED, fileLines)
                    } else {
                        best
                    }
                }
                is LyricsCache.Entry.NotFound -> if (entry.tried.containsAll(enabled)) {
                    return fileLines?.let { LyricsResult.Found(LyricsSource.EMBEDDED, it) } ?: LyricsResult.NotFound(entry.tried)
                }
                null -> Unit
            }
        }

        // 4. The race.
        if (enabled.isEmpty()) return fileLines?.let { LyricsResult.Found(LyricsSource.EMBEDDED, it) } ?: LyricsResult.NotFound(emptyList())
        if (offline()) return fileLines?.let { LyricsResult.Found(LyricsSource.EMBEDDED, it) } ?: LyricsResult.Offline
        val race = race(asked, enabled)
        val best = race.best

        if (best != null) {
            cache.write(key, best)
        } else if (race.definitive) {
            cache.write(key, LyricsResult.NotFound(enabled))
        }
        return when {
            best != null && (best.sync != LyricsSync.NONE || fileLines == null) -> best
            fileLines != null -> LyricsResult.Found(LyricsSource.EMBEDDED, fileLines, others = race.states)
            race.refused || offline() -> LyricsResult.Offline
            else -> LyricsResult.NotFound(enabled)
        }
    }

    /** [chosen]'s lines for [track]: kept from the cache or a single ask, else asked now. Null sends the lookup on as automatic. */
    private suspend fun chosenAnswer(track: LyricsTrack, chosen: LyricsSource, force: Boolean): LyricsResult.Found? {
        if (!force) {
            val cached = cache.read(track.key)
            if (cached is LyricsCache.Entry.Found && cached.result.source == chosen) return cached.result
            synchronized(alternates) { alternates[track.key]?.get(chosen) }?.let { lines ->
                return LyricsResult.Found(chosen, lines).also { cache.write(track.key, it) }
            }
        }
        if (offline()) return null
        val client = sources.firstOrNull { it.source == chosen } ?: return null
        val lines = (ask(client, track) as? Outcome.Lines)?.lines ?: return null
        return LyricsResult.Found(chosen, lines, others = mapOf(chosen to ProviderState.FOUND)).also { cache.write(track.key, it) }
    }

    /** What one source's ask came to. */
    private sealed interface Outcome {
        class Lines(val lines: List<LyricLine>) : Outcome

        /** The source answered that it has none. */
        data object Miss : Outcome

        /** It could not be asked (the network, a server error, the budget ran out); [refused]: Offline mode stopped it. */
        class Failed(val refused: Boolean) : Outcome
    }

    /** Asks [client] for [track] within its budget. */
    private suspend fun ask(client: LyricsSourceClient, track: LyricsTrack): Outcome {
        val outcome = try {
            withTimeoutOrNull(sourceBudgetMs) {
                val lines = client.find(track)
                    ?.takeIf { found -> found.any { it.text.isNotBlank() } }
                    ?.takeUnless(KuGouSource::isInstrumentalNotice)
                    ?.withBackgroundVocals()
                if (lines != null) Outcome.Lines(lines) else Outcome.Miss
            } ?: Outcome.Failed(refused = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: OfflineModeException) {
            Outcome.Failed(refused = true)
        } catch (e: Exception) {
            Log.d(TAG, "${client.source.word}: ${e.javaClass.simpleName}")
            Outcome.Failed(refused = false)
        }
        Log.d(TAG, "${client.source.word}: ${outcome.javaClass.simpleName}")
        return outcome
    }

    /** What the race came to: the answer (if any), every source's state, and whether a miss can be remembered. */
    private class Race(val best: LyricsResult.Found?, val states: Map<LyricsSource, ProviderState>, val definitive: Boolean, val refused: Boolean)

    /**
     * Every one of [enabled] asked at once, the answers taken in [enabled]'s order: the first word-synced answer wins outright; else
     * the first line-synced one; else the first plain one. Once a timed answer is in, only sources that could still answer word by
     * word are waited on. What is in when [totalBudgetMs] runs out is the answer.
     */
    private suspend fun race(track: LyricsTrack, enabled: List<LyricsSource>): Race = coroutineScope {
        val clients = enabled.mapNotNull { source -> sources.firstOrNull { it.source == source } }
        val racing: List<Pair<LyricsSourceClient, Deferred<Outcome>>> = clients.map { client -> client to async { ask(client, track) } }
        val outcomes = HashMap<LyricsSource, Outcome>()
        var word: LyricsResult.Found? = null
        var line: LyricsResult.Found? = null
        var plain: LyricsResult.Found? = null

        withTimeoutOrNull(totalBudgetMs) {
            for ((index, pair) in racing.withIndex()) {
                val (client, job) = pair
                if (line != null && racing.drop(index).none { it.first.source.wordSynced }) break
                val outcome = job.await()
                outcomes[client.source] = outcome
                val lines = (outcome as? Outcome.Lines)?.lines ?: continue
                val found = LyricsResult.Found(client.source, lines)
                when (found.sync) {
                    LyricsSync.WORD -> {
                        word = found
                        break
                    }
                    LyricsSync.LINE -> if (line == null) line = found
                    LyricsSync.NONE -> if (plain == null) plain = found
                }
            }
        }
        // Whoever lost the race is no longer worth waiting on.
        racing.forEach { (_, job) -> job.cancel() }

        val states = racing.associate { (client, _) ->
            client.source to when (val outcome = outcomes[client.source]) {
                is Outcome.Lines -> ProviderState.FOUND
                Outcome.Miss, is Outcome.Failed -> ProviderState.NOT_FOUND
                null -> ProviderState.NOT_FETCHED
            }
        }
        val best = (word ?: line ?: plain)?.copy(others = states)
        Race(
            best = best,
            states = states,
            definitive = outcomes.size == racing.size && outcomes.values.all { it == Outcome.Miss },
            refused = outcomes.values.any { it is Outcome.Failed && it.refused },
        )
    }

    companion object {
        private const val TAG = "OM/Lyrics"

        /** Longest one source is waited on. */
        const val SOURCE_BUDGET_MS = 12_000L

        /** Longest the whole race is waited on. */
        const val TOTAL_BUDGET_MS = 20_000L

        private const val ALTERNATES_KEPT = 8
    }
}
