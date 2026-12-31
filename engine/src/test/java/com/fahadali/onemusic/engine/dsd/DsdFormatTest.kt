package com.fahadali.onemusic.engine.dsd

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** DSD files' headers, where in the file a moment of the song is, and the filter that makes ordinary sound of it. */
class DsdFormatTest {

    private fun dsfHeader(rate: Int, channels: Int, samples: Long, bits: Int = 1) = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(1).putInt(0).putInt(channels).putInt(channels).putInt(rate).putInt(bits).putLong(samples).putInt(4096).putInt(0).array()

    @Test
    fun aDsfHeaderSaysHowLongTheSongIs() {
        val samples = 2_822_400L * 10
        val blocks = (samples / 8 + 4095) / 4096
        val format = DsdHeaders.dsf(dsfHeader(2_822_400, 2, samples), 92, blocks * 4096 * 2)
        assertEquals(10_000_000L, format.durationUs)
        assertEquals("dsd64", format.codec)
        assertTrue(format.leastSignificantBitFirst)
        assertEquals(16, format.decimation)
        assertThrows(IllegalArgumentException::class.java) { DsdHeaders.dsf(dsfHeader(2_822_400, 6, samples), 92, blocks * 4096 * 6) }
        assertThrows("cut short", IllegalArgumentException::class.java) { DsdHeaders.dsf(dsfHeader(2_822_400, 2, samples), 92, 4096) }
    }

    @Test
    fun aCodecNameGivesItsRate() {
        assertEquals(2_822_400, DsdFormat.rateOf("dsd64"))
        assertEquals(11_289_600, DsdFormat.rateOf("dsd256"))
        for (other in listOf(null, "", "dsd", "dsd63", "mp4a.40.2")) assertNull(DsdFormat.rateOf(other))
    }

    @Test
    fun seekingStartsEarlyEnoughForTheFilterAndOnAWholeBlock() {
        val samples = 2_822_400L * 100
        val dsf = DsdFormat(DsdContainer.DSF, 2_822_400, 2, samples, 92, (samples / 8 + 4095) / 4096 * 4096 * 2, true)
        val frame = dsf.seekFrame(50_000_000)
        assertEquals(50L * 176_400, frame)
        val byte = dsf.prerollByte(frame)
        assertEquals(0L, byte % 4096)
        assertTrue(byte * 8 <= frame * dsf.decimation - dsf.filterTaps / 2)
        assertEquals("both channels' blocks", 92 + byte * 2, dsf.position(byte))
        assertEquals("past the end", dsf.pcmFrames, dsf.seekFrame(200_000_000))
        val dff = DsdFormat(DsdContainer.DFF, 2_822_400, 2, samples, 100, samples / 8 * 2)
        assertEquals(100 + 14L, dff.position(7))
    }

    @Test
    fun theContainersOwnOrderOfBytesAndBitsIsUndone() {
        val dff = DsdRawSource(DsdFormat(DsdContainer.DFF, 2_822_400, 2, 32, 0, 8))
        val block = dff.consume(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), dff.readSize)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), block.bytes.copyOf(block.size))
        assertTrue(dff.ended)
        val dsf = DsdRawSource(DsdFormat(DsdContainer.DSF, 2_822_400, 2, 16, 0, 8192, leastSignificantBitFirst = true))
        val file = ByteArray(8192).also { it[0] = 1; it[1] = 2; it[4096] = 0x80.toByte(); it[4097] = 0x40 }
        val turned = dsf.consume(file, dsf.readSize)
        assertArrayEquals("left, right, left, right, first bit on top", byteArrayOf(0x80.toByte(), 1, 0x40, 2), turned.bytes.copyOf(turned.size))
    }

    @Test
    fun theFilterKeepsWhatCanBeHeardAndDropsTheHissAbove() {
        val format = DsdFormat(DsdContainer.DFF, 2_822_400, 1, 2_822_400, 0, 352_800)
        val taps = DsdFilter.coefficients(format)
        fun gain(hz: Double): Double = abs(taps.indices.sumOf { taps[it] * cos(2 * PI * hz / 2_822_400 * (it - (taps.size - 1) / 2.0)) })
        assertEquals(1.0, gain(0.0), 1e-9)
        assertEquals("20 kHz as it is", 1.0, gain(20_000.0), 0.01)
        assertTrue("what would fold back into the music: ${gain(150_000.0)}", gain(150_000.0) < 1e-3)
    }

    @Test
    fun aDstFramesChecksumIsTheFormatsOwn() {
        assertEquals(0, DstFrameCrc.calculate(ByteArray(8)))
// One bit, pushed out of the top once: the polynomial itself.
        assertEquals(0x80000011.toInt(), DstFrameCrc.calculate(byteArrayOf(1)))
        assertEquals("zeros in front change nothing", 0x80000011.toInt(), DstFrameCrc.calculate(byteArrayOf(0, 0, 0, 1)))
    }
}
