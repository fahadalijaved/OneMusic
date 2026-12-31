package com.fahadali.onemusic.engine.download.tag

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.net.TrackLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.max

/**
 * Embeds title, artist, album, cover art, the song's video id and its lyrics ([LyricsTag]) into a download that has just finished arriving, so it reads
 * correctly in a file manager or another player rather than only inside OneMusic, and so a reinstall can find the file's song again
 * (the id item).
 *
 * The file tagged is always the finished partial in the app's own folder (`filesDir/downloads/partial`), before it is copied to its
 * place in Music: a plain file this process owns, so nothing here goes through a content resolver.
 *
 * Best-effort throughout, deliberately: the cover fetch is a network call that can fail for reasons that have nothing to do with the
 * download that already succeeded, and [Mp4Tagger], [WebmTagger], [FlacTagger] and [OggOpusTagger] all fall back to returning their
 * input unchanged on anything they don't recognise. Every step here is caught rather than left to propagate: a tagging failure should
 * cost the tags, not the file.
 */
class MediaTagger(
    /** Where artwork sidecars live (`filesDir/downloads/art`). */
    private val artDir: File,
    /** A scratch folder for the streaming FLAC rewrite (the cache folder). */
    private val scratchDir: File,
    private val client: () -> OkHttpClient = { Http.client },
    /** Whether a cover may be fetched now (not while offline: the embedded cover is optional). */
    private val mayFetch: () -> Boolean = { true },
    /** Files larger than this are tagged by their head only. */
    private val inMemoryMax: Long = IN_MEMORY_MAX_BYTES,
) {

    /** A cover ready to embed. */
    class Artwork(val bytes: ByteArray, val mime: String)

    /**
     * One tagging pass at a time, across every download worker. Not about correctness (the workers write different files) but about
     * the heap: [embed] reads a finished track of up to [inMemoryMax] bytes into memory, and a tagger builds a second copy of it.
     * Serialising costs nothing that matters next to the transfer that came before.
     */
    private val taggingLock = Mutex()

    /** Serialises the creation of a shared artwork sidecar (an album's songs share one). */
    private val artworkFileLock = Any()

    /**
     * The cover for [song]: its sidecar when one is kept, else fetched (when allowed, and [fetch]: not for a download made from the
     * song cache while the network holds the rest). Null when there is none. IO thread.
     */
    fun artworkFor(song: Song, fetch: Boolean = true): Artwork? {
        val url = song.thumbnailUrl
        if (url.isNullOrBlank()) {
            TrackLog.d(TAG, "no artwork url; saving it without a cover", about = song.videoId)
            return null
        }
        cachedArtwork(url)?.let { return it }
        if (!fetch || !mayFetch()) return null
        return fetchCover(song.artworkAt(COVER_FETCH_PX) ?: url, song.videoId)
    }

    /**
     * Keeps a local copy of [artwork] beside the downloads, so lists can draw a downloaded song's cover offline without reading it back
     * out of the audio file. Returns the sidecar's `file://` address, or null when it could not be written.
     */
    fun persistArtwork(sourceUrl: String?, artwork: Artwork?): String? {
        if (artwork == null || artwork.bytes.isEmpty()) return null
        return runCatching {
            val target = artworkFile(sourceUrl, artwork)
            synchronized(artworkFileLock) {
                if (!target.exists()) {
                    if (!artDir.exists() && !artDir.mkdirs()) error("could not create the artwork folder")
                    val temp = File(artDir, ".${target.name}-${System.nanoTime()}.part")
                    try {
                        temp.writeBytes(artwork.bytes)
                        if (!temp.renameTo(target) && !target.exists()) temp.copyTo(target, overwrite = false)
                    } finally {
                        temp.delete()
                    }
                }
            }
            "file://" + target.absolutePath
        }.onFailure { TrackLog.w(TAG, "could not save an artwork sidecar: ${it.message}") }.getOrNull()
    }

    private fun cachedArtwork(sourceUrl: String): Artwork? = runCatching {
        artworkFile(sourceUrl).takeIf { it.isFile }?.readBytes()?.takeIf { it.isNotEmpty() }?.let { Artwork(it, "image/jpeg") }
    }.getOrNull()

    /** Removes sidecars no download names any more ([referencedNames]), older than a download could still be running. */
    fun reclaimOrphanedArtwork(referencedNames: Set<String>, nowMillis: Long, minAgeMillis: Long = ORPHAN_MIN_AGE_MS): Int {
        val removed = orphanedArtwork(artDir, referencedNames, nowMillis, minAgeMillis).count { it.delete() }
        if (removed > 0) TrackLog.d(TAG, "reclaimed $removed orphaned artwork sidecars")
        return removed
    }

    private fun artworkFile(sourceUrl: String?, artwork: Artwork? = null): File {
        val key = if (sourceUrl.isNullOrBlank()) artwork?.bytes ?: byteArrayOf() else sourceUrl.toByteArray(Charsets.UTF_8)
        return File(artDir, sha256(key) + ".jpg")
    }

    /**
     * Tags [file] (a finished download of [extension]) for [song], with [artwork] when there is one. Never throws; a file it cannot
     * tag is left exactly as it was.
     */
    suspend fun embed(file: File, song: Song, extension: String, artwork: Artwork?, lyrics: LyricsTag.Embeddable? = null) {
        if (!carriesTags(extension)) return
        taggingLock.withLock { embedNow(file, song, extension, artwork, lyrics) }
    }

    /**
     * Adds [lyrics] to [file], a song saved earlier (already tagged): "Add lyrics to downloaded songs". An MP4 or a WebM gets the
     * lyrics items alone (its title, cover and id are already in it); a FLAC or an Ogg Opus file has its comments written again with
     * the lyrics, its cover kept. True when the lyrics read back from the file afterwards. Never throws.
     */
    suspend fun addLyrics(file: File, song: Song, extension: String, lyrics: LyricsTag.Embeddable): Boolean {
        if (!carriesTags(extension)) return false
        val appendOnly = extension == "m4a" || extension == "webm"
        val tagged = if (appendOnly) song.copy(title = "", artist = "", albumName = null, videoId = "") else song
        taggingLock.withLock { embedNow(file, tagged, extension, null, lyrics) }
        return hasLyrics(file)
    }

    private fun embedNow(file: File, song: Song, extension: String, artwork: Artwork?, lyrics: LyricsTag.Embeddable?) {
        // FLAC is the format worth not doing in memory, and the only one that can be done any other way.
        if (extension == "flac" && tagFlacStreaming(file, song, artwork, lyrics)) return
        // A long track (an hour's mix is 60 to 70 MB) is never read whole: two copies of it would crowd the player and the screens out
        // of the heap. Only its head is rewritten, and the audio copied through.
        if (file.length() > inMemoryMax) {
            tagLarge(file, song, extension, artwork, lyrics)
            return
        }

        val original = runCatching { file.readBytes() }
            .onFailure { TrackLog.w(TAG, "could not read the download for tagging: ${it.message}", about = song.videoId) }
            .getOrNull() ?: return
        val tagged = runCatching {
            when (extension) {
                // Indexed first: a fragmented file saved without a `sidx` plays but cannot seek. Returns [original] when it has nothing
                // to add, so the identity check below still holds.
                "m4a" -> Mp4Tagger.tag(
                    Mp4Sidx.ensure(original), song.title, song.artist, song.albumName, artwork?.bytes, coverIsPng = false,
                    videoId = song.videoId, lyrics = lyrics?.plain, wordLyrics = lyrics?.enhanced,
                )
                "flac" -> FlacTagger.tag(
                    original, song.title, song.artist, song.albumName, artwork?.bytes, artwork?.mime ?: "image/jpeg", song.videoId,
                    lyrics?.plain, lyrics?.enhanced,
                )
                "ogg", "opus" -> OggOpusTagger.tag(
                    original, song.title, song.artist, song.albumName, artwork?.bytes, artwork?.mime ?: "image/jpeg", song.videoId,
                    lyrics?.plain, lyrics?.enhanced,
                )
                else -> WebmTagger.tag(
                    original, song.title, song.artist, song.albumName, artwork?.bytes, artwork?.mime ?: "image/jpeg", song.videoId,
                    lyrics?.plain, lyrics?.enhanced,
                )
            }
        }.onFailure {
            // An OutOfMemoryError on a large file is the usual one, and reads as a song that saved without its cover.
            TrackLog.w(TAG, "could not build tags (${original.size}B $extension): $it", about = song.videoId)
        }.getOrNull() ?: return

        // Every tagger hands back the same array when there was nothing safe to do.
        if (tagged === original) return
        replaceWith(file, tagged)
    }

    /**
     * Tags a FLAC without holding it in memory: the metadata lives in a block chain at the front and nothing addresses itself by an
     * absolute offset, so only the front is read and the frames are copied through. True when the file has been dealt with (rewritten,
     * or found to have nothing to write); false asks the caller to fall back to the in-memory path.
     */
    private fun tagFlacStreaming(file: File, song: Song, artwork: Artwork?, lyrics: LyricsTag.Embeddable?): Boolean {
        val head = readPrefix(file, FLAC_HEAD_BYTES) ?: return false
        val wholeFile = head.size < FLAC_HEAD_BYTES
        val rewrite = FlacTagger.header(
            head, song.title, song.artist, song.albumName, artwork?.bytes, artwork?.mime ?: "image/jpeg", song.videoId,
            lyrics?.plain, lyrics?.enhanced,
        ) ?: return wholeFile

        val temp = File(scratchDir, "tagging-${System.nanoTime()}.flac")
        return runCatching {
            scratchDir.mkdirs()
            temp.outputStream().buffered().use { sink ->
                sink.write(rewrite.metadata)
                file.inputStream().use { source ->
                    source.skipFully(rewrite.audioStart.toLong())
                    source.copyTo(sink, COPY_BUFFER)
                }
            }
            if (!temp.renameTo(file)) {
                temp.inputStream().use { source -> file.outputStream().use { source.copyTo(it, COPY_BUFFER) } }
            }
            true
        }.onFailure {
            TrackLog.w(TAG, "streaming flac tag failed: ${it.message}", about = song.videoId)
        }.also { temp.delete() }.getOrDefault(false)
    }

    /**
     * Tags a file too big for memory: an MP4 with `moov` ahead of its media, or an Ogg Opus file, by rewriting the head and copying the
     * rest through a temporary beside it. Any other layout is left untagged (it still plays; only a reinstall cannot find its song).
     */
    private fun tagLarge(file: File, song: Song, extension: String, artwork: Artwork?, lyrics: LyricsTag.Embeddable?) {
        val temp = File(file.path + ".tagging")
        val wrote = runCatching {
            when (extension) {
                "m4a" -> Mp4Tagger.tagFile(
                    file, temp, song.title, song.artist, song.albumName, artwork?.bytes, coverIsPng = false, videoId = song.videoId,
                    headMax = HEAD_MAX_BYTES, lyrics = lyrics?.plain, wordLyrics = lyrics?.enhanced,
                )
                "ogg", "opus" -> OggOpusTagger.tagFile(
                    file, temp, song.title, song.artist, song.albumName, artwork?.bytes, artwork?.mime ?: "image/jpeg", song.videoId,
                    headMax = HEAD_MAX_BYTES, lyrics = lyrics?.plain, wordLyrics = lyrics?.enhanced,
                )
                else -> false
            }
        }.getOrDefault(false)
        if (!wrote) {
            temp.delete()
            TrackLog.w(TAG, "left a ${file.length()}B $extension untagged: too big to tag in memory, and no head to rewrite", about = song.videoId)
            return
        }
        if (!temp.renameTo(file)) {
            runCatching { temp.inputStream().use { source -> file.outputStream().use { source.copyTo(it, COPY_BUFFER) } } }
                .onFailure { TrackLog.w(TAG, "could not write tags: ${it.message}") }
            temp.delete()
        }
    }

    /** Writes [bytes] over [file] through a temporary beside it, so a kill mid-write leaves the untagged file whole. */
    private fun replaceWith(file: File, bytes: ByteArray) {
        runCatching {
            val temp = File(file.path + ".tagging")
            temp.writeBytes(bytes)
            if (!temp.renameTo(file)) {
                file.writeBytes(bytes)
                temp.delete()
            }
        }.onFailure { TrackLog.w(TAG, "could not write tags: ${it.message}") }
    }

    private fun readPrefix(file: File, max: Int): ByteArray? = readHead(file, max)

    /** [InputStream.skip] may skip fewer bytes than asked for; landing short would splice a frame header onto the metadata. */
    private fun InputStream.skipFully(count: Long) {
        var left = count
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) {
                left -= skipped
                continue
            }
            if (read() == -1) error("file ended ${left}B before its audio frames")
            left--
        }
    }

    private fun fetchCover(url: String, videoId: String): Artwork? = runCatching {
        client().newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val raw = response.body.bytes()
            val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return@runCatching null
            val scaled = downscale(bitmap, COVER_MAX_SIDE)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 92, out)
            Artwork(out.toByteArray(), "image/jpeg")
        }
    }.onFailure { TrackLog.d(TAG, "no cover saved: ${it.message}", about = videoId) }.getOrNull()

    private fun downscale(bitmap: Bitmap, maxSide: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxSide) return bitmap
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    companion object {
        private const val TAG = "OM/Download"

        /** Whether [file] carries lyrics a reader finds (in its first [EmbeddedLyrics.MAX_TAG_BYTES], as the player reads it). IO. */
        fun hasLyrics(file: File): Boolean =
            readHead(file, EmbeddedLyrics.MAX_TAG_BYTES)?.let { EmbeddedLyrics.fromBytes(it) } != null

        /** Up to [max] bytes from the start of [file]; null when it cannot be read. */
        fun readHead(file: File, max: Int): ByteArray? = runCatching {
            file.inputStream().use { source ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(COPY_BUFFER)
                while (out.size() < max) {
                    val read = source.read(buffer, 0, minOf(buffer.size, max - out.size()))
                    if (read == -1) break
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()

        /** Long side of the embedded cover: plenty for a lock screen or a car head unit, without ballooning the file. */
        private const val COVER_MAX_SIDE = 1000

        /** The size the cover is asked for before it is scaled down. */
        private const val COVER_FETCH_PX = 1200

        /** How much of a FLAC is read to be sure the whole metadata chain is in hand. */
        private const val FLAC_HEAD_BYTES = 16 * 1024 * 1024

        private const val COPY_BUFFER = 64 * 1024

        /** Larger files are tagged by rewriting their head only ([tagLarge]), never in memory. */
        const val IN_MEMORY_MAX_BYTES = 24L * 1024 * 1024

        /** The most of a large file's head read to tag it (a `moov` with its sample tables, or the Ogg header pages with a cover). */
        const val HEAD_MAX_BYTES = 8 * 1024 * 1024

        /** A sidecar younger than this may belong to a download still running. */
        const val ORPHAN_MIN_AGE_MS = 24L * 60 * 60 * 1000L

        /** The containers there is a tagger for. */
        private val TAGGABLE = setOf("m4a", "webm", "flac", "ogg", "opus")

        /** Whether a file of [extension] gets tags at all. */
        fun carriesTags(extension: String): Boolean = extension in TAGGABLE

        /** The sidecar file name a `file://` artwork address names, or null when it is not a sidecar. */
        fun sidecarName(address: String?): String? =
            address?.takeIf { it.startsWith("file://") && it.endsWith(".jpg") }?.substringAfterLast('/')

        /**
         * Sidecars in [root] no record names ([referencedNames]) and too old to belong to a download still running. Only `.jpg`
         * sidecars: a partial write (`.name.part`) or any other file is left alone.
         */
        fun orphanedArtwork(root: File, referencedNames: Set<String>, nowMillis: Long, minAgeMillis: Long = ORPHAN_MIN_AGE_MS): List<File> {
            val entries = root.listFiles() ?: return emptyList()
            return entries.filter { entry ->
                entry.isFile &&
                    entry.name.endsWith(".jpg", ignoreCase = true) &&
                    !entry.name.startsWith(".") &&
                    entry.name !in referencedNames &&
                    nowMillis - entry.lastModified() >= minAgeMillis
            }
        }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
