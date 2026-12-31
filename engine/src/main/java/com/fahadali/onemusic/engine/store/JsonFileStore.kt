package com.fahadali.onemusic.engine.store

import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream

/**
 * One JSON file under the app's files folder holding one value of [T], with the rules every OneMusic store keeps:
 *
 *  - The file is a JSON object carrying `"schemaVersion"` next to [T]'s own fields. A file from an older schema goes through
 *    [migrate] on the way in. A file from a newer one (the app was downgraded) is shown but never written: [readOnly] is set and
 *    every edit is refused, so the newer app finds its data untouched when it comes back.
 *  - Read once, lazily, on [io]: [value] is null until then, and nothing waits for it on the main thread.
 *  - Written aside to `<name>.tmp`, synced and renamed over the file, so a kill mid-write leaves the last good file. A leftover
 *    `.tmp` is never read.
 *  - A file that does not parse is moved aside to `<name>.bad-<millis>` and the store starts empty; it is never overwritten.
 *  - Writes come from one writer coroutine in [scope] that takes only the newest value: a burst of edits is one write.
 *
 * Edits ([update], [replace]) are serialised: each sees the value the last one left.
 *
 * The bytes on disk go through [codec] (identity by default, so the file is plain UTF-8 JSON). A store of secrets passes an
 * encrypting one; bytes it cannot decode (a key lost after a restore to another phone) are moved aside like a file that does not
 * parse, and the store starts empty. A codec that cannot run at the moment ([Codec.Unavailable]: the keystore not ready yet) leaves the
 * file where it is: the store reads as empty and refuses edits for this run, as for a newer schema.
 *
 * Read failures are logged by kind only, never with their message: a decoding error quotes the JSON it was given, which for a store
 * of secrets is the cookie.
 */
class JsonFileStore<T>(
    private val file: File,
    private val serializer: KSerializer<T>,
    private val schemaVersion: Int,
    private val empty: () -> T,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val migrate: (from: Int, body: JsonObject) -> JsonObject = { _, body -> body },
    private val clock: () -> Long = System::currentTimeMillis,
    private val codec: Codec = Codec.Identity,
) {

    /** How the store's bytes are written and read back. [decode] throws on bytes it cannot read. */
    interface Codec {
        fun encode(plain: ByteArray): ByteArray

        fun decode(stored: ByteArray): ByteArray

        /** The codec cannot run now (its key store is not ready), which says nothing about the bytes: they are left alone. */
        class Unavailable(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

        /** The bytes as they are. */
        object Identity : Codec {
            override fun encode(plain: ByteArray): ByteArray = plain

            override fun decode(stored: ByteArray): ByteArray = stored
        }
    }

    private val mutable = MutableStateFlow<T?>(null)

    /** The stored value; null until the file has been read. */
    val value: StateFlow<T?> = mutable.asStateFlow()

    private val mutableReadOnly = MutableStateFlow(false)

    /** The file was written by a newer version of the app: it is shown but every edit is refused. */
    val readOnly: StateFlow<Boolean> = mutableReadOnly.asStateFlow()

    private val loadLock = Mutex()
    private val editLock = Mutex()
    private val writeLock = Mutex()
    private val wanted = Channel<Unit>(Channel.CONFLATED)

    /** Bumped by every accepted edit, and set to the edit written last by the writer. */
    private var editRevision = 0L
    private val writtenRevision = MutableStateFlow(0L)

    @Volatile private var loaded = false

    init {
        scope.launch(io) {
            for (signal in wanted) writeLatest()
        }
    }

    /** The value, read from the file the first time it is asked for. */
    suspend fun load(): T {
        if (loaded) return mutable.value ?: empty()
        return loadLock.withLock {
            if (!loaded) {
                val read = withContext(io) { readFile() }
                mutable.value = read
                loaded = true
            }
            mutable.value ?: empty()
        }
    }

    /**
     * Applies [transform] to the value and stores the result (written soon after, by the writer). Returns the new value, or null
     * when the store is read-only. A [transform] that returns the same instance changes nothing and writes nothing.
     */
    suspend fun update(transform: (T) -> T): T? {
        load()
        return editLock.withLock {
            if (mutableReadOnly.value) return@withLock null
            val current = mutable.value ?: empty()
            val next = transform(current)
            if (next !== current) publish(next)
            next
        }
    }

    /** As [update], with the value [transform] picks out of the change returned along with it. */
    suspend fun <R> edit(transform: (T) -> Pair<T, R>): R? {
        load()
        return editLock.withLock {
            if (mutableReadOnly.value) return@withLock null
            val current = mutable.value ?: empty()
            val (next, result) = transform(current)
            if (next !== current) publish(next)
            result
        }
    }

    /**
     * Replaces the value with [replacement] and writes it before returning (a restore from a backup). Also clears [readOnly]: the
     * replacement is in this version's schema. False when the write failed; the value in memory is the replacement either way.
     */
    suspend fun replace(replacement: T): Boolean {
        load()
        editLock.withLock {
            mutableReadOnly.value = false
            publish(replacement)
        }
        return flush()
    }

    /** Waits until every edit made so far is on disk. False when the last write failed. */
    suspend fun flush(): Boolean {
        val target = editLock.withLock { editRevision }
        if (target == 0L) return true
        writtenRevision.first { it >= target }
        return lastWriteOk
    }

    private fun publish(next: T) {
        mutable.value = next
        editRevision++
        wanted.trySend(Unit)
    }

    @Volatile private var lastWriteOk = true

    private suspend fun writeLatest() = writeLock.withLock {
        val (snapshot, revision) = editLock.withLock { mutable.value to editRevision }
        if (snapshot != null && revision > writtenRevision.value) {
            lastWriteOk = runCatching { write(snapshot) }
                .onFailure { Log.w(TAG, "Could not write ${file.name}: ${it.message}") }
                .isSuccess
        }
        writtenRevision.value = maxOf(writtenRevision.value, revision)
    }

    private fun write(snapshot: T) {
        val body = json.encodeToJsonElement(serializer, snapshot).jsonObject
        val text = json.encodeToString(JsonObject.serializer(), JsonObject(mapOf(SCHEMA_FIELD to JsonPrimitive(schemaVersion)) + body))
        file.parentFile?.mkdirs()
        val temporary = File(file.path + TEMP_SUFFIX)
        FileOutputStream(temporary).use { out ->
            out.write(codec.encode(text.toByteArray(Charsets.UTF_8)))
            out.flush()
            out.fd.sync()
        }
        if (!temporary.renameTo(file)) {
            // Some filesystems will not rename over an existing file.
            if (!(file.delete() && temporary.renameTo(file))) {
                temporary.delete()
                error("rename failed")
            }
        }
    }

    private fun readFile(): T {
        File(file.path + TEMP_SUFFIX).delete()
        if (!file.exists()) return empty()
        val parsed = runCatching {
            val text = codec.decode(file.readBytes()).toString(Charsets.UTF_8)
            val root = json.parseToJsonElement(text).jsonObject
            val version = root[SCHEMA_FIELD]?.jsonPrimitive?.intOrNull ?: 0
            val body = JsonObject(root - SCHEMA_FIELD)
            when {
                version > schemaVersion -> {
                    mutableReadOnly.value = true
                    json.decodeFromJsonElement(serializer, body)
                }
                version < schemaVersion -> json.decodeFromJsonElement(serializer, migrate(version, body))
                else -> json.decodeFromJsonElement(serializer, body)
            }
        }
        return parsed.getOrElse { error ->
            // The kind of error only: its message can quote the file's contents.
            val kind = error::class.simpleName
            if (error is Codec.Unavailable) {
                // Nothing wrong with the file: left as it is, and never written over this run.
                mutableReadOnly.value = true
                Log.w(TAG, "${file.name} cannot be read yet ($kind); left as it is")
                return empty()
            }
            if (mutableReadOnly.value) {
                // A newer schema this version cannot read at all: still never written over.
                Log.w(TAG, "${file.name} is from a newer version and could not be read ($kind)")
                return empty()
            }
            val aside = File(file.path + BAD_SUFFIX + clock())
            Log.w(TAG, "${file.name} could not be read ($kind); kept as ${aside.name}")
            if (!file.renameTo(aside)) file.copyTo(aside, overwrite = true)
            empty()
        }
    }

    companion object {
        private const val TAG = "OneMusicStore"

        /** The field every store file carries its schema in. */
        const val SCHEMA_FIELD = "schemaVersion"

        const val TEMP_SUFFIX = ".tmp"
        const val BAD_SUFFIX = ".bad-"

        /** How every store reads and writes: unknown fields are skipped (a newer version's), defaults are not written. */
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
            explicitNulls = false
        }
    }
}
