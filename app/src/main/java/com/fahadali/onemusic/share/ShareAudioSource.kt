package com.fahadali.onemusic.share

import com.fahadali.onemusic.engine.download.CachedCopy
import com.fahadali.onemusic.engine.model.Song
import java.io.File

/**
 * Where a share video's sound comes from: only what is already on the phone, never the network. In order: the song's download, else
 * its complete copy in the song cache (written out to [scratch], since the cache is not a file), else the song's own file when it is
 * one of the phone's; otherwise the video is silent and the share sheet says so.
 *
 * Every call reads the disk: IO thread only.
 */
class ShareAudioSource(
    /** The song's downloaded file (a media store address), when it has one. */
    private val downloaded: (videoId: String) -> String?,
    /** The song's whole stream from the song cache, when every byte is there; never asks the network. */
    private val songCache: (videoId: String) -> CachedCopy?,
    /** Where a song-cache copy is written for the export to read (cacheDir/share/audio.bin; the newest only). */
    private val scratch: File,
) {
    /** What the video's sound is read from. */
    sealed interface Choice {
        /** A file the export reads directly (a content or file address). */
        data class Uri(val uri: String, val from: From) : Choice

        /** No sound on the phone for this song. */
        data object Silent : Choice
    }

    enum class From { DOWNLOAD, SONG_CACHE, PHONE }

    /** The sound for [song]'s video. */
    fun choose(song: Song): Choice {
        val id = song.videoId
        runCatching { downloaded(id) }.getOrNull()?.let { return Choice.Uri(it, From.DOWNLOAD) }
        runCatching { songCache(id) }.getOrNull()?.let { copy ->
            if (write(copy)) return Choice.Uri(android.net.Uri.fromFile(scratch).toString(), From.SONG_CACHE)
        }
        song.localUri?.let { return Choice.Uri(it, From.PHONE) }
        return Choice.Silent
    }

    private fun write(copy: CachedCopy): Boolean = runCatching {
        scratch.parentFile?.mkdirs()
        val temp = File(scratch.parentFile, scratch.name + ".part")
        temp.outputStream().use { copy.writeTo(it) }
        check(temp.length() == copy.length) { "short copy" }
        if (!temp.renameTo(scratch)) {
            temp.copyTo(scratch, overwrite = true)
            temp.delete()
        }
        true
    }.getOrElse {
        scratch.delete()
        false
    }
}
