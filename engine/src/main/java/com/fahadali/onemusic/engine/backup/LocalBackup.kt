package com.fahadali.onemusic.engine.backup

import android.content.Context
import android.net.Uri
import com.fahadali.onemusic.engine.library.FavouritesFile
import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.PlaylistsFile
import com.fahadali.onemusic.engine.search.SearchHistoryFile
import com.fahadali.onemusic.engine.search.SearchHistoryStore
import com.fahadali.onemusic.engine.settings.PrefValue
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.stats.ListeningStore
import com.fahadali.onemusic.engine.stats.StoredBucket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A whole backup file. */
@Serializable
data class BackupFile(
    val app: String = "",
    val schemaVersion: Int = 0,
    /** Which version of the app wrote it, for the reader only. */
    val versionName: String = "",
    val exportedAt: String = "",
    val settings: Map<String, PrefValue> = emptyMap(),
    val playlists: PlaylistsFile = PlaylistsFile(),
    val favourites: FavouritesFile = FavouritesFile(),
    val searchHistory: SearchHistoryFile = SearchHistoryFile(),
    /** Listening history by month ("YYYY-MM"). */
    val listening: Map<String, StoredBucket> = emptyMap(),
)

/** What a restore did. */
sealed interface ImportResult {
    /** Everything was replaced with the file's. */
    data class Ok(val settings: Int, val playlists: Int, val favourites: Int, val months: Int, val from: String) : ImportResult

    /** The file is not a OneMusic backup. Nothing was changed. */
    data object NotOurs : ImportResult

    /** The file was written by a newer version of OneMusic. Nothing was changed. */
    data object Newer : ImportResult

    /** The file could not be read. Nothing was changed. */
    data object Corrupt : ImportResult

    /** The file was good but a store could not be written; what was written before it stays. */
    data object WriteFailed : ImportResult
}

/** What a backup held. */
data class ExportSummary(val settings: Int, val playlists: Int, val favourites: Int, val months: Int)

/**
 * The user's own data in one JSON file they keep: settings (never this phone's own state), playlists, favourites, recent searches
 * and listening history. Not the songs, not caches.
 *
 * A restore is all or nothing as far as reading goes: the whole file is read and checked (ours, a schema this version knows) before
 * anything on the phone changes. It then replaces each store in turn, settings last, and every screen follows (the stores publish
 * their new values); no restart.
 */
class LocalBackup(
    private val settings: SettingsStore,
    private val playlists: PlaylistStore,
    private val favourites: FavouritesStore,
    private val searchHistory: SearchHistoryStore,
    private val listening: ListeningStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** Writes a backup to [out] (left open). */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun export(out: OutputStream, versionName: String): ExportSummary = withContext(io) {
        val file = BackupFile(
            app = APP_TAG,
            schemaVersion = SCHEMA_VERSION,
            versionName = versionName,
            exportedAt = Instant.ofEpochMilli(clock()).toString(),
            settings = settings.export(),
            playlists = playlists.export(),
            favourites = favourites.export(),
            searchHistory = searchHistory.export(),
            listening = listening.exportAll().associateBy { it.month },
        )
        json.encodeToStream(BackupFile.serializer(), file, out)
        out.flush()
        ExportSummary(file.settings.size, file.playlists.playlists.size, file.favourites.items.size, file.listening.size)
    }

    /** Reads a backup from [input] (left open) and, if it is a good one, replaces everything with it. */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun import(input: InputStream): ImportResult = withContext(io) {
        val file = try {
            json.decodeFromStream(BackupFile.serializer(), input)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext ImportResult.Corrupt
        }
        if (file.app != APP_TAG) return@withContext ImportResult.NotOurs
        if (file.schemaVersion > SCHEMA_VERSION) return@withContext ImportResult.Newer
        if (file.schemaVersion < 1) return@withContext ImportResult.Corrupt

        val written = listening.importAll(file.listening.values.toList()) &&
            playlists.import(file.playlists) &&
            favourites.import(file.favourites) &&
            searchHistory.import(file.searchHistory)
        if (!written) return@withContext ImportResult.WriteFailed
        val restored = settings.import(file.settings)
        ImportResult.Ok(restored, file.playlists.playlists.size, file.favourites.items.size, file.listening.size, file.versionName)
    }

    /** Writes a backup to the document at [target] (one the user picked). */
    suspend fun export(context: Context, target: Uri, versionName: String): ExportSummary = withContext(io) {
        val out = context.contentResolver.openOutputStream(target, "wt") ?: error("cannot open $target")
        out.use { export(it, versionName) }
    }

    /** Restores from the document at [source]. */
    suspend fun import(context: Context, source: Uri): ImportResult = withContext(io) {
        val input = runCatching { context.contentResolver.openInputStream(source) }.getOrNull() ?: return@withContext ImportResult.Corrupt
        input.use { import(it) }
    }

    companion object {
        const val APP_TAG = "onemusic"
        const val SCHEMA_VERSION = 1

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
            prettyPrint = true
        }

        /** A name for a new backup, dated so the next one does not replace it. */
        fun suggestedName(today: LocalDate = LocalDate.now(ZoneId.systemDefault())): String =
            "onemusic-backup-${DateTimeFormatter.ISO_LOCAL_DATE.format(today)}.json"
    }
}
