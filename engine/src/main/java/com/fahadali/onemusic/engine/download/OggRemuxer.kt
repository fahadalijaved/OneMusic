package com.fahadali.onemusic.engine.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import androidx.annotation.RequiresApi
import com.fahadali.onemusic.engine.net.TrackLog
import java.io.File
import java.nio.ByteBuffer

/**
 * Moves the Opus audio of a WebM file into an Ogg file, packet for packet (no decoding, no loss): Android keeps no WebM under Music,
 * and other players expect Opus in Ogg. Used for High quality downloads and for songs made from their song-cache copy, which are
 * mostly Opus in WebM.
 *
 * An interface so the download tests run without Android's muxer; [Platform] is the phone's own (API 29 and later).
 */
interface OggRemuxer {
    /** Whether this phone can write Ogg at all. */
    val available: Boolean

    /** Writes [webm]'s Opus track to [ogg]. False (and [ogg] deleted) when it could not; never throws. IO thread. */
    fun remux(webm: File, ogg: File): Boolean

    /** None: High quality and Opus copies from the song cache fall back to AAC. */
    object None : OggRemuxer {
        override val available: Boolean = false
        override fun remux(webm: File, ogg: File): Boolean = false
    }

    /** MediaExtractor into MediaMuxer's Ogg output (API 29+). */
    object Platform : OggRemuxer {
        override val available: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        override fun remux(webm: File, ogg: File): Boolean {
            if (!available) return false
            val done = runCatching { remuxNow(webm, ogg) }
                .onFailure { TrackLog.w(TAG, "could not move Opus into Ogg: ${it::class.simpleName}") }
                .getOrDefault(false)
            if (!done) ogg.delete()
            return done
        }

        @RequiresApi(Build.VERSION_CODES.Q)
        private fun remuxNow(webm: File, ogg: File): Boolean {
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            try {
                extractor.setDataSource(webm.path)
                val track = (0 until extractor.trackCount).firstOrNull { i ->
                    extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS
                } ?: return false
                val format = extractor.getTrackFormat(track)
                extractor.selectTrack(track)
                ogg.delete()
                val made = MediaMuxer(ogg.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
                muxer = made
                val out = made.addTrack(format)
                made.start()
                val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
                val buffer = ByteBuffer.allocate(size.coerceAtLeast(MIN_BUFFER))
                val info = MediaCodec.BufferInfo()
                var samples = 0
                while (true) {
                    val read = extractor.readSampleData(buffer, 0)
                    if (read < 0) break
                    info.offset = 0
                    info.size = read
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    made.writeSampleData(out, buffer, info)
                    samples++
                    extractor.advance()
                }
                made.stop()
                return samples > 0 && ogg.length() > 0
            } finally {
                runCatching { muxer?.release() }
                extractor.release()
            }
        }

        private const val TAG = "OM/Download"
        private const val MIN_BUFFER = 64 * 1024
    }
}
