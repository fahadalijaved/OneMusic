package com.fahadali.onemusic.engine.playback.stream

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.ParsableBitArray
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Ac3Util
import androidx.media3.extractor.ConstantBitrateSeekMap
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.ts.Ac3Extractor
import java.io.EOFException

/**
 * The stock extractors, able to seek in files that are nothing but sound: AAC, AMR and MP3 without an index by their bitrate (Media3
 * can, but has it off), and AC-3 and E-AC-3, which Media3 plays from the start only, by [SeekableAc3Extractor].
 */
@OptIn(UnstableApi::class)
class RawFileExtractors : ExtractorsFactory {
    private val stock = DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)

    override fun createExtractors(): Array<Extractor> = stock.createExtractors().seekable()

    override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        stock.createExtractors(uri, responseHeaders).seekable()

    private fun Array<Extractor>.seekable(): Array<Extractor> = Array(size) { i -> get(i).let { if (it is Ac3Extractor) SeekableAc3Extractor(it) else it } }
}

/**
 * Raw AC-3 and E-AC-3 files with a length and a way to seek. They have a constant bitrate and no index: the first frames tell how many
 * bytes a moment takes, and the rest follows. The time is counted here too: [Ac3Extractor] starts at 0 after a seek as well, and takes
 * the frames with a moment's further channels (7.1) for moments of their own.
 */
@OptIn(UnstableApi::class)
internal class SeekableAc3Extractor(inner: Extractor = Ac3Extractor()) : ForwardingExtractor(inner) {
    private lateinit var output: ExtractorOutput
    private var places: SeekMap? = null
    private var sound: Timed? = null

    /** Where reading began, and the sound since: all before this moment, and this moment's own. */
    private var startUs = 0L
    private var samplesBefore = 0L
    private var samplesNow = 0

    override fun init(output: ExtractorOutput) {
        this.output = output
        super.init(object : ForwardingExtractorOutput(output) {
            override fun track(id: Int, type: Int): TrackOutput = Timed(super.track(id, type)).also { sound = it }

            /** Not its word, that there is no seeking: [read] says it once the first frames are measured. */
            override fun seekMap(seekMap: SeekMap) = Unit
        })
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (places == null) places = (measure(input) ?: SeekMap.Unseekable(C.TIME_UNSET)).also(output::seekMap)
        return super.read(input, seekPosition)
    }

    override fun seek(position: Long, timeUs: Long) {
        super.seek(position, timeUs)
        startUs = (places as? ConstantBitrateSeekMap)?.getTimeUsAtPosition(position) ?: 0L
        samplesBefore = 0L
        samplesNow = 0
        // What was being read is let go in the middle of a frame.
        sound?.starts = true
    }

    /** Where each moment is, by the frames of the first [MEASURED] bytes; null when they can't tell. */
    private fun measure(input: ExtractorInput): SeekMap? {
        if (input.length == C.LENGTH_UNSET.toLong()) return null
        val header = ByteArray(HEADER)
        val first = input.position + skipTags(input, header)
        var bytes = 0
        var samples = 0L
        var rate = 0
        var moment = 0
        // Up to the last moment that is there with all its frames.
        var wholeBytes = 0
        var wholeSamples = 0L
        while (bytes < MEASURED) {
            if (!input.peekAt((first - input.position).toInt() + bytes, header, HEADER)) break
            if (header[0] != SYNC_1 || header[1] != SYNC_2) break
            val frame = frameAt(header) ?: break
            if (!frame.adds(header)) {
                if (samples == 0L) rate = frame.sampleRate
                if (moment == 0) moment = bytes
                wholeBytes = bytes
                wholeSamples = samples
                samples += frame.sampleCount
            }
            bytes += frame.frameSize
        }
        input.resetPeekPosition()
        if (wholeSamples == 0L || rate <= 0) return null
        return ConstantBitrateSeekMap(input.length, first, (wholeBytes * 8L * rate / wholeSamples).toInt(), moment)
    }

    private fun frameAt(header: ByteArray): Ac3Util.SyncFrameInfo? =
        runCatching { Ac3Util.parseAc3SyncframeInfo(ParsableBitArray(header)) }.getOrNull()?.takeIf { it.frameSize > 0 && it.sampleRate > 0 }

    /** Whether the frame has more channels for the moment of the one before it. */
    private fun Ac3Util.SyncFrameInfo.adds(header: ByteArray): Boolean =
        streamType == Ac3Util.SyncFrameInfo.STREAM_TYPE_TYPE1 ||
            streamType != Ac3Util.SyncFrameInfo.STREAM_TYPE_UNDEFINED && header[2].toInt() shr 3 and 7 != 0

    /** How many bytes of ID3 tags are ahead of the sound. */
    private fun skipTags(input: ExtractorInput, header: ByteArray): Int {
        var size = 0
        while (true) {
            if (!input.peekAt(size, header, ID3_HEADER)) return size
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return size
            size += ID3_HEADER + (6..9).fold(0) { all, i -> all shl 7 or (header[i].toInt() and 0x7F) }
        }
    }

    /** The [length] bytes that are [ahead]; false: the file ends before, or within them. */
    private fun ExtractorInput.peekAt(ahead: Int, into: ByteArray, length: Int): Boolean {
        resetPeekPosition()
        return try {
            advancePeekPosition(ahead, true) && peekFully(into, 0, length, true)
        } catch (_: EOFException) {
            false
        }
    }

    private inner class Timed(track: TrackOutput) : ForwardingTrackOutput(track) {
        private val header = ByteArray(HEADER)
        var starts = true
        private var timeUs = 0L

        override fun sampleData(data: ParsableByteArray, length: Int) {
            count(data, length)
            super.sampleData(data, length)
        }

        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
            count(data, length)
            super.sampleData(data, length, sampleDataPart)
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            starts = true
            super.sampleMetadata(this.timeUs, flags, size, offset, cryptoData)
        }

        /** A frame's first bytes are its header, whole. */
        private fun count(data: ParsableByteArray, length: Int) {
            if (!starts || length < HEADER) return
            starts = false
            data.data.copyInto(header, 0, data.position, data.position + HEADER)
            val frame = frameAt(header) ?: return
            if (!frame.adds(header)) {
                samplesBefore += samplesNow
                samplesNow = frame.sampleCount
            }
            timeUs = startUs + samplesBefore * C.MICROS_PER_SECOND / frame.sampleRate
        }
    }

    private companion object {
        /** About a second of the highest bitrates, many of the lowest. */
        const val MEASURED = 128 * 1024
        const val HEADER = 128
        const val ID3_HEADER = 10
        const val SYNC_1: Byte = 0x0B
        const val SYNC_2: Byte = 0x77
    }
}
