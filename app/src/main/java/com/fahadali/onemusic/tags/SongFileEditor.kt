package com.fahadali.onemusic.tags

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Changes the tags and the cover inside a song's file.
 *
 * The file is the listener's own, so nothing is ever tried out on it. A copy is edited, and read again: only when it says what was
 * asked for, and sounds exactly as before ([SoundPrint]), are its bytes written over the original's. The copy is kept until every one
 * of them is there. If that is cut short (the app is killed, the card is pulled), the copy is still whole, and the save is finished
 * from it: at the next start ([finishAll]), or when the listener asks ([finish]).
 *
 * One file at a time: a second save, or a read, waits for the one before it.
 */
class SongFileEditor(
    private val context: Context,
    private val files: TagFiles = TagLibFiles,
    private val sound: (File) -> String? = SoundPrint::of,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** A descriptor of [ParcelFileDescriptor]'s file for [files] to read or write, and to close. */
    private val descriptor: (ParcelFileDescriptor) -> Int = { it.dup().detachFd() },
) {

    /** A file's tags as they were read: what the page starts from, and what an edit is worked out against. */
    class Loaded(val contents: TagFiles.Contents) {
        val fields: Map<TagField, String> = SongTags.read(contents.properties)
        val cover: ByteArray? = (contents.pictures.firstOrNull { it.type == FRONT } ?: contents.pictures.firstOrNull())?.data
    }

    sealed interface CoverEdit {
        data object Keep : CoverEdit
        data object Remove : CoverEdit
        class Replace(val jpeg: ByteArray) : CoverEdit
    }

    sealed interface Result {
        data object Saved : Result

        /** Android asks first: its dialog for this one file, after which saving is tried again. */
        class AskFirst(val dialog: IntentSender) : Result

        /** Android 9 and older: the storage permission is needed. */
        data object NeedsStorage : Result
        data object NoRoom : Result

        /** It couldn't be done, and the song is as it was. */
        data object Failed : Result

        /** The edited song only got part of the way into its file, which may not play. A whole copy is kept for [finish]. */
        data object Unfinished : Result
    }

    /** Edited copies: `x.mp3`, with `x.mp3.for` beside it (the song's address and path) once the copy is good. */
    private val folder get() = File(context.filesDir, FOLDER)

    /** The tags of the song at [uri]; null when the file is gone, or is of a kind that has none. */
    suspend fun load(uri: Uri): Loaded? = lock.withLock {
        withContext(io) {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { file -> files.read { descriptor(file) } }?.let(::Loaded)
            }.onFailure { Log.w(TAG, "couldn't read the tags", it) }.getOrNull()
        }
    }

    /** Writes [changes] and [cover] into the song at [uri], whose file is [path]. */
    suspend fun save(uri: Uri, path: String?, changes: Map<TagField, String>, cover: CoverEdit): Result = lock.withLock {
        withContext(io) { opened(uri) { edit(it, uri, path, changes, cover) } }
    }

    /** Whether a save of the song at [uri] was cut short. */
    suspend fun unfinished(uri: Uri): Boolean = withContext(io) { keptFor(uri) != null }

    /** Finishes the save of the song at [uri] that was cut short. */
    suspend fun finish(uri: Uri): Result = lock.withLock {
        withContext(io) {
            val kept = keptFor(uri) ?: return@withContext Result.Failed
            opened(uri) { original ->
                if (changedSince(original, kept)) {
                    // Another app, or the listener, has put the song right since.
                    kept.drop()
                    Result.Saved
                } else {
                    put(kept, original)
                }
            }
        }
    }

    /** At start: every save that was cut short is finished, where Android still lets the file be written. The songs that were. */
    suspend fun finishAll(): List<Pair<Uri, String?>> {
        val kept = lock.withLock {
            withContext(io) {
                val all = folder.listFiles().orEmpty()
                val good = all.filter { it.name.endsWith(NOTE) }.mapNotNull(::read)
                // A copy without its note was never finished being edited: the song itself is untouched.
                for (file in all) if (!file.name.endsWith(NOTE) && good.none { it.copy == file }) file.delete()
                good
            }
        }
        return kept.filter { finish(it.uri) == Result.Saved }.map { it.uri to it.path }
    }

    private inline fun opened(uri: Uri, block: (ParcelFileDescriptor) -> Result): Result = try {
        context.contentResolver.openFileDescriptor(uri, "rw")?.use(block) ?: Result.Failed
    } catch (refused: SecurityException) {
        access(uri, refused)
    } catch (e: IOException) {
        Log.w(TAG, "couldn't save", e)
        Result.Failed
    }

    private fun access(uri: Uri, refused: SecurityException): Result = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            runCatching { Result.AskFirst(MediaStore.createWriteRequest(context.contentResolver, listOf(uri)).intentSender) }
                .getOrElse { Result.Failed }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && refused is RecoverableSecurityException ->
            Result.AskFirst(refused.userAction.actionIntent.intentSender)
        // Refused with the permission given (a song on a memory card): asking again would change nothing.
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED -> Result.NeedsStorage
        else -> Result.Failed
    }

    private fun edit(original: ParcelFileDescriptor, uri: Uri, path: String?, changes: Map<TagField, String>, cover: CoverEdit): Result {
        val added = (cover as? CoverEdit.Replace)?.jpeg?.size ?: 0
        folder.mkdirs()
        // Asked before, as the tag library doesn't say when it runs out of room.
        if (folder.usableSpace < original.statSize + added + SPARE_BYTES) return Result.NoRoom
        val extension = path?.substringAfterLast('.', "")?.takeIf { it.length in 1..5 } ?: "audio"
        // The name says what kind of file it is.
        val copy = File.createTempFile("song", ".$extension", folder)
        var keep = false
        try {
            FileInputStream(original.fileDescriptor).channel.let { from ->
                from.position(0)
                FileOutputStream(copy).use { to -> from.copyTo(to.channel) }
            }
            val open = { ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_WRITE).use(descriptor) }
            val before = files.read(open) ?: return Result.Failed
            val soundBefore = sound(copy)
            val properties = if (changes.isEmpty()) before.properties else SongTags.edited(before.properties, changes)
            val written = files.write(open, properties.takeIf { changes.isNotEmpty() }, pictures(before.pictures, cover))
            if (!written || sound(copy) != soundBefore || !holds(files.read(open), before, properties, changes, cover)) {
                Log.w(TAG, "the edited copy isn't what was asked for; the song is left as it was")
                return Result.Failed
            }
            if (copy.length() - original.statSize > room(original)) return Result.NoRoom
            val kept = note(copy, uri, path)
            val result = put(kept, original)
            keep = result == Result.Unfinished
            return result
        } finally {
            if (!keep) copy.delete()
        }
    }

    /** The file's pictures with [cover] made: the front cover changes, and pictures of other kinds stay. Null: nothing to write. */
    private fun pictures(now: List<TagFiles.Picture>, cover: CoverEdit): List<TagFiles.Picture>? = when (cover) {
        CoverEdit.Keep -> null
        // All of them: with only the front one gone, the back cover would show in its place.
        CoverEdit.Remove -> emptyList()
        is CoverEdit.Replace -> {
            val front = now.indexOfFirst { it.type == FRONT }.takeIf { it >= 0 } ?: 0
            listOf(TagFiles.Picture(cover.jpeg, "", FRONT, "image/jpeg")) + now.filterIndexed { i, _ -> i != front }
        }
    }

    /** Whether the copy reads back ([now]) as asked: the [changes] made, no tag of [expected] lost, and as long as [before]. */
    private fun holds(
        now: TagFiles.Contents?,
        before: TagFiles.Contents,
        expected: Map<String, List<String>>,
        changes: Map<TagField, String>,
        cover: CoverEdit,
    ): Boolean {
        if (now == null || abs(now.lengthMs - before.lengthMs) > LENGTH_SLACK_MS) return false
        val fields = SongTags.read(now.properties)
        if (changes.any { (field, text) -> !SongTags.same(field, fields[field].orEmpty(), text) }) return false
        if (!now.properties.keys.containsAll(expected.filterValues { values -> values.any(String::isNotEmpty) }.keys)) return false
        return when (cover) {
            CoverEdit.Keep -> now.pictures.size == before.pictures.size
            CoverEdit.Remove -> now.pictures.isEmpty()
            is CoverEdit.Replace -> now.pictures.any { it.data.contentEquals(cover.jpeg) }
        }
    }

    /** Bytes the song's storage can still take, a little kept back. */
    private fun room(file: ParcelFileDescriptor): Long =
        runCatching { Os.fstatvfs(file.fileDescriptor).let { it.f_bavail * it.f_frsize } - SPARE_BYTES }.getOrDefault(Long.MAX_VALUE)

    // The edited copy into the song's place.

    private class Kept(val copy: File, val note: File, val uri: Uri, val path: String?) {
        /** The note first: without it the copy means nothing. */
        fun drop() {
            note.delete()
            copy.delete()
        }
    }

    /** Writes down whose [copy] this is. From here on a save that is cut short can be finished. */
    private fun note(copy: File, uri: Uri, path: String?): Kept {
        FileOutputStream(copy, true).use { it.fd.sync() }
        val note = File(copy.path + NOTE)
        FileOutputStream(note).use {
            it.write("$uri\n${path.orEmpty()}".toByteArray())
            it.fd.sync()
        }
        return Kept(copy, note, uri, path)
    }

    private fun read(note: File): Kept? {
        val copy = File(note.path.removeSuffix(NOTE))
        val lines = runCatching { note.readText().split("\n", limit = 2) }.getOrNull()
        if (lines?.size != 2 || !copy.exists() || System.currentTimeMillis() - note.lastModified() > KEPT_MS) {
            note.delete()
            return null
        }
        return Kept(copy, note, Uri.parse(lines[0]), lines[1].ifEmpty { null })
    }

    private fun keptFor(uri: Uri): Kept? =
        folder.listFiles().orEmpty().filter { it.name.endsWith(NOTE) }.sortedByDescending(File::lastModified).mapNotNull(::read).firstOrNull { it.uri == uri }

    /** Whether the song has been written to since the save of [kept] was cut short. */
    private fun changedSince(original: ParcelFileDescriptor, kept: Kept): Boolean = runCatching {
        Os.fstat(original.fileDescriptor).st_mtime * 1000 > kept.note.lastModified() + WRITE_MS
    }.getOrDefault(false)

    /** [kept]'s bytes in place of [original]'s, tried twice. The copy goes only once they are all there. */
    private fun put(kept: Kept, original: ParcelFileDescriptor): Result {
        repeat(2) {
            try {
                val to = FileOutputStream(original.fileDescriptor).channel
                to.position(0)
                FileInputStream(kept.copy).use { it.channel.copyTo(to) }
                to.truncate(kept.copy.length())
                to.force(true)
                kept.drop()
                return Result.Saved
            } catch (e: IOException) {
                Log.w(TAG, "writing the song back failed", e)
            }
        }
        return Result.Unfinished
    }

    /** Has the phone's media list read [path] again, and waits until it has. */
    suspend fun scan(path: String) {
        withTimeoutOrNull(SCAN_WAIT_MS) {
            suspendCancellableCoroutine { waiting ->
                MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, _ -> if (waiting.isActive) waiting.resume(Unit) }
            }
        }
    }

    companion object {
        private const val TAG = "SongFileEditor"

        /** Held through every read and save, whoever asks: the folder of copies is one, too. */
        private val lock = Mutex()
        private const val FOLDER = "song-edit"
        private const val NOTE = ".for"

        /** Whether an earlier run left anything of a save behind (almost never): a look at one folder. */
        fun hasUnfinished(context: Context): Boolean = File(context.filesDir, FOLDER).list().orEmpty().isNotEmpty()

        /** What TagLib calls the front cover. */
        private const val FRONT = "Front Cover"
        private const val LENGTH_SLACK_MS = 100
        private const val SPARE_BYTES = 4L shl 20
        private const val SCAN_WAIT_MS = 10_000L

        /** The longest a save takes to write. */
        private const val WRITE_MS = 60_000L

        /** How long a copy is kept for a song that can't be written. */
        private const val KEPT_MS = 30L * 24 * 60 * 60 * 1000
    }
}

private fun FileChannel.copyTo(to: FileChannel) {
    var at = position()
    val end = size()
    while (at < end) {
        val moved = transferTo(at, end - at, to)
        if (moved <= 0) throw IOException("the copy stopped at $at of $end")
        at += moved
    }
}
