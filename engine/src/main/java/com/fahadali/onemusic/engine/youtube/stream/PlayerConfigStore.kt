package com.fahadali.onemusic.engine.youtube.stream

import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** The remote player config as last fetched: the JSON itself and what its next fetch is conditional on. */
@Serializable
data class PlayerConfig(
    val json: String = "",
    val cachedAtMs: Long = 0L,
    val sourceUrl: String = "",
    val etag: String = "",
)

/**
 * The [InnerTubeXResolver.ConfigStore] behind the remote player config: one [JsonFileStore] file, `player_config.json` in
 * `noBackupFilesDir` (device state, never in a backup).
 *
 * InnerTubeX reads and writes it through plain getters and setters, so the value is held in memory ([load] first, on IO) and every
 * change is handed to the store's writer, which writes a burst of them (json, time, URL, ETag) once. A JSON that is too big or is not
 * a player config ([acceptable]) is never kept.
 */
class PlayerConfigStore(
    file: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
) : InnerTubeXResolver.ConfigStore {

    private val store = JsonFileStore(file, PlayerConfig.serializer(), SCHEMA_VERSION, ::PlayerConfig, scope, io, clock = clock)

    @Volatile
    private var current = PlayerConfig()

    /** Changes handed to the writer but not yet queued with it: [flush] waits for them first. */
    private val handing = ConcurrentHashMap.newKeySet<Job>()

    /** Reads the file (once). A stored config that is no longer [acceptable] is dropped, with what it was conditional on. */
    suspend fun load(): PlayerConfig {
        val read = store.load()
        current = if (read.json.isEmpty() || acceptable(read.json)) read else PlayerConfig()
        return current
    }

    /** Waits until every change so far is on disk (a change made just before is still being handed to the writer: waited for too). */
    suspend fun flush(): Boolean {
        handing.toList().joinAll()
        return store.flush()
    }

    override fun getString(key: String): String? = when (key) {
        KEY_JSON -> current.json
        KEY_SOURCE_URL -> current.sourceUrl
        KEY_ETAG -> current.etag
        else -> null
    }?.takeIf { it.isNotEmpty() }

    override fun getLong(key: String): Long? = if (key == KEY_CACHED_AT) current.cachedAtMs.takeIf { it > 0L } else null

    override fun putString(key: String, value: String) {
        change { config ->
            when (key) {
                KEY_JSON -> if (value.isEmpty() || acceptable(value)) {
                    config.copy(json = value)
                } else {
                    TrackLog.w(TAG, "player config not kept: ${value.length} chars, not a player config or over the cap")
                    config
                }
                KEY_SOURCE_URL -> config.copy(sourceUrl = value)
                KEY_ETAG -> config.copy(etag = value)
                else -> config
            }
        }
    }

    override fun putLong(key: String, value: Long) {
        if (key == KEY_CACHED_AT) change { it.copy(cachedAtMs = value) }
    }

    private fun change(transform: (PlayerConfig) -> PlayerConfig) {
        val next = synchronized(this) {
            val updated = transform(current)
            if (updated == current) return
            current = updated
            updated
        }
        // The writer takes the newest value, so a burst of changes is one write.
        val job = scope.launch(io) { store.update { if (it == current) it else current } }
        handing += job
        job.invokeOnCompletion { handing -= job }
        TrackLog.d(TAG, "player config changed (${next.json.length} chars, etag ${if (next.etag.isEmpty()) "none" else "kept"})")
    }

    companion object {
        private const val TAG = "OM/PlayerConfig"
        const val SCHEMA_VERSION = 1

        /** The store's file name, in `noBackupFilesDir`. */
        const val FILE_NAME = "player_config.json"

        /** The most a remote player config may weigh. */
        const val MAX_JSON_BYTES = 256 * 1024

        // The keys InnerTubeX's repository is read and written by.
        const val KEY_JSON = "json"
        const val KEY_CACHED_AT = "cached_at_ms"
        const val KEY_SOURCE_URL = "source_url"
        const val KEY_ETAG = "etag"

        private val lenient = Json { ignoreUnknownKeys = true }

        /** Whether [json] can be a player config: at most [MAX_JSON_BYTES], a JSON object holding a `players` object. */
        fun acceptable(json: String): Boolean {
            if (json.length > MAX_JSON_BYTES || json.toByteArray(Charsets.UTF_8).size > MAX_JSON_BYTES) return false
            val root = runCatching { lenient.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return false
            return root["players"] is JsonObject
        }
    }
}
