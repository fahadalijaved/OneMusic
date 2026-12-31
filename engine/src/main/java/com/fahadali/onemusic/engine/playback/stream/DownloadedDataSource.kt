package com.fahadali.onemusic.engine.playback.stream

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.fahadali.onemusic.engine.download.DownloadedFile
import com.fahadali.onemusic.engine.download.DownloadedFiles
import java.io.File
import java.io.IOException

/**
 * The first stop of a YouTube Music song's read: when the song is downloaded, its file is read instead of the song cache or the
 * network. The queue item keeps its `onemusic-src://` address (so likes, history, radio and the Song / Video switch still know it as
 * the online song); the choice is made here, per open.
 *
 * The file's own path is read when it can be (an m4a or Ogg file: seeking back through a `content://` address is unreliable), its
 * content address otherwise. A file that will not open (deleted from a file manager, the card taken out) is reported
 * ([DownloadedFiles.markMissing]) and the read goes on down the chain as if it had never been downloaded: it streams.
 *
 * [open] runs on the loader thread; the lookup is a map read.
 */
@OptIn(UnstableApi::class)
class DownloadedDataSource(
    private val files: DownloadedFiles,
    private val local: DataSource,
    private val next: DataSource,
) : DataSource {

    private var active: DataSource = next

    override fun addTransferListener(transferListener: TransferListener) {
        // The file's reads are not network traffic: only the chain below counts them.
        next.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val videoId = YouTubeUris.videoIdOf(dataSpec.uri)
        val file = videoId?.let(files::fileFor)
        if (videoId != null && file != null) {
            try {
                active = local
                return local.open(dataSpec.buildUpon().setUri(addressOf(file)).setKey(videoId).build())
            } catch (e: IOException) {
                runCatching { local.close() }
                files.markMissing(videoId)
            }
        }
        active = next
        return next.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)

    override fun getUri(): Uri? = active.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders

    override fun close() = active.close()

    /** Puts [DownloadedDataSource] in front of [next]'s sources. */
    class Factory(
        private val context: Context,
        private val files: DownloadedFiles,
        private val next: DataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            DownloadedDataSource(files, DefaultDataSource.Factory(context).createDataSource(), next.createDataSource())
    }

    companion object {
        /** Where [file] is read from: its path for m4a and Ogg when it is readable, its stored address otherwise. */
        fun addressOf(file: DownloadedFile): Uri {
            val path = file.path
            val seekable = file.mime == "audio/mp4" || file.mime == "audio/ogg" || file.mime == "audio/opus"
            if (path != null && seekable && File(path).canRead()) return Uri.fromFile(File(path))
            return Uri.parse(file.uri)
        }
    }
}
