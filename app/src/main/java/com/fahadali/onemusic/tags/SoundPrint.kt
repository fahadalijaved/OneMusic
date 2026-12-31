package com.fahadali.onemusic.tags

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32

/** What a song file sounds like, as a number: every piece of its sound, in order, whatever its tags say. */
object SoundPrint {

    private const val MIN_BUFFER = 1 shl 20

    /** The print of [file]'s sound; null for a file Android can't take apart (DSD). */
    fun of(file: File): String? = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val sound = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(sound)
            val largest = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            extractor.selectTrack(sound)
            val piece = ByteBuffer.allocateDirect(maxOf(largest, MIN_BUFFER))
            val sum = CRC32()
            var pieces = 0L
            while (true) {
                piece.clear()
                val size = extractor.readSampleData(piece, 0)
                if (size < 0) break
                piece.position(0)
                piece.limit(size)
                sum.update(piece)
                pieces++
                if (!extractor.advance()) break
            }
            "$pieces:${sum.value}"
        } finally {
            extractor.release()
        }
    }.onFailure { Log.w("SoundPrint", "couldn't take the song apart: ${it.message}") }.getOrNull()
}
