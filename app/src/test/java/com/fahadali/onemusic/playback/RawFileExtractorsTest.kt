package com.fahadali.onemusic.playback

import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.stream.RawFileExtractors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Files of nothing but Dolby sound: how long they are, and that a jump in them lands where it was meant to. */
@RunWith(AndroidJUnit4::class)
class RawFileExtractorsTest {

    /** An E-AC-3 frame of six blocks (32 ms at 48 kHz) and no sound; [type] 1 has more channels for the frame before it. */
    private fun frame(size: Int = 768, type: Int = 0) = ByteArray(size).also {
        val words = size / 2 - 1
        it[0] = 0x0B
        it[1] = 0x77
        it[2] = (type shl 6 or (words shr 8)).toByte()
        it[3] = words.toByte()
        it[4] = (0 shl 6 or (3 shl 4) or (2 shl 1)).toByte()
        it[5] = (16 shl 3).toByte()
    }

    private fun file(times: Int, vararg frames: ByteArray): ByteArray {
        val one = frames.reduce(ByteArray::plus)
        return ByteArray(one.size * times) { one[it % one.size] }
    }

    private class Heard : ExtractorOutput, TrackOutput {
        var places: SeekMap? = null
        var format: Format? = null
        val times = mutableListOf<Long>()
        override fun track(id: Int, type: Int) = this
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) { places = seekMap }
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int) = input.read(ByteArray(length), 0, length)
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) = data.skipBytes(length)
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) { times += timeUs }
    }

    private fun input(file: ByteArray, from: Int = 0, length: Long = file.size.toLong()): DefaultExtractorInput {
        var at = from
        return DefaultExtractorInput(
            { buffer, offset, wanted ->
                if (at >= file.size) C.RESULT_END_OF_INPUT
                else minOf(wanted, file.size - at).also { file.copyInto(buffer, offset, at, at + it); at += it }
            },
            from.toLong(), length,
        )
    }

    private fun Extractor.readAll(input: DefaultExtractorInput) {
        val place = PositionHolder()
        while (read(input, place) != Extractor.RESULT_END_OF_INPUT) Unit
    }

    private fun opened(file: ByteArray, length: Long = file.size.toLong()): Pair<Extractor, Heard> {
        val extractor = RawFileExtractors().createExtractors().first { it.sniff(input(file)) }
        val heard = Heard()
        extractor.init(heard)
        extractor.readAll(input(file, length = length))
        return extractor to heard
    }

    @Test
    fun aDolbyFileHasALengthAndAJumpLandsWhereItWasMeantTo() {
        val file = file(1000, frame())
        val (extractor, heard) = opened(file)
        assertEquals(MimeTypes.AUDIO_E_AC3, heard.format!!.sampleMimeType)
        val places = heard.places!!
        assertTrue(places.isSeekable)
        assertEquals(32_000_000L, places.durationUs)
        assertEquals(listOf(0L, 32_000L, 64_000L), heard.times.take(3))

        val point = places.getSeekPoints(20_010_000).first
        assertEquals("a whole frame", 0L, point.position % 768)
        assertEquals(20_000_000L, point.timeUs)
        heard.times.clear()
        extractor.seek(point.position, 20_010_000)
        extractor.readAll(input(file, point.position.toInt()))
        assertEquals("the time of the place, not 0 and not the time asked for", listOf(20_000_000L, 20_032_000L), heard.times.take(2))

        heard.times.clear()
        extractor.seek(0, 0)
        extractor.readAll(input(file))
        assertEquals("back at the start", 0L, heard.times.first())
    }

    @Test
    fun aJumpBackInTheMiddleOfAFrameHasTheRightTimeFromTheStart() {
        val file = file(1000, frame())
        val extractor = RawFileExtractors().createExtractors().first { it.sniff(input(file)) }
        val heard = Heard()
        extractor.init(heard)
        val started = input(file)
        // 2786 bytes at a time: three frames and a part of the fourth.
        repeat(20) { extractor.read(started, PositionHolder()) }
        assertTrue(heard.times.last() > 1_000_000L)
        heard.times.clear()
        extractor.seek(0, 0)
        extractor.readAll(input(file))
        assertEquals(listOf(0L, 32_000L, 64_000L), heard.times.take(3))
    }

    @Test
    fun aShortFileCutOffInItsLastFrameStillPlays() {
        for (stray in listOf(1, 100, 400)) {
            val (_, heard) = opened(file(20, frame()) + frame().copyOf(stray))
            assertEquals("$stray bytes more", 20, heard.times.size)
            assertEquals(640_000.0, heard.places!!.durationUs.toDouble(), 20_000.0)
        }
    }

    @Test
    fun framesWithMoreChannelsTakeNoTimeOfTheirOwn() {
        val (_, heard) = opened(file(500, frame(), frame(size = 512, type = 1)))
        assertEquals(16_000_000L, heard.places!!.durationUs)
        assertEquals("both frames of a moment", 0L, heard.places!!.getSeekPoints(7_000_000).first.position % (768 + 512))
        assertEquals("the sound's own clock", listOf(0L, 0L, 32_000L, 32_000L), heard.times.take(4))
        assertEquals(15_968_000L, heard.times.last())
    }

    @Test
    fun aTagAheadOfTheSoundIsNotSound() {
        val tag = "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 2, 0) + ByteArray(256)
        val (_, heard) = opened(tag + file(1000, frame()))
        assertEquals(32_000_000L, heard.places!!.durationUs)
        assertEquals(tag.size.toLong(), heard.places!!.getSeekPoints(0).first.position)
    }

    @Test
    fun withoutALengthItStillPlays() {
        val (_, heard) = opened(file(20, frame()), length = C.LENGTH_UNSET.toLong())
        assertFalse(heard.places!!.isSeekable)
        assertEquals(20, heard.times.size)
    }

    @Test
    fun anAacFileCanBeSeekedToo() {
        // 1024 samples at 44.1 kHz, two channels, in 200 bytes.
        val frame = ByteArray(200).also { byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 0x19, 0x1F, 0xFC.toByte()).copyInto(it) }
        val (_, heard) = opened(file(2000, frame))
        assertTrue(heard.places!!.isSeekable)
        assertEquals(2000 * 1024 / 44_100.0, heard.places!!.durationUs / 1e6, 0.1)
    }
}
