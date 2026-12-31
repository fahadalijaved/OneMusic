package com.fahadali.onemusic.engine.download

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.TrackLog
import java.io.File
import java.util.Locale

/**
 * Where a finished download goes, and how it gets there.
 *
 * By default the destination is the phone's own Music folder, in a `OneMusic` subfolder: somewhere the file manager lists, other
 * players can open, and the user can back up or delete without going through this app ([Location.MUSIC]). The other choice keeps the
 * files in the app's own folder (`filesDir/downloads/files`, [Location.APP]): nobody else sees them, and they go with the app.
 *
 *  - **API 29+, Music** goes through [MediaStore]. There is no filesystem path to write to; the store mints a row, hands back a content
 *    address, and the file exists at a location it chooses. `IS_PENDING` keeps the row invisible to everything else until the bytes
 *    are all there, so a cancelled download is never a half-file somebody can find and play.
 *  - **API 26–28, Music** is a real path. The file is written beside its final name with a `.part` suffix and renamed on completion,
 *    which is the same guarantee `IS_PENDING` gives above, and the media scanner is told afterwards.
 *
 * A download is never written here while it is arriving: it lands in its partial file (`filesDir/downloads/partial`, where it can be
 * carried on after a kill), is tagged there, and only then copied in ([Pending.commitFrom]). So a media store row is open for the
 * length of one local copy, never across a network transfer or a process death.
 */
object DownloadStore {

    private const val TAG = "OM/Download"

    /** The subfolder of Music that everything lands in. */
    const val FOLDER = "OneMusic"

    /** The media store's relative path of [FOLDER]. */
    val relativePath: String get() = "${Environment.DIRECTORY_MUSIC}/$FOLDER"

    /** Where new downloads go ([com.fahadali.onemusic.engine.settings.Keys.DOWNLOAD_LOCATION]). */
    enum class Location(val word: String) {
        /** Music/OneMusic: other apps see the files, and they stay after an uninstall. */
        MUSIC("music"),

        /** The app's own folder: only OneMusic sees them. */
        APP("app"),
        ;

        companion object {
            fun of(word: String): Location = entries.firstOrNull { it.word == word } ?: MUSIC
        }
    }

    private val nameLock = Any()
    private val reservedNames = HashSet<String>()

    /** Free space required before starting a new download. */
    const val MIN_FREE_BYTES = 64L * 1024 * 1024

    /**
     * Extra room a transfer must leave beside the bytes it still has to write: tagging rewrites the finished file with its cover, and
     * the copy into Music needs a second copy of it for a moment.
     */
    const val TRANSFER_HEADROOM_BYTES = 8L * 1024 * 1024

    class InsufficientSpaceException(message: String) : IllegalStateException(message)

    /** Distinct from a network failure: a full device must say so. */
    fun requireFreeSpace(availableBytes: Long, minimumBytes: Long = MIN_FREE_BYTES) {
        if (availableBytes < minimumBytes) {
            throw InsufficientSpaceException(
                "Not enough free storage — ${minimumBytes / (1024 * 1024)} MB is required before downloading",
            )
        }
    }

    /**
     * Whether a transfer with [remainingBytes] still to write fits in [availableBytes]. A null or negative remainder means the length
     * is not known, and only the headroom is required: refusing a download on a guess is worse than letting it fail at ENOSPC, which is
     * reported as a storage fault.
     */
    fun transferFits(availableBytes: Long, remainingBytes: Long?): Boolean {
        val remaining = (remainingBytes ?: 0L).coerceAtLeast(0L)
        return availableBytes >= remaining + TRANSFER_HEADROOM_BYTES
    }

    /** Fails a transfer that cannot finish, before it writes bytes it would have to throw away. */
    fun requireTransferSpace(availableBytes: Long, remainingBytes: Long?) {
        if (transferFits(availableBytes, remainingBytes)) return
        val needed = ((remainingBytes ?: 0L).coerceAtLeast(0L) + TRANSFER_HEADROOM_BYTES) / (1024 * 1024)
        throw InsufficientSpaceException("Not enough free storage to finish this download — $needed MB still to write")
    }

    /** Android 8 and 9 have the shared Music folder behind a permission; later versions let an app add its own files there. */
    fun canWriteTo(context: Context, location: Location): Boolean =
        location != Location.MUSIC || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** The volume a download to [location] is written to, as a path StatFs can measure. */
    fun freeSpacePath(context: Context, location: Location): String =
        if (location == Location.MUSIC) {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory().path
        } else {
            context.filesDir.path
        }

    /** Free and total bytes of the volume [path] is on; zeros when it cannot be measured. IO thread. */
    fun spaceOf(path: String): Pair<Long, Long> =
        runCatching { StatFs(path).let { it.availableBytes to it.totalBytes } }.getOrDefault(0L to 0L)

    // ---- Naming -------------------------------------------------------------

    /**
     * What the file is called: `Artist - Title.ext`. Artist first because a Music folder is sorted by name, and leading with the
     * artist is what puts an album back together in the listing.
     */
    fun fileNameFor(song: Song, extension: String): String {
        val artist = sanitise(song.artist)
        val title = sanitise(song.title)
        val stem = when {
            artist.isEmpty() -> title
            title.isEmpty() -> artist
            else -> "$artist - $title"
        }.ifEmpty { song.videoId }
        return "${stem.take(MAX_STEM_CHARS).trimEnd()}.$extension"
    }

    /** Everything a FAT32 volume, the media store or a shell would each object to, plus the whitespace that survives them. */
    private fun sanitise(raw: String): String = raw
        .replace(ILLEGAL, " ")
        .replace(WHITESPACE, " ")
        .trim()
        .trim('.')

    private val ILLEGAL = Regex("""[\\/:*?"<>|\x00-\x1F]""")
    private val WHITESPACE = Regex("""\s+""")

    /** Long enough for anything real, short of the 255-byte filename ceiling. */
    private const val MAX_STEM_CHARS = 120

    /** The first `Name (n).ext` that [taken] does not claim: a name never overwrites an unrelated recording. */
    fun nextAvailableName(name: String, taken: (String) -> Boolean): String {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var suffix = 2
        while (true) {
            val candidate = "$stem ($suffix)$extension"
            if (!taken(candidate)) return candidate
            suffix++
        }
    }

    /** What a file of some codec is called and what the store is told it is. */
    class Storable(val extension: String, val mimeType: String)

    /**
     * How to file a track of [codec], or null if the media store won't keep it. The audio collection accepts a closed list of MIME
     * types; one it doesn't recognise is refused outright. WAV's registered type is `audio/x-wav`, and ALAC ships inside an MP4, so an
     * ALAC file is an `.m4a`.
     */
    fun storable(codec: String?): Storable? = when (codec?.lowercase(Locale.ROOT)?.trim()) {
        "flac", "x-flac" -> Storable("flac", "audio/flac")
        "wav", "x-wav", "wave" -> Storable("wav", "audio/x-wav")
        "alac", "m4a", "mp4", "aac" -> Storable("m4a", "audio/mp4")
        "ogg", "opus" -> Storable("ogg", "audio/ogg")
        else -> null
    }

    // ---- Lookup -------------------------------------------------------------

    /** The address of a file already saved under [name] at [location], or null. IO thread. */
    fun existing(context: Context, name: String, location: Location): Uri? = when {
        location == Location.APP -> privateFile(context, name).takeIf { it.exists() }?.let(Uri::fromFile)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> mediaStoreEntry(context, name)
        else -> legacyFile(name).takeIf { it.exists() }?.let(Uri::fromFile)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mediaStoreEntry(context: Context, name: String): Uri? = runCatching {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf(name, "%$FOLDER%"),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))
        }
    }.onFailure { TrackLog.w(TAG, "media store lookup failed: ${it.message}") }.getOrNull()

    /** The file path the media store gives a row of its own, when it names one. IO thread. */
    fun pathOf(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.path
        return runCatching {
            @Suppress("DEPRECATION")
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    /** Whether [uri] still names a file that is there: one deleted from a file manager leaves its record behind. IO thread. */
    fun exists(context: Context, uri: Uri): Boolean = runCatching {
        if (uri.scheme == "file") return uri.path?.let { File(it).exists() } == true
        context.contentResolver.openFileDescriptor(uri, "r")?.use { true } == true
    }.getOrDefault(false)

    /** Deletes the file at [uri]. IO thread. */
    fun delete(context: Context, uri: Uri): Boolean = runCatching {
        if (uri.scheme == "file") {
            uri.path?.let { File(it).delete() } == true
        } else {
            context.contentResolver.delete(uri, null, null) > 0
        }
    }.onFailure { TrackLog.w(TAG, "could not delete a download: ${it.message}") }.getOrDefault(false)

    /**
     * Rows of this app's own left pending (a process killed mid-copy) more than [olderThanMs] ago, deleted. Returns how many went.
     * API 29+; nothing to do below it (the legacy path leaves only `.part` files, removed with their folder's other partials). IO.
     */
    fun reclaimStalePending(context: Context, nowMs: Long, olderThanMs: Long): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        return runCatching { reclaimPendingRows(context, nowMs, olderThanMs) }
            .onFailure { TrackLog.w(TAG, "could not look for stale pending rows: ${it.message}") }
            .getOrDefault(0)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun reclaimPendingRows(context: Context, nowMs: Long, olderThanMs: Long): Int {
        val resolver = context.contentResolver
        val cutoffSeconds = (nowMs - olderThanMs) / 1000
        val selection = "${MediaStore.MediaColumns.IS_PENDING} = 1 AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
            "${MediaStore.MediaColumns.DATE_ADDED} < ?"
        val args = arrayOf("$relativePath%", cutoffSeconds.toString())
        val ids = ArrayList<Long>()
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val query = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            resolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, query, null)
        } else {
            @Suppress("DEPRECATION")
            resolver.query(MediaStore.setIncludePending(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI), projection, selection, args, null)
        }
        cursor?.use {
            while (it.moveToNext()) {
                val owner = it.getString(1)
                if (owner == null || owner == context.packageName) ids += it.getLong(0)
            }
        }
        return ids.count { id ->
            runCatching { resolver.delete(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id), null, null) > 0 }
                .getOrDefault(false)
        }
    }

    /**
     * Android's one confirm for deleting [uris] (media store rows this install does not own: made before a reinstall). API 30+; null
     * below it, or when Android will not make one. IO thread.
     */
    fun deleteRequest(context: Context, uris: List<String>): DeleteConsent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return null
        return runCatching {
            val pending = MediaStore.createDeleteRequest(context.contentResolver, uris.map(Uri::parse))
            DeleteConsent(uris, pending.intentSender)
        }.onFailure { TrackLog.w(TAG, "no delete request: ${it.message}") }.getOrNull()
    }

    /** Where the file at [uri] is: under the app's own folder, or in Music. */
    fun locationOf(context: Context, uri: Uri): Location {
        val path = if (uri.scheme == "file") uri.path else null
        return if (path != null && path.startsWith(privateFolder(context).path)) Location.APP else Location.MUSIC
    }

    /** Copies the file at [uri] into [to]; false when it could not be read. IO thread. */
    fun copyOut(context: Context, uri: Uri, to: File): Boolean = runCatching {
        val input = if (uri.scheme == "file") File(requireNotNull(uri.path)).inputStream() else context.contentResolver.openInputStream(uri)
        requireNotNull(input).use { source -> to.outputStream().use { source.copyTo(it, COPY_BUFFER) } }
        true
    }.onFailure { to.delete() }.getOrDefault(false)

    /**
     * Writes [from] over the file at [uri], truncating it first ("wt"): the file keeps its place, its name and its media store row
     * (only this install's own rows can be written). False when it could not be. IO thread.
     */
    fun writeBack(context: Context, uri: Uri, from: File): Boolean = runCatching {
        val output = if (uri.scheme == "file") File(requireNotNull(uri.path)).outputStream() else context.contentResolver.openOutputStream(uri, "wt")
        requireNotNull(output).use { sink -> from.inputStream().use { it.copyTo(sink, COPY_BUFFER) } }
        true
    }.onFailure { TrackLog.w(TAG, "could not write a download back: ${it.javaClass.simpleName}") }.getOrDefault(false)

    /** Up to [max] bytes from the start of the file at [uri]; null when it cannot be read. IO thread. */
    fun head(context: Context, uri: Uri, max: Int): ByteArray? = runCatching {
        val input = if (uri.scheme == "file") File(requireNotNull(uri.path)).inputStream() else context.contentResolver.openInputStream(uri)
        requireNotNull(input).use { source ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(COPY_BUFFER)
            while (out.size() < max) {
                val read = source.read(buffer, 0, minOf(buffer.size, max - out.size()))
                if (read == -1) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }.getOrNull()

    /** The length of the file at [uri] as it is now; null when it cannot be read. IO thread. */
    fun lengthOf(context: Context, uri: Uri): Long? = runCatching {
        if (uri.scheme == "file") {
            File(requireNotNull(uri.path)).takeIf { it.isFile }?.length()
        } else {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
        }
    }.getOrNull()

    // ---- Writing ------------------------------------------------------------

    /**
     * Reserves a destination name and begins its entry, atomically: two workers finishing songs with the same artist and title at
     * once would otherwise both see "no file yet" and choose the same name. The reservation is released by [Pending.commitFrom] or
     * [Pending.abort]. IO thread.
     */
    fun reserveAndBegin(context: Context, baseName: String, mimeType: String, wanted: Location): Pending = synchronized(nameLock) {
        // A song already fetched is not thrown away for a permission: it stays in the app's folder, from where it can be moved.
        val location = if (canWriteTo(context, wanted)) wanted else Location.APP
        var candidate = baseName
        if (candidate in reservedNames || existing(context, candidate, location) != null) {
            candidate = nextAvailableName(baseName) { it in reservedNames || existing(context, it, location) != null }
        }
        reservedNames += candidate
        try {
            begin(context, candidate, mimeType, location).also { pending ->
                pending.releaseReservation = { synchronized(nameLock) { reservedNames.remove(candidate) } }
            }
        } catch (t: Throwable) {
            reservedNames.remove(candidate)
            throw t
        }
    }

    /**
     * A destination that exists but is not yet a file anyone else can see. Every path out of here is either [commitFrom] or [abort]:
     * a partial file must never survive a failure looking like a whole one.
     */
    class Pending internal constructor(
        private val context: Context,
        val uri: Uri,
        val name: String,
        /** Set when the destination is a real file: the `.part` beside it. */
        private val part: File?,
        /** Set when the destination is a real file: what [part] becomes. */
        private val target: File?,
        /** A legacy Music file, which the media scanner has to be told about. */
        private val scan: Boolean,
    ) {
        internal var releaseReservation: (() -> Unit)? = null
        private var released = false

        private fun releaseOnce() {
            if (released) return
            released = true
            releaseReservation?.invoke()
            releaseReservation = null
        }

        /** Moves (or copies) [source] into this destination and makes it visible. Returns the finished file's address. */
        fun commitFrom(source: File): Uri {
            try {
                return commitNow(source)
            } catch (t: Throwable) {
                abortNow()
                throw t
            } finally {
                releaseOnce()
            }
        }

        private fun commitNow(source: File): Uri {
            if (part != null && target != null) {
                // Same volume for the private folder: a rename. The legacy Music folder is another one: a copy.
                if (!source.renameTo(part)) {
                    source.inputStream().use { input -> part.outputStream().use { input.copyTo(it, COPY_BUFFER) } }
                }
                if (!part.renameTo(target)) throw DownloadStorageException("could not finish writing the file")
                source.delete()
                if (scan) MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), null, null)
                return Uri.fromFile(target)
            }
            val out = context.contentResolver.openOutputStream(uri, "w") ?: throw DownloadStorageException("could not open the file")
            out.use { sink -> source.inputStream().use { it.copyTo(sink, COPY_BUFFER) } }
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            source.delete()
            return uri
        }

        /** Gives the destination up; nothing of it stays. */
        fun abort() {
            try {
                abortNow()
            } finally {
                releaseOnce()
            }
        }

        private fun abortNow() {
            if (part != null) {
                part.delete()
            } else {
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
    }

    private fun begin(context: Context, name: String, mimeType: String, location: Location): Pending {
        if (location == Location.APP) {
            val target = privateFile(context, name)
            val folder = target.parentFile ?: throw DownloadStorageException("no download folder")
            if (!folder.exists() && !folder.mkdirs()) throw DownloadStorageException("could not create the download folder")
            val part = File(folder, ".$name.part")
            part.delete()
            return Pending(context, Uri.fromFile(target), name, part = part, target = target, scan = false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            // A MIME type the audio collection doesn't recognise is an IllegalArgumentException from inside the resolver.
            val uri = runCatching { context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) }
                .getOrElse { cause ->
                    TrackLog.w(TAG, "the media store refused $mimeType: ${cause.message}")
                    throw DownloadStorageException("Android won't store ${name.substringAfterLast('.', mimeType)} files in Music", cause)
                } ?: throw DownloadStorageException("could not create the file in Music")
            return Pending(context, uri, name, part = null, target = null, scan = false)
        }
        val target = legacyFile(name)
        val folder = target.parentFile ?: throw DownloadStorageException("no Music folder on this phone")
        if (!folder.exists() && !folder.mkdirs()) throw DownloadStorageException("could not create the Music folder")
        val part = File(folder, "$name.part")
        part.delete()
        return Pending(context, Uri.fromFile(target), name, part = part, target = target, scan = true)
    }

    @Suppress("DEPRECATION")
    private fun legacyFile(name: String) =
        File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), FOLDER), name)

    /** The folder downloads kept only in OneMusic live in. */
    fun privateFolder(context: Context): File = File(DownloadPaths.root(context), DownloadPaths.FILES)

    private fun privateFile(context: Context, name: String) = File(privateFolder(context), name)

    private const val COPY_BUFFER = 64 * 1024
}

/** The folders and files of `filesDir/downloads`. */
object DownloadPaths {
    const val ROOT = "downloads"
    const val INDEX = "downloads.json"
    const val JOURNAL = "jobs.json"
    const val PARTIAL = "partial"
    const val ART = "art"
    const val FILES = "files"

    fun root(context: Context): File = File(context.filesDir, ROOT)

    /** A partial's file name: `<videoId>.<itag>.part`. */
    fun partialName(videoId: String, itag: Int): String = "$videoId.$itag.part"
}
