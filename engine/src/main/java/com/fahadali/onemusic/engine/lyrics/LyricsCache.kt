package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.net.DebugLog as Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Lyrics already fetched, in the cache folder (`cacheDir/lyrics/<sha256(key)>.json`), so a replay, a seek back or a second open draws
 * them at once with no request. Keyed by [LyricsTrack.key].
 *
 * A song with lyrics is kept for [FOUND_TTL_MS] (30 days), a song no source had for [NOT_FOUND_TTL_MS] (3 days: sources fill in).
 * An answer that came from being offline, or from a source that could not be reached, is never written: it says nothing about the
 * song. The folder is held to [maxBytes] (8 MiB) by [trim], which drops the files read least recently; it runs once at app start.
 *
 * Every call reads or writes files: IO threads only. A file that does not parse, or is from another schema, reads as absent.
 */
class LyricsCache(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxBytes: Long = MAX_BYTES,
) {

    /** What is kept for a song: its lyrics, or that no source had any. */
    sealed interface Entry {
        val fetchedAt: Long

        data class Found(val result: LyricsResult.Found, override val fetchedAt: Long) : Entry

        data class NotFound(val tried: List<LyricsSource>, override val fetchedAt: Long) : Entry
    }

    /** The fresh entry for [key], or null when none is kept (or it has expired, which also deletes it). */
    fun read(key: String): Entry? {
        val file = fileFor(key)
        if (!file.isFile) return null
        val stored = runCatching { json.decodeFromString(StoredEntry.serializer(), file.readText()) }
            .onFailure { Log.d(TAG, "a cached lyrics file did not parse (${it.javaClass.simpleName})") }
            .getOrNull()
        if (stored == null || stored.schemaVersion != SCHEMA_VERSION || stored.key != key) {
            file.delete()
            return null
        }
        val age = clock() - stored.fetchedAt
        val ttl = if (stored.notFound) NOT_FOUND_TTL_MS else FOUND_TTL_MS
        if (age !in 0..ttl) {
            file.delete()
            return null
        }
        // Read now: the trim keeps what was read lately.
        file.setLastModified(clock())
        return stored.toEntry()
    }

    /** Keeps [result] for [key]: lyrics, or a song no source had. Offline and failed answers are not passed here. */
    fun write(key: String, result: LyricsResult) {
        val stored = when (result) {
            is LyricsResult.Found -> StoredEntry(
                key = key,
                source = result.source.word,
                sync = result.sync.name,
                lines = result.lines.map(StoredLine::of),
                others = result.others.mapKeys { it.key.word }.mapValues { it.value.name },
                fetchedAt = clock(),
            )
            is LyricsResult.NotFound -> StoredEntry(
                key = key,
                tried = result.tried.map { it.word },
                fetchedAt = clock(),
                notFound = true,
            )
            LyricsResult.Offline, LyricsResult.Error -> return
        }
        runCatching {
            dir.mkdirs()
            val file = fileFor(key)
            val temporary = File(dir, file.name + ".tmp")
            temporary.writeText(json.encodeToString(StoredEntry.serializer(), stored))
            if (!temporary.renameTo(file)) {
                file.delete()
                if (!temporary.renameTo(file)) temporary.delete()
            }
        }.onFailure { Log.w(TAG, "could not keep lyrics (${it.javaClass.simpleName})") }
    }

    /** Forgets what is kept for [key] ("Search again"). */
    fun remove(key: String) {
        fileFor(key).delete()
    }

    /** Holds the folder to [maxBytes], dropping the least recently read files first; leftovers of an interrupted write go too. */
    fun trim() {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        files.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
        val kept = files.filter { it.name.endsWith(SUFFIX) }.sortedByDescending { it.lastModified() }
        var total = 0L
        for (file in kept) {
            total += file.length()
            if (total > maxBytes) file.delete()
        }
    }

    /** Bytes the cache holds now (for Settings › Storage): its own files, never what another part keeps in a folder under it. */
    fun sizeBytes(): Long = dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    /** Empties the cache (Settings › Storage › Clear cache). Folders under it (the re-tag's scratch copies) are left alone. */
    fun clear() {
        dir.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }

    private fun fileFor(key: String): File = File(dir, sha256(key) + SUFFIX)

    /** Hex by hand: a formatter would write the digits of the phone's locale. */
    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt() and 0xFF
            out.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
        }
        return out.toString()
    }

    @Serializable
    private data class StoredEntry(
        val schemaVersion: Int = SCHEMA_VERSION,
        val key: String,
        val source: String? = null,
        val sync: String? = null,
        val lines: List<StoredLine> = emptyList(),
        val others: Map<String, String> = emptyMap(),
        val tried: List<String> = emptyList(),
        val fetchedAt: Long,
        val notFound: Boolean = false,
    ) {
        fun toEntry(): Entry? {
            if (notFound) return Entry.NotFound(tried.mapNotNull(LyricsSource::of), fetchedAt)
            val from = LyricsSource.of(source) ?: return null
            val read = lines.map(StoredLine::toLine)
            if (read.isEmpty()) return null
            return Entry.Found(
                LyricsResult.Found(
                    source = from,
                    lines = read,
                    sync = sync?.let { name -> LyricsSync.entries.firstOrNull { it.name == name } } ?: LyricsSync.of(read),
                    others = others.mapNotNull { (word, state) ->
                        val s = LyricsSource.of(word) ?: return@mapNotNull null
                        val p = ProviderState.entries.firstOrNull { it.name == state } ?: return@mapNotNull null
                        s to p
                    }.toMap(),
                ),
                fetchedAt,
            )
        }
    }

    @Serializable
    private data class StoredLine(
        val t: Long,
        val text: String,
        val words: List<StoredWord> = emptyList(),
        val until: Long? = null,
        val bg: StoredLine? = null,
        val end: Boolean = false,
    ) {
        fun toLine(): LyricLine = LyricLine(
            timeMs = t,
            text = text,
            words = words.map(StoredWord::toWord),
            sungUntilMs = until,
            background = bg?.toLine(),
            alignment = if (end) LyricAlignment.End else LyricAlignment.Start,
        )

        companion object {
            fun of(line: LyricLine): StoredLine = StoredLine(
                t = line.timeMs,
                text = line.text,
                words = line.words.map(StoredWord::of),
                until = line.sungUntilMs,
                bg = line.background?.let(::of),
                end = line.alignment == LyricAlignment.End,
            )
        }
    }

    @Serializable
    private data class StoredWord(
        val s: Long,
        val e: Long,
        val text: String,
        /** Syllables, four numbers each: start ms, end ms, first char, end char. */
        val syl: List<Long> = emptyList(),
    ) {
        fun toWord(): LyricWord = LyricWord(
            startMs = s,
            endMs = e,
            text = text,
            syllables = syl.chunked(4).filter { it.size == 4 }.map { (a, b, c, d) -> LyricSyllable(a, b, c.toInt(), d.toInt()) },
        )

        companion object {
            fun of(word: LyricWord): StoredWord = StoredWord(
                s = word.startMs,
                e = word.endMs,
                text = word.text,
                syl = word.syllables.flatMap { listOf(it.startMs, it.endMs, it.startChar.toLong(), it.endChar.toLong()) },
            )
        }
    }

    companion object {
        private const val TAG = "OM/Lyrics"

        /** The folder under the app's cache folder. */
        const val DIRECTORY = "lyrics"

        const val SCHEMA_VERSION = 1
        const val FOUND_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val NOT_FOUND_TTL_MS = 3L * 24 * 60 * 60 * 1000
        const val MAX_BYTES = 8L * 1024 * 1024
        private const val SUFFIX = ".json"
        private const val HEX = "0123456789abcdef"

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}
