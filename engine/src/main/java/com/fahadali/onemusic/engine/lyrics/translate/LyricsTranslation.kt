package com.fahadali.onemusic.engine.lyrics.translate

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricWord
import com.fahadali.onemusic.engine.lyrics.isSectionHeader
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.youtube.LocaleTags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Lyrics translated (or written in Latin letters) on demand, through Google Translate's public web endpoint.
 *
 * That endpoint is unofficial: it may rate-limit or go away, so the feature is off until the user turns it on (Settings > Lyrics >
 * Translation, whose caption says the lines are sent to Google Translate), and any failure answers [Result.Unavailable] and the
 * lyrics simply show without it. No translation model is put on the phone: a model per language is tens of megabytes, a translated
 * song a few kilobytes.
 *
 * - Lines go in batches of up to [MAX_BATCH_CHARS] characters, each line split from the next by a private-use marker
 *   (U+E000 nnnn U+E001) that comes back through the translation; two batches at a time, each with a 12 s deadline.
 * - Answers are kept in memory (the last 12) and on disk in [cacheDir] (`cacheDir/lyrics/translations/`, GZIP JSON named by a SHA-256
 *   of the song and its text, held to 2 MiB). Android may clear it; nothing grows without limit.
 * - Requests name OneMusic ([Http.userAgent]); the base URLs are parameters so tests answer from a local server.
 *
 * Every call does its file and network work on [io]; callers can call from any thread.
 */
class LyricsTranslation(
    private val cacheDir: File?,
    private val client: OkHttpClient = shared,
    private val translateUrl: String = ENDPOINT,
    private val inputToolsUrl: String = INPUT_TOOLS_ENDPOINT,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    sealed interface Result {
        /** [lines] index for index with the lines asked, each with its words translated and its timing kept. */
        data class Translated(val lines: List<LyricLine>, val sourceLanguage: String, val fromCache: Boolean) : Result

        /** The song is already in the language asked for ("Already in English"). */
        data class SameLanguage(val language: String) : Result

        /** Offline, refused, or an answer that did not split back into the lines sent. */
        data object Unavailable : Result
    }

    sealed interface RomanizationResult {
        data class Romanized(val lines: List<LyricLine>, val sourceLanguage: String, val fromCache: Boolean) : RomanizationResult

        /** Nothing to write in Latin letters: the song already is. */
        data object AlreadyRomanized : RomanizationResult

        data object Unavailable : RomanizationResult
    }

    private val diskMutex = Mutex()
    private val memory = object {
        private val entries = object : LinkedHashMap<String, CachedTranslation>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: Map.Entry<String, CachedTranslation>) = size > MEMORY_ENTRIES
        }

        @Synchronized fun get(key: String): CachedTranslation? = entries[key]

        @Synchronized fun put(key: String, value: CachedTranslation) {
            entries[key] = value
        }

        @Synchronized fun clear() = entries.clear()
    }

    /** Requests sent (tests). */
    @Volatile
    var requests = 0
        private set

    @Serializable
    private data class CachedTranslation(
        val version: Int = CACHE_VERSION,
        val sourceLanguage: String,
        val targetLanguage: String,
        val texts: List<String>,
    )

    private data class TextSlot(val lineIndex: Int, val background: Boolean, val text: String, val sectionHeader: Boolean)

    private data class Batch(val slots: List<TextSlot>, val payload: String)

    private data class BatchAnswer(val translations: List<String>, val sourceLanguage: String, val sourceWeight: Int)

    /**
     * [lines] of the song [trackId] translated into [targetLanguageTag] (sent as given: `zh-TW` and `zh-CN` stay apart; see
     * [LocaleTags.translationWireTarget] for the app language's tag). [cachedOnly] (Offline mode): a translation already on the
     * phone or nothing; no request.
     */
    suspend fun translate(trackId: String, lines: List<LyricLine>, targetLanguageTag: String, cachedOnly: Boolean = false): Result {
        val target = targetLanguageTag.trim()
        if (target.isBlank() || lines.isEmpty()) return Result.Unavailable
        val slots = flatten(lines)
        if (slots.isEmpty()) return Result.Unavailable
        val cacheKey = cacheKey(trackId, target, slots)
        val cached = memory.get(cacheKey) ?: readCache(cacheKey)?.also { memory.put(cacheKey, it) }
        if (cached != null && cached.version == CACHE_VERSION && cached.texts.size == slots.size) {
            return if (sameLanguage(cached.sourceLanguage, target)) {
                Result.SameLanguage(cached.sourceLanguage)
            } else {
                Result.Translated(rebuild(lines, slots, cached.texts), cached.sourceLanguage, fromCache = true)
            }
        }
        if (cachedOnly) return Result.Unavailable

        val batches = batches(slots)
        val answers = coroutineScope {
            // Two short requests at a time: a long song stays quick without taking every connection playback uses.
            batches.chunked(MAX_PARALLEL_REQUESTS).flatMap { group ->
                group.map { batch -> async { requestBatch(batch, target) } }.awaitAll()
            }
        }
        if (answers.any { it == null }) return Result.Unavailable
        val complete = answers.filterNotNull()
        val source = majorityLanguage(complete)
        if (source.isBlank()) return Result.Unavailable

        var translated = complete.flatMap { it.translations }
        if (translated.size != slots.size) return Result.Unavailable

        // Latin-script Hindi, Urdu or Punjabi often comes back unchanged. When a good share of a Latin-script song survived untouched,
        // Input Tools puts it back in its own script and that is translated instead; the first answer is kept unless the retry
        // changes more of the song, so names and truly bilingual lines never get worse.
        if (
            !sameLanguage(source, target) &&
            predominantlyLatin(slots) &&
            unchangedWeight(slots, translated) * 3 >= slots.sumOf { it.text.length }
        ) {
            val retried = retryInNativeScript(batches, source, target)
            if (retried != null && retried.size == slots.size && unchangedWeight(slots, retried) < unchangedWeight(slots, translated)) {
                translated = retried
            }
        }
        val entry = CachedTranslation(sourceLanguage = source, targetLanguage = target, texts = translated)
        memory.put(cacheKey, entry)
        writeCache(cacheKey, entry)
        return if (sameLanguage(source, target)) {
            Result.SameLanguage(source)
        } else {
            Result.Translated(rebuild(lines, slots, translated), source, fromCache = false)
        }
    }

    /** [lines] written in Latin letters (pronunciation), when they are in another script; [cachedOnly] as for [translate]. */
    suspend fun romanize(trackId: String, lines: List<LyricLine>, targetLanguageTag: String, cachedOnly: Boolean = false): RomanizationResult {
        if (lines.isEmpty()) return RomanizationResult.Unavailable
        val slots = flatten(lines)
        if (slots.isEmpty()) return RomanizationResult.Unavailable
        if (!hasNonLatinLetters(slots)) return RomanizationResult.AlreadyRomanized

        // The target goes out as `tl` (the endpoint wants one) but not into the key: the language translated into cannot change how
        // the song is pronounced.
        val cacheKey = cacheKey(trackId, "romanize", slots)
        val cached = memory.get(cacheKey) ?: readCache(cacheKey)?.also { memory.put(cacheKey, it) }
        if (cached != null && cached.version == CACHE_VERSION && cached.texts.size == slots.size) {
            return RomanizationResult.Romanized(rebuild(lines, slots, cached.texts), cached.sourceLanguage, fromCache = true)
        }
        if (cachedOnly) return RomanizationResult.Unavailable

        val target = targetLanguageTag.trim().ifBlank { "en" }
        val batches = batches(slots)
        val answers = coroutineScope {
            batches.chunked(MAX_PARALLEL_REQUESTS).flatMap { group ->
                group.map { batch -> async { requestRomanizationBatch(batch, target) } }.awaitAll()
            }
        }
        if (answers.any { it == null }) return RomanizationResult.Unavailable
        val complete = answers.filterNotNull()
        val source = majorityLanguage(complete)
        val romanized = complete.flatMap { it.translations }
        if (source.isBlank() || romanized.size != slots.size) return RomanizationResult.Unavailable
        // Non-Latin text came back untouched: the endpoint could not do it (all-Latin songs were answered above).
        if (unchangedWeight(slots, romanized) == slots.sumOf { it.text.length }) return RomanizationResult.Unavailable

        val entry = CachedTranslation(sourceLanguage = source, targetLanguage = "Latn", texts = romanized)
        memory.put(cacheKey, entry)
        writeCache(cacheKey, entry)
        return RomanizationResult.Romanized(rebuild(lines, slots, romanized), source, fromCache = false)
    }

    private fun majorityLanguage(answers: List<BatchAnswer>): String = answers
        .groupBy { canonicalLanguage(it.sourceLanguage) }
        .maxByOrNull { (_, values) -> values.sumOf { it.sourceWeight } }
        ?.key
        .orEmpty()

    private fun flatten(lines: List<LyricLine>): List<TextSlot> = buildList {
        lines.forEachIndexed { index, line ->
            if (line.text.isNotBlank()) {
                val header = isSectionHeader(line.text)
                val text = if (header) line.text.trim().removePrefix("[").removeSuffix("]").trim() else line.text
                add(TextSlot(index, background = false, text = text, sectionHeader = header))
            }
            line.background?.takeIf { it.text.isNotBlank() }?.let { background ->
                add(TextSlot(index, background = true, text = background.text, sectionHeader = false))
            }
        }
    }

    private fun batches(slots: List<TextSlot>): List<Batch> {
        val result = mutableListOf<Batch>()
        var current = mutableListOf<TextSlot>()
        var length = 0

        fun flush() {
            if (current.isEmpty()) return
            result += Batch(current.toList(), payload(current))
            current = mutableListOf()
            length = 0
        }

        for (slot in slots) {
            val added = slot.text.length + if (current.isEmpty()) 0 else MARKER_COST
            if (current.isNotEmpty() && length + added > MAX_BATCH_CHARS) flush()
            current += slot
            length += added
        }
        flush()
        return result
    }

    private fun payload(slots: List<TextSlot>): String = buildString {
        slots.forEachIndexed { index, slot ->
            if (index > 0) append('\n').append(marker(index)).append('\n')
            append(slot.text)
        }
    }

    private fun marker(index: Int): String = "\uE000${index.toString().padStart(4, '0')}\uE001"

    private fun post(url: String, body: FormBody): Request = Request.Builder()
        .url(url)
        // googleapis.com counts as one of Google's hosts, where the shared client adds no agent of its own: name OneMusic here.
        .header("User-Agent", Http.userAgent)
        .header("Accept", "application/json")
        .post(body)
        .build()

    private suspend fun send(request: Request): String? = try {
        requests++
        client.newCall(request).awaitBody()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        null
    }

    private suspend fun requestBatch(batch: Batch, target: String, sourceLanguage: String = "auto"): BatchAnswer? {
        val body = FormBody.Builder()
            .add("client", CLIENT)
            .add("sl", sourceLanguage)
            .add("tl", target)
            .add("dt", "t")
            .add("q", batch.payload)
            .build()
        val response = send(post(translateUrl, body)) ?: return null
        return parseAnswer(response, batch, column = 0, needSource = false)
    }

    private suspend fun requestRomanizationBatch(batch: Batch, target: String): BatchAnswer? {
        val body = FormBody.Builder()
            .add("client", CLIENT)
            .add("sl", "auto")
            .add("tl", target)
            .add("dt", "rm")
            .add("q", batch.payload)
            .build()
        val response = send(post(translateUrl, body)) ?: return null
        return parseAnswer(response, batch, column = 3, needSource = true)
    }

    /** The answer's segments' [column] joined and split back at the markers; null unless one part per line came back. */
    private fun parseAnswer(response: String, batch: Batch, column: Int, needSource: Boolean): BatchAnswer? = runCatching {
        val root = json.parseToJsonElement(response).jsonArray
        val joined = root[0].jsonArray.joinToString(separator = "") { segment ->
            segment.jsonArray.getOrNull(column)?.jsonPrimitive?.contentOrNull.orEmpty()
        }
        val source = root.getOrNull(2)?.jsonPrimitive?.contentOrNull.orEmpty()
        val parts = splitMarked(joined)
        if ((needSource && source.isBlank()) || parts.size != batch.slots.size || parts.any { it.isBlank() }) return@runCatching null
        BatchAnswer(parts, source, batch.payload.length)
    }.getOrNull()

    private suspend fun retryInNativeScript(batches: List<Batch>, sourceLanguage: String, target: String): List<String>? = coroutineScope {
        val source = canonicalLanguage(sourceLanguage)
        if (source.isBlank() || source == "en") return@coroutineScope null
        val answers = batches.chunked(MAX_PARALLEL_REQUESTS).flatMap { group ->
            group.map { batch ->
                async {
                    val native = requestNativeScript(batch.payload, source) ?: return@async null
                    requestBatch(batch.copy(payload = native), target, source)
                }
            }.awaitAll()
        }
        if (answers.any { it == null }) null else answers.filterNotNull().flatMap { it.translations }
    }

    private suspend fun requestNativeScript(text: String, sourceLanguage: String): String? {
        val body = FormBody.Builder()
            .add("text", text)
            .add("itc", "$sourceLanguage-t-i0-und")
            .add("num", "1")
            .add("cp", "0")
            .add("cs", "1")
            .add("ie", "utf-8")
            .add("oe", "utf-8")
            .build()
        val response = send(post(inputToolsUrl, body)) ?: return null
        return runCatching {
            val root = json.parseToJsonElement(response).jsonArray
            if (root.getOrNull(0)?.jsonPrimitive?.contentOrNull != "SUCCESS") return@runCatching null
            root[1].jsonArray[0].jsonArray[1].jsonArray[0].jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun predominantlyLatin(slots: List<TextSlot>): Boolean {
        var latin = 0
        var other = 0
        for (slot in slots) {
            slot.text.codePoints().forEach { codePoint ->
                if (Character.isLetter(codePoint)) {
                    if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.LATIN) latin++ else other++
                }
            }
        }
        return latin > 0 && latin >= other * 4
    }

    private fun hasNonLatinLetters(slots: List<TextSlot>): Boolean = slots.any { slot ->
        slot.text.codePoints().anyMatch { codePoint ->
            Character.isLetter(codePoint) && Character.UnicodeScript.of(codePoint) != Character.UnicodeScript.LATIN
        }
    }

    private fun unchangedWeight(slots: List<TextSlot>, transformed: List<String>): Int =
        slots.zip(transformed).sumOf { (slot, text) -> if (comparable(slot.text) == comparable(text)) slot.text.length else 0 }

    private fun comparable(text: String): String = text.trim().lowercase(Locale.ROOT).replace(SPACES, " ")

    private suspend fun Call.awaitBody(): String = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    val body = if (it.isSuccessful) it.body.string() else null
                    if (!continuation.isActive) return
                    if (body != null) continuation.resume(body) else continuation.resumeWithException(IOException("Translation HTTP ${it.code}"))
                }
            }
        })
    }

    /**
     * The lines with their words replaced, the vocal's timing kept: a word-synced line keeps one word spanning its first word's start
     * to its last's end, and [LyricLine.timingSource] carries the original so the sweep crosses the new words at the original pace.
     */
    private fun rebuild(original: List<LyricLine>, slots: List<TextSlot>, translated: List<String>): List<LyricLine> {
        val byLine = slots.zip(translated).groupBy { it.first.lineIndex }
        return original.mapIndexed { index, line ->
            val entries = byLine[index].orEmpty()
            val lead = entries.firstOrNull { !it.first.background }
            val backing = entries.firstOrNull { it.first.background }
            val leadText = lead?.let { (slot, text) -> if (slot.sectionHeader) "[$text]" else text } ?: line.text
            line.copy(
                text = leadText,
                words = retimeWords(line, leadText),
                timingSource = line.takeIf { it.isWordSynced },
                background = line.background?.let { source ->
                    val text = backing?.second ?: source.text
                    source.copy(text = text, words = retimeWords(source, text), timingSource = source.takeIf { it.isWordSynced })
                },
            )
        }
    }

    private fun retimeWords(source: LyricLine, translated: String): List<LyricWord> {
        if (source.words.isEmpty() || translated.isEmpty()) return emptyList()
        return listOf(LyricWord(source.words.first().startMs, source.words.last().endMs, translated))
    }

    private fun canonicalLanguage(tag: String): String {
        val base = Locale.forLanguageTag(tag.replace('_', '-')).language.lowercase(Locale.ROOT)
        return when (base) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            else -> base
        }
    }

    /** The detected language against the one asked for: script-aware for Chinese, by base language otherwise. */
    private fun sameLanguage(first: String, second: String): Boolean =
        LocaleTags.sameLanguageScriptAware(first, second) ||
            (!LocaleTags.isChineseTag(first) && canonicalLanguage(first) == canonicalLanguage(second))

    private fun cacheKey(trackId: String, target: String, slots: List<TextSlot>): String {
        val source = buildString {
            append(trackId).append('\u0000').append(target)
            slots.forEach { append('\u0000').append(it.text) }
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private suspend fun readCache(key: String): CachedTranslation? = withContext(io) {
        diskMutex.withLock {
            val dir = cacheDir ?: return@withLock null
            val file = File(dir, "$key$SUFFIX")
            if (!file.isFile) return@withLock null
            runCatching {
                val value = GZIPInputStream(FileInputStream(file)).bufferedReader().use {
                    json.decodeFromString(CachedTranslation.serializer(), it.readText())
                }
                file.setLastModified(System.currentTimeMillis())
                value.takeIf { it.version == CACHE_VERSION }
            }.getOrNull()
        }
    }

    private suspend fun writeCache(key: String, value: CachedTranslation) = withContext(io) {
        diskMutex.withLock {
            val dir = cacheDir ?: return@withLock
            if (!dir.exists() && !dir.mkdirs()) return@withLock
            val destination = File(dir, "$key$SUFFIX")
            val temporary = File(dir, "$key.tmp")
            runCatching {
                GZIPOutputStream(FileOutputStream(temporary)).bufferedWriter().use {
                    it.write(json.encodeToString(CachedTranslation.serializer(), value))
                }
                if (!temporary.renameTo(destination)) {
                    temporary.copyTo(destination, overwrite = true)
                    temporary.delete()
                }
                trim(dir)
            }.onFailure { temporary.delete() }
        }
    }

    private fun trim(dir: File) {
        val files = dir.listFiles { file -> file.name.endsWith(SUFFIX) }?.sortedByDescending(File::lastModified).orEmpty()
        var kept = 0L
        for (file in files) {
            kept += file.length()
            if (kept > MAX_CACHE_BYTES) file.delete()
        }
    }

    /** What the translations on disk take (Settings > Storage). IO threads only. */
    fun sizeBytes(): Long = cacheDir?.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Forgets every translation kept, in memory and on disk. IO threads only. */
    fun clear() {
        memory.clear()
        cacheDir?.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }

    companion object {
        /** Where translations are kept, under the app's cache folder. */
        const val DIRECTORY = "lyrics/translations"

        const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
        const val INPUT_TOOLS_ENDPOINT = "https://inputtools.google.com/request"

        /** The endpoint's own name for a browser-extension caller, the form it answers JSON to. */
        private const val CLIENT = "dict-chrome-ex"

        /** 3 drops answers kept before the Latin-script retry existed, so they take the better path once. */
        private const val CACHE_VERSION = 3
        private const val SUFFIX = ".json.gz"
        private const val MAX_CACHE_BYTES = 2L * 1024L * 1024L
        private const val MEMORY_ENTRIES = 12
        const val MAX_BATCH_CHARS = 3_500

        /** The newline-marker-newline between two lines of a batch. */
        private const val MARKER_COST = 8
        private const val MAX_PARALLEL_REQUESTS = 2

        private val SPACES = Regex("\\s+")
        private val json = Json { ignoreUnknownKeys = true }

        // Input Tools changes ASCII digits into the destination script, so the marker is matched by its private-use wrapper, not its
        // digits. Either private-use character closes it: a Chinese answer turns the closing U+E001 into a second U+E000.
        private val markerRegex = Regex("\\uE000[^\\uE000\\uE001]*[\\uE000\\uE001]")

        /** A batch's answer, cut back into one string per line it was sent. */
        fun splitMarked(body: String): List<String> = body.split(markerRegex).map(String::trim)

        /** Derived from the shared client (its pool, DNS and Offline mode); only the deadlines differ. */
        private val shared: OkHttpClient by lazy {
            Http.client.newBuilder()
                .callTimeout(12, TimeUnit.SECONDS)
                .connectTimeout(5, TimeUnit.SECONDS)
                .build()
        }
    }
}
