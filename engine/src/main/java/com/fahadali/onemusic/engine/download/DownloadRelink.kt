package com.fahadali.onemusic.engine.download

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.fahadali.onemusic.engine.download.tag.FlacTagger
import com.fahadali.onemusic.engine.download.tag.Mp4Tagger
import com.fahadali.onemusic.engine.download.tag.OggOpusTagger
import com.fahadali.onemusic.engine.format.formatDuration
import com.fahadali.onemusic.engine.net.TrackLog
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris

/**
 * Finds downloads again after a reinstall, a restore or a move to a new phone: the files in Music/OneMusic outlive the app, and every
 * one carries its song's video id in a tag ([Mp4Tagger]'s `----:com.fahadali.onemusic:id` item, [OggOpusTagger]'s and
 * [FlacTagger]'s `ONEMUSIC_ID` comment). Reading at most [HEAD_BYTES] of each file's head, the id is found and the file becomes a
 * download again: no data spent, and likes, history and the song/video switch work on it once more.
 *
 * A file made by another install of the app is not this install's ([DownloadedSong.owned] false): Android lets the app read it but
 * asks the listener before it is deleted (the Downloads page's Remove), and re-tag passes leave it alone.
 *
 * Runs on the IO threads, once, when the index is missing or empty ([Downloads.relink]); needs access to the phone's music.
 */
class DownloadRelink(private val folder: MusicFolder, private val packageName: String) {

    /** One file of Music/OneMusic as the media store lists it. */
    data class FoundFile(
        val uri: String,
        val path: String?,
        val mime: String,
        val sizeBytes: Long,
        val title: String?,
        val artist: String?,
        val album: String?,
        val durationMs: Long,
        val addedAtMs: Long,
        /** The package that made the file; null when Android does not say (it counts as another install's). */
        val ownerPackage: String?,
    )

    /** Music/OneMusic, read: its files, and the first bytes of one. */
    interface MusicFolder {
        fun files(): List<FoundFile>

        /** At most [maxBytes] from the start of the file at [uri]; null when it cannot be read. */
        fun head(uri: String, maxBytes: Int): ByteArray?
    }

    /** The downloads [folder] holds, as records: those whose head carries a video id, one per id (the newest file wins). */
    fun records(now: Long): List<DownloadedSong> {
        val found = LinkedHashMap<String, DownloadedSong>()
        val files = runCatching { folder.files() }.onFailure { TrackLog.w(TAG, "could not list Music/OneMusic: ${it.message}") }
            .getOrDefault(emptyList())
        for (file in files.sortedByDescending { it.addedAtMs }) {
            val head = folder.head(file.uri, HEAD_BYTES) ?: continue
            val id = idIn(head) ?: continue
            if (id in found) continue
            found[id] = DownloadedSong(
                song = SongMeta(
                    videoId = id,
                    title = file.title?.takeIf { it.isNotBlank() } ?: file.uri.substringAfterLast('/'),
                    artist = file.artist?.takeIf { it.isNotBlank() && it != UNKNOWN_ARTIST }.orEmpty(),
                    thumbnailUrl = thumbnailOf(id),
                    durationText = file.durationMs.takeIf { it > 0 }?.let(::formatDuration),
                    albumName = file.album?.takeIf { it.isNotBlank() },
                ),
                uri = file.uri,
                path = file.path,
                mime = file.mime,
                sizeBytes = file.sizeBytes,
                addedAt = file.addedAtMs.takeIf { it > 0 } ?: now,
                origin = DownloadOrigin.USER,
                owned = file.ownerPackage == packageName,
                single = true,
            )
        }
        return found.values.toList()
    }

    companion object {
        private const val TAG = "OM/Download"

        /** The most of a file's head read to find its id: the id is written before the cover, near the start. */
        const val HEAD_BYTES = 256 * 1024

        private const val UNKNOWN_ARTIST = "<unknown>"

        /** A found song's cover until its page is opened: YouTube's own picture of it. */
        fun thumbnailOf(videoId: String): String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        /** The video id a download's [head] carries, or null. */
        fun idIn(head: ByteArray): String? = (mp4IdIn(head) ?: commentIdIn(head))?.takeIf(YouTubeUris::isVideoId)

        private val MEAN = "com.fahadali.onemusic".toByteArray(Charsets.US_ASCII)
        private val COMMENT = "${OggOpusTagger.ID_FIELD}=".toByteArray(Charsets.US_ASCII)

        /** The `----:com.fahadali.onemusic:id` item: `mean` (ours), `name` ("id"), then the `data` box with the text. */
        private fun mp4IdIn(head: ByteArray): String? {
            var from = 0
            while (true) {
                val mean = indexOf(head, MEAN, from)
                if (mean < 0) return null
                from = mean + 1
                // name box: size(4) "name" flags(4) "id"
                val nameAt = mean + MEAN.size
                if (nameAt + 14 > head.size || !matches(head, nameAt + 4, "name")) continue
                val nameSize = u32(head, nameAt)
                if (nameSize != 14L || head[nameAt + 12] != 'i'.code.toByte() || head[nameAt + 13] != 'd'.code.toByte()) continue
                val dataAt = nameAt + 14
                if (dataAt + 16 > head.size || !matches(head, dataAt + 4, "data")) continue
                val dataSize = u32(head, dataAt).toInt()
                val valueAt = dataAt + 16
                val valueEnd = dataAt + dataSize
                if (dataSize < 16 || valueEnd > head.size) continue
                return String(head, valueAt, valueEnd - valueAt, Charsets.UTF_8)
            }
        }

        /** A Vorbis-style `ONEMUSIC_ID=…` comment (Ogg Opus, FLAC), with its little-endian length before it. */
        private fun commentIdIn(head: ByteArray): String? {
            val at = indexOf(head, COMMENT, 4)
            if (at < 0) return null
            val length = (head[at - 4].toInt() and 0xFF) or ((head[at - 3].toInt() and 0xFF) shl 8) or
                ((head[at - 2].toInt() and 0xFF) shl 16) or ((head[at - 1].toInt() and 0xFF) shl 24)
            val end = at + length
            if (length <= COMMENT.size || end > head.size) return null
            return String(head, at + COMMENT.size, length - COMMENT.size, Charsets.UTF_8)
        }

        private fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
            outer@ for (i in from..haystack.size - needle.size) {
                for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
                return i
            }
            return -1
        }

        private fun matches(b: ByteArray, at: Int, ascii: String) = at + ascii.length <= b.size && ascii.indices.all { b[at + it] == ascii[it].code.toByte() }

        private fun u32(b: ByteArray, at: Int): Long =
            ((b[at].toLong() and 0xFF) shl 24) or ((b[at + 1].toLong() and 0xFF) shl 16) or
                ((b[at + 2].toLong() and 0xFF) shl 8) or (b[at + 3].toLong() and 0xFF)
    }

    /** The phone's Music/OneMusic, through the media store (needs access to the phone's music). */
    class Phone(private val context: Context) : MusicFolder {

        companion object {
            /**
             * Whether Music/OneMusic is there (a folder is seen with no access to music; its files are not). Disk: call it off the
             * main thread.
             */
            @Suppress("DEPRECATION")
            fun folderExists(): Boolean = runCatching {
                java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC), DownloadStore.FOLDER).isDirectory
            }.getOrDefault(false)
        }

        @Suppress("DEPRECATION")
        override fun files(): List<FoundFile> {
            val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val q = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            @Suppress("DEPRECATION")
            val projection = buildList {
                add(MediaStore.MediaColumns._ID)
                add(MediaStore.MediaColumns.MIME_TYPE)
                add(MediaStore.MediaColumns.SIZE)
                add(MediaStore.Audio.AudioColumns.TITLE)
                add(MediaStore.Audio.AudioColumns.ARTIST)
                add(MediaStore.Audio.AudioColumns.ALBUM)
                add(MediaStore.Audio.AudioColumns.DURATION)
                add(MediaStore.MediaColumns.DATE_ADDED)
                add(MediaStore.MediaColumns.DATA)
                if (q) add(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
            }.toTypedArray()
            val (selection, args) = if (q) {
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("${DownloadStore.relativePath}/%")
            } else {
                "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/${DownloadStore.relativePath}/%")
            }
            val out = ArrayList<FoundFile>()
            context.contentResolver.query(collection, projection, selection, args, null)?.use { c ->
                val owner = if (q) c.getColumnIndex(MediaStore.MediaColumns.OWNER_PACKAGE_NAME) else -1
                while (c.moveToNext()) {
                    out += FoundFile(
                        uri = ContentUris.withAppendedId(collection, c.getLong(0)).toString(),
                        path = c.getString(8),
                        mime = c.getString(1) ?: "audio/mp4",
                        sizeBytes = c.getLong(2),
                        title = c.getString(3),
                        artist = c.getString(4),
                        album = c.getString(5),
                        durationMs = c.getLong(6),
                        addedAtMs = c.getLong(7) * 1000,
                        ownerPackage = if (owner >= 0) c.getString(owner) else null,
                    )
                }
            }
            return out
        }

        override fun head(uri: String, maxBytes: Int): ByteArray? = runCatching {
            context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                val buffer = ByteArray(maxBytes)
                var filled = 0
                while (filled < maxBytes) {
                    val read = input.read(buffer, filled, maxBytes - filled)
                    if (read < 0) break
                    filled += read
                }
                buffer.copyOf(filled)
            }
        }.getOrNull()
    }
}
