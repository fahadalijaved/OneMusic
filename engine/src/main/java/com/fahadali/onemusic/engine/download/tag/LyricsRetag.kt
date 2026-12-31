package com.fahadali.onemusic.engine.download.tag

import com.fahadali.onemusic.engine.download.DownloadEngine
import com.fahadali.onemusic.engine.download.DownloadedSong
import com.fahadali.onemusic.engine.download.Downloads
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.DebugLog as Log
import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * "Add lyrics to downloaded songs": lyrics written into songs downloaded before they were saved with them, one file at a time.
 *
 * Only this install's own files ([DownloadedSong.owned]) can be rewritten without Android asking; files found again after a
 * reinstall are passed over and counted ("12 could not be changed"). A file that already has lyrics is left alone.
 *
 * Each file is rewritten safely:
 *  1. copied out to [scratchDir] (`cacheDir/lyrics/retag`) twice: the original, kept, and a copy that is tagged ([MediaTagger.addLyrics]);
 *  2. the journal ([journalFile], `filesDir/lyrics/retag.json`, never backed up) names the file, the original's copy and the tagged
 *     length, and is written to disk before anything touches the file;
 *  3. the tagged copy is written over the file in place ("wt"), and checked: the file's length and its first [VERIFY_BYTES] must
 *     be the tagged copy's. Then the copies go and the journal entry is cleared. A check that fails writes the original back.
 *
 * A run killed in step 3 leaves the journal entry: the next run ([run], or [restore]) finds the file either finished (the check
 * holds) or not, and then writes the original back. The cursor (the last song dealt with) is kept in the journal after every song,
 * so a run stopped by Android carries on where it was.
 *
 * A pass never runs beside a download drain ([Files.busy]): it stops and says so ([Outcome.Waiting]); its job is asked for again.
 * All work runs on [io].
 */
class LyricsRetag(
    private val files: Files,
    private val tagger: () -> MediaTagger,
    /** A song's lyrics for its file (the lookup the player makes, cached); null when there are none. */
    private val lyricsFor: suspend (Song) -> LyricsTag.Embeddable?,
    journalFile: File,
    private val scratchDir: File,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
) {

    /** What a pass reads and writes. */
    interface Files {
        /** Every download's record. IO. */
        suspend fun records(): List<DownloadedSong>

        /** A download drain holds the queue now. */
        val busy: Boolean

        fun copyOut(uri: String, to: File): Boolean

        fun writeBack(uri: String, from: File): Boolean

        fun head(uri: String, max: Int): ByteArray?

        fun lengthOf(uri: String): Long?

        /** [videoId]'s file was rewritten: its record takes [sizeBytes]. */
        suspend fun rewritten(videoId: String, sizeBytes: Long)

        companion object {
            fun of(downloads: Downloads): Files = object : Files {
                override suspend fun records() = downloads.records()
                override val busy: Boolean get() = downloads.draining
                override fun copyOut(uri: String, to: File) = downloads.files.copyOut(uri, to)
                override fun writeBack(uri: String, from: File) = downloads.files.writeBack(uri, from)
                override fun head(uri: String, max: Int) = downloads.files.head(uri, max)
                override fun lengthOf(uri: String) = downloads.files.lengthOf(uri)
                override suspend fun rewritten(videoId: String, sizeBytes: Long) = downloads.rewritten(videoId, sizeBytes)
            }
        }
    }

    /** The file being rewritten: its address, the original's copy, and the tagged copy (and its length) written over it. */
    @Serializable
    data class Pending(val uri: String, val videoId: String, val original: String, val tagged: String, val taggedLength: Long)

    /** A pass's counts: songs looked at, lyrics added, songs that could not be changed (not this install's), and the rest. */
    @Serializable
    data class Counts(val seen: Int = 0, val added: Int = 0, val notOwned: Int = 0, val already: Int = 0, val none: Int = 0, val failed: Int = 0)

    @Serializable
    data class Journal(
        /** The last song dealt with in the pass under way (by video id, in [records]' sorted order); null: none under way. */
        val cursor: String? = null,
        val counts: Counts = Counts(),
        val pending: Pending? = null,
        /** How the last finished pass went (the settings row says it). */
        val last: Counts? = null,
    )

    /** Where a pass stands, for the settings row. */
    sealed interface State {
        data object Idle : State

        data class Running(val done: Int, val total: Int) : State

        data class Finished(val counts: Counts) : State
    }

    /** How a call to [run] ended. */
    enum class Outcome { DONE, WAITING }

    private val store = JsonFileStore(journalFile, Journal.serializer(), SCHEMA_VERSION, ::Journal, scope, io, clock = clock)
    private val runLock = Mutex()

    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutableState.asStateFlow()

    /** Reads the journal (the last pass's counts, a pass under way), and puts back a file a kill left half written. IO. */
    suspend fun restore() = withContext(io) {
        runLock.withLock { restoreLocked() }
    }

    /**
     * One pass, or the rest of one stopped earlier. Returns [Outcome.WAITING] when a download drain holds the queue (ask again later),
     * else [Outcome.DONE]. Cancellation (Android stopping the job) keeps the cursor: the next run goes on from there.
     */
    suspend fun run(): Outcome = withContext(io) {
        runLock.withLock {
            restoreLocked()
            val all = files.records().sortedBy { it.videoId }
            var journal = store.load()
            var counts = journal.counts
            val from = journal.cursor
            val left = if (from == null) all else all.filter { it.videoId > from }
            val total = all.size
            mutableState.value = State.Running(total - left.size, total)
            for ((i, song) in left.withIndex()) {
                coroutineContext.ensureActive()
                if (files.busy) {
                    mutableState.value = journal.last?.let { State.Finished(it) } ?: State.Idle
                    return@withLock Outcome.WAITING
                }
                counts = counts.copy(seen = counts.seen + 1).plus(retag(song))
                journal = store.update { it.copy(cursor = song.videoId, counts = counts) } ?: journal
                store.flush()
                mutableState.value = State.Running(total - left.size + i + 1, total)
            }
            store.update { it.copy(cursor = null, counts = Counts(), pending = null, last = counts) }
            store.flush()
            Log.d(TAG, "lyrics added to ${counts.added} of ${counts.seen} downloads")
            mutableState.value = State.Finished(counts)
            Outcome.DONE
        }
    }

    private enum class Result { ADDED, NOT_OWNED, ALREADY, NONE, FAILED, SKIPPED }

    private fun Counts.plus(result: Result) = when (result) {
        Result.ADDED -> copy(added = added + 1)
        Result.NOT_OWNED -> copy(notOwned = notOwned + 1)
        Result.ALREADY -> copy(already = already + 1)
        Result.NONE -> copy(none = none + 1)
        Result.FAILED -> copy(failed = failed + 1)
        Result.SKIPPED -> this
    }

    /** One download. */
    private suspend fun retag(record: DownloadedSong): Result {
        if (record.missing) return Result.SKIPPED
        if (!record.owned) return Result.NOT_OWNED
        val extension = extensionOf(record.mime) ?: return Result.SKIPPED
        // A WebM's tags go at its end, past what the player reads for lyrics: a big one could never be seen to have them.
        if (extension == "webm" && record.sizeBytes > EmbeddedLyrics.MAX_TAG_BYTES) return Result.SKIPPED
        val head = files.head(record.uri, EmbeddedLyrics.MAX_TAG_BYTES) ?: return Result.FAILED
        if (EmbeddedLyrics.fromBytes(head) != null) return Result.ALREADY
        val song = record.song.toSong()
        val lyrics = try {
            lyricsFor(song)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return Result.NONE

        scratchDir.mkdirs()
        val original = File(scratchDir, "${record.videoId}.$ORIGINAL.$extension")
        val tagged = File(scratchDir, "${record.videoId}.$TAGGED.$extension")
        try {
            if (!files.copyOut(record.uri, original)) return Result.FAILED
            original.copyTo(tagged, overwrite = true)
            if (!tagger().addLyrics(tagged, song, extension, lyrics)) return Result.FAILED
            // Written to disk before the file is touched: a kill from here on is put right by [restoreLocked].
            store.update { it.copy(pending = Pending(record.uri, record.videoId, original.path, tagged.path, tagged.length())) }
            store.flush()
            val written = files.writeBack(record.uri, tagged) && matches(record.uri, tagged)
            if (!written) {
                putBack(record.uri, original)
                clearPending()
                return Result.FAILED
            }
            files.rewritten(record.videoId, tagged.length())
            clearPending()
            return Result.ADDED
        } finally {
            // Kept while the journal still names them (a write-back cut short by a kill is mended from them on the next run).
            if (store.value.value?.pending?.original != original.path) {
                original.delete()
                tagged.delete()
            }
        }
    }

    /** The file at [uri] is now [copy]: the same length, and the same first [VERIFY_BYTES]. */
    private fun matches(uri: String, copy: File): Boolean {
        if (files.lengthOf(uri) != copy.length()) return false
        val written = files.head(uri, VERIFY_BYTES) ?: return false
        val expected = MediaTagger.readHead(copy, VERIFY_BYTES) ?: return false
        return written.contentEquals(expected)
    }

    private fun putBack(uri: String, original: File) {
        if (!original.isFile) {
            Log.w(TAG, "a download's original copy is gone; it is left as it is")
            return
        }
        if (!(files.writeBack(uri, original) && matches(uri, original))) Log.w(TAG, "could not put a download back as it was")
    }

    private suspend fun clearPending() {
        store.update { it.copy(pending = null) }
        store.flush()
    }

    private suspend fun restoreLocked() {
        val journal = store.load()
        val pending = journal.pending
        if (pending != null) {
            val tagged = File(pending.tagged)
            val original = File(pending.original)
            val finished = tagged.isFile && tagged.length() == pending.taggedLength && matches(pending.uri, tagged)
            if (finished) {
                files.rewritten(pending.videoId, pending.taggedLength)
                Log.d(TAG, "a download's lyrics were found written after a stop")
            } else {
                putBack(pending.uri, original)
                Log.d(TAG, "a download cut short while lyrics were added was put back")
            }
            clearPending()
            tagged.delete()
            original.delete()
        }
        if (mutableState.value == State.Idle) journal.last?.let { mutableState.value = State.Finished(it) }
    }

    companion object {
        private const val TAG = "OM/Lyrics"

        /** The journal, under the app's files folder (excluded from backups). */
        const val FILE_NAME = "lyrics/retag.json"

        /** The scratch folder, under the cache folder. */
        const val SCRATCH_DIR = "lyrics/retag"

        const val SCHEMA_VERSION = 1

        /** How much of a written-back file is compared with its copy. */
        const val VERIFY_BYTES = 64 * 1024

        private const val ORIGINAL = "original"
        private const val TAGGED = "tagged"

        /** A download's file extension by its type; null for a type no tagger writes. */
        fun extensionOf(mime: String): String? = when (mime.lowercase()) {
            DownloadEngine.MIME, "audio/m4a", "audio/x-m4a" -> "m4a"
            DownloadEngine.OGG_MIME, "audio/opus" -> "ogg"
            "audio/webm" -> "webm"
            "audio/flac", "audio/x-flac" -> "flac"
            else -> null
        }
    }
}
