package com.fahadali.onemusic.engine.download

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.stream.UnplayableException
import com.fahadali.onemusic.engine.youtube.stream.StreamResolver
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** What playback asks of the downloads: where a song's file is, and that it turned out to be gone. Any thread; map reads only. */
interface DownloadedFiles {
    /** [videoId]'s downloaded file, or null when it is not downloaded (or its file was found gone). */
    fun fileFor(videoId: String): DownloadedFile?

    /** Playback could not open [videoId]'s file: the record is repaired off the main thread. */
    fun markMissing(videoId: String)
}

/** A stream to download: its address, what it is and its bitrate. */
data class ResolvedDownload(val url: String, val mime: String, val kbps: Int)

/**
 * Finds a downloadable stream of a song: AAC in MP4 under [maxKbps] ([resolve]), or for High quality Opus in WebM ([resolveOpus]; null
 * when there is none, and the download is AAC then).
 */
fun interface DownloadResolver {
    suspend fun resolve(videoId: String, maxKbps: Int): ResolvedDownload

    /** An Opus stream in WebM under [maxKbps], or null when none is offered. */
    suspend fun resolveOpus(videoId: String, maxKbps: Int): ResolvedDownload? = null

    companion object {
        /** YouTube Music's own, through the stream resolver's download path ([StreamResolver.resolveForDownload]). */
        val YouTube: DownloadResolver = object : DownloadResolver {
            override suspend fun resolve(videoId: String, maxKbps: Int): ResolvedDownload = resolveWith(videoId, maxKbps, requireM4a = true)

            override suspend fun resolveOpus(videoId: String, maxKbps: Int): ResolvedDownload? =
                resolveWith(videoId, maxKbps, requireM4a = false).takeIf { it.mime.contains("webm") }
        }

        private suspend fun resolveWith(videoId: String, maxKbps: Int, requireM4a: Boolean): ResolvedDownload =
            try {
                val stream = StreamResolver.resolveForDownload(videoId, maxKbps, requireM4a)
                ResolvedDownload(stream.url, stream.downloadMimeType, stream.kbps)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UnplayableException) {
                throw DownloadUnavailableException(e.reason, e)
            } catch (e: IllegalStateException) {
                // The resolver words its two failures apart: none offered at all, or none reachable just now.
                val message = e.message.orEmpty()
                if (message.startsWith("No downloadable")) throw DownloadUnavailableException(message, e)
                throw IOException(message, e)
            }
    }
}

/** A song held whole in the song cache: a download can be made of it without spending data. */
interface CachedCopy {
    /** All of the song's bytes. */
    val length: Long

    /** Writes every byte to [out], from the first. IO thread. */
    fun writeTo(out: OutputStream)
}

/** The song cache as the downloads read it: [videoId]'s copy when all of it is on the phone, else null. IO thread. */
fun interface SongCacheCopies {
    fun completeCopyOf(videoId: String): CachedCopy?

    /**
     * Whether the song cache holds all of [videoId] now: an in-memory read, any thread. A download of such a song needs no network
     * (it is made from that copy), so nothing that holds a download for the network holds it.
     */
    fun isWhole(videoId: String): Boolean = false

    companion object {
        val None = SongCacheCopies { null }

        /** [copy] for the copies, [whole] for the cheap check. */
        fun of(whole: (String) -> Boolean, copy: (String) -> CachedCopy?): SongCacheCopies = object : SongCacheCopies {
            override fun completeCopyOf(videoId: String): CachedCopy? = copy(videoId)
            override fun isWhole(videoId: String): Boolean = whole(videoId)
        }
    }
}

/**
 * Android's confirm for deleting files this install does not own ([intentSender], launched by the page; null only in tests), and the
 * files it covers.
 */
class DeleteConsent(val uris: List<String>, val intentSender: IntentSender?)

/** A file put in its place. */
data class Committed(val uri: String, val path: String?, val sizeBytes: Long)

/** Where finished downloads go, and the space around them. IO thread for every call. */
interface DownloadDestination {
    /** Free bytes where a download to [location] goes. */
    fun freeBytes(location: DownloadStore.Location): Long

    /** Free and total bytes of that volume. */
    fun space(location: DownloadStore.Location): Pair<Long, Long>

    /** Free bytes where partials are written (the app's own folder). */
    fun partialFreeBytes(): Long

    /** Moves the finished [partial] of [song] to its place at [location]. */
    fun commit(partial: File, song: Song, extension: String, mime: String, location: DownloadStore.Location): Committed

    fun exists(uri: String): Boolean

    fun delete(uri: String): Boolean

    /** Removes what a kill mid-copy left behind (this app's own rows still pending after [olderThanMs]). Returns how many. */
    fun reclaimStale(nowMs: Long, olderThanMs: Long): Int = 0

    /**
     * Android's confirm for deleting [uris], files in Music another install of the app made (a reinstall: the files are not this
     * install's any more). One confirm for them all; null when this phone has none (before Android 11), and they are only forgotten.
     */
    fun deleteRequest(uris: List<String>): DeleteConsent? = null

    /** Where the file at [uri] is: the app's own folder, or Music. */
    fun locationOf(uri: String): DownloadStore.Location = DownloadStore.Location.MUSIC

    /** Whether files can be put at [location] now. */
    fun canWriteTo(location: DownloadStore.Location): Boolean = true

    /** Copies the file at [uri] to [to] (a move to the other location); false when it could not be read. */
    fun copyOut(uri: String, to: File): Boolean = false

    /** Writes [from] over the file at [uri] in place (its row and name kept); false when it could not be. IO thread. */
    fun writeBack(uri: String, from: File): Boolean = false

    /** Up to [max] bytes from the start of the file at [uri]; null when it cannot be read. IO thread. */
    fun head(uri: String, max: Int): ByteArray? = null

    /** The length of the file at [uri] now; null when it cannot be read. IO thread. */
    fun lengthOf(uri: String): Long? = null

    /** The phone's own: [DownloadStore] over the media store and the app's folder. */
    class Phone(private val context: Context) : DownloadDestination {
        override fun freeBytes(location: DownloadStore.Location): Long =
            DownloadStore.spaceOf(DownloadStore.freeSpacePath(context, location)).first

        override fun space(location: DownloadStore.Location): Pair<Long, Long> =
            DownloadStore.spaceOf(DownloadStore.freeSpacePath(context, location))

        override fun partialFreeBytes(): Long = DownloadStore.spaceOf(context.filesDir.path).first

        override fun commit(partial: File, song: Song, extension: String, mime: String, location: DownloadStore.Location): Committed {
            val size = partial.length()
            val pending = DownloadStore.reserveAndBegin(context, DownloadStore.fileNameFor(song, extension), mime, location)
            val uri = pending.commitFrom(partial)
            return Committed(uri.toString(), DownloadStore.pathOf(context, uri), size)
        }

        override fun exists(uri: String): Boolean = DownloadStore.exists(context, Uri.parse(uri))

        override fun delete(uri: String): Boolean = DownloadStore.delete(context, Uri.parse(uri))

        override fun reclaimStale(nowMs: Long, olderThanMs: Long): Int = DownloadStore.reclaimStalePending(context, nowMs, olderThanMs)

        override fun deleteRequest(uris: List<String>): DeleteConsent? = DownloadStore.deleteRequest(context, uris)

        override fun locationOf(uri: String): DownloadStore.Location = DownloadStore.locationOf(context, Uri.parse(uri))

        override fun canWriteTo(location: DownloadStore.Location): Boolean = DownloadStore.canWriteTo(context, location)

        override fun copyOut(uri: String, to: File): Boolean = DownloadStore.copyOut(context, Uri.parse(uri), to)

        override fun writeBack(uri: String, from: File): Boolean = DownloadStore.writeBack(context, Uri.parse(uri), from)

        override fun head(uri: String, max: Int): ByteArray? = DownloadStore.head(context, Uri.parse(uri), max)

        override fun lengthOf(uri: String): Long? = DownloadStore.lengthOf(context, Uri.parse(uri))
    }
}
