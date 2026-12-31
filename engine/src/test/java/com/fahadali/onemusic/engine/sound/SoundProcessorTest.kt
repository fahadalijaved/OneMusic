package com.fahadali.onemusic.engine.sound

import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class SoundProcessorTest {

    private val rate = 48_000

    private fun processor(sound: SoundSettings = SoundSettings()) = SoundProcessor().apply {
        settings = sound
        configure(AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        flush(StreamMetadata.DEFAULT)
    }

    /** [seconds] of a tone at [hz], [left] and [right] of full scale. */
    private fun tone(hz: Double, seconds: Double = 1.0, left: Double = 0.1, right: Double = 0.1): ShortArray {
        val frames = (rate * seconds).toInt()
        return ShortArray(frames * 2) { i ->
            val v = sin(2 * PI * hz * (i / 2) / rate)
            (v * (if (i % 2 == 0) left else right) * 32_767).toInt().toShort()
        }
    }

    private fun SoundProcessor.run(input: ShortArray): ShortArray {
        val out = ArrayList<Short>(input.size)
        var at = 0
        while (at < input.size) {
            val n = minOf(2_048, input.size - at)
            val buffer = ByteBuffer.allocateDirect(n * 2).order(ByteOrder.nativeOrder())
            repeat(n) { buffer.putShort(input[at + it]) }
            buffer.flip()
            queueInput(buffer)
            assertEquals("all taken", 0, buffer.remaining())
            val o = getOutput().order(ByteOrder.nativeOrder())
            while (o.hasRemaining()) out += o.short
            at += n
        }
        return out.toShortArray()
    }

    /** The level of one channel over the second half, against the same stretch of [of], in dB. */
    private fun ShortArray.gainOver(of: ShortArray, channel: Int = 0): Double {
        fun level(a: ShortArray): Double {
            var sum = 0.0
            var n = 0
            var i = a.size / 4 * 2 + channel
            while (i < a.size) {
                sum += a[i].toDouble() * a[i]
                n++
                i += 2
            }
            return sqrt(sum / n)
        }
        return 20 * log10(level(this).coerceAtLeast(0.01) / level(of))
    }

    @Test
    fun withNothingSetTheSoundIsUntouched() {
        val input = tone(440.0, left = 0.9, right = 0.3)
        assertArrayEquals(input, processor().run(input))
        assertArrayEquals("off, whatever the bands", input, processor(SoundSettings(on = false, bands = SoundPreset.ROCK.bands, bass = 10)).run(input))
    }

    @Test
    fun autoMixMeasuresOnlyTheLatestAudioAndDoesNotChangeIt() {
        val meter = MixLevel()
        val player = processor().apply { mixLevel = meter }
        val input = tone(440.0, left = 0.5, right = -0.5)
        assertArrayEquals(input, player.run(input))
        assertEquals(-9.03, meter.db, 0.1)
        player.run(ShortArray(rate / 5))
        assertTrue("a single quiet beat is smoothed out", meter.db > -11.0)
        player.run(ShortArray(rate * 2))
        assertTrue("a silent tail replaces the earlier level", meter.db < -90.0)
        player.nextSong()
        assertTrue(meter.db.isNaN())
        player.run(tone(440.0, seconds = 0.1))
        assertEquals(-23.01, meter.db, 0.1)
        player.flush(StreamMetadata.DEFAULT)
        assertTrue(meter.db.isNaN())
    }

    @Test
    fun aBandLiftsItsOwnToneAndLeavesFarOnesAlone() {
        val bands = List(Bands.COUNT) { if (Bands.HZ[it] == 1_000) 6f else 0f }
        val sound = SoundSettings(on = true, bands = bands)
        // Room for the lift is taken off everything: three quarters of 6 dB.
        val at = tone(1_000.0).let { processor(sound).run(it).gainOver(it) }
        val far = tone(62.0).let { processor(sound).run(it).gainOver(it) }
        assertEquals(6 - 4.5, at, 0.3)
        assertEquals(-4.5, far, 0.3)
    }

    @Test
    fun theDrawnCurveIsTheOneHeard() {
        val drawn = SoundCurve.gainsDb(SoundPreset.BASS.bands, 0f, 0f, doubleArrayOf(62.0, 4_000.0))
        val sound = SoundSettings(on = true, bands = SoundPreset.BASS.bands)
        val low = tone(62.0).let { processor(sound).run(it).gainOver(it) }
        val high = tone(4_000.0).let { processor(sound).run(it).gainOver(it) }
        assertEquals((drawn[0] - drawn[1]).toDouble(), low - high, 0.3)
    }

    @Test
    fun aLoudLiftNeverWraps() {
        val input = tone(62.0, left = 0.98, right = 0.98)
        val out = processor(SoundSettings(on = true, bands = List(Bands.COUNT) { 10f }, bass = 10)).run(input)
        for (i in 2 until out.size) assertTrue("jump at $i", abs(out[i] - out[i - 2]) < 6_000)
    }

    @Test
    fun singingAlongTakesTheMiddleDownAndKeepsTheSides() {
        val sound = SoundSettings(quietVoice = SoundSettings.STEPS)
        val voice = tone(800.0)
        val side = tone(800.0, left = 0.1, right = -0.1)
        assertTrue(processor(sound).run(voice).gainOver(voice) < -12)
        assertEquals(0.0, processor(sound).run(side).gainOver(side), 0.2)
        val bass = tone(50.0)
        assertTrue("the bass stays", processor(sound).run(bass).gainOver(bass) > -3)
    }

    @Test
    fun evenVolumeUsesTheSongsGainAndTheNextSongsAtTheSeam() {
        val p = processor(SoundSettings(evenVolume = true)).apply {
            songGainDb = -6f
            upcomingGainDb = 3f
        }
        val input = tone(1_000.0)
        assertEquals(-6.0, p.run(input).gainOver(input), 0.2)
        p.nextSong()
        assertEquals(3.0, p.run(input).gainOver(input), 0.2)
    }

    @Test
    fun aSettingMovedWhilePlayingArrivesWithoutAStep() {
        val p = processor()
        val input = tone(100.0, seconds = 0.5)
        p.run(input)
        p.settings = SoundSettings(on = true, bass = 10)
        val out = p.run(input)
        for (i in 2 until out.size) assertTrue("click at ${i / 2}", abs(out[i] - out[i - 2]) < 400)
    }

    @Test
    fun aToneAtMinusTwentyIsMeasuredAsBs1770Says() {
        // A 997 Hz sine at -20 dBFS in both channels reads -20 LUFS.
        val meter = LoudnessMeter().apply { format(rate, 2) }
        val level = 0.1
        repeat(rate * 60) { i ->
            val v = level * sin(2 * PI * 997 * i / rate)
            meter.add(v, v)
        }
        assertEquals(-20.0, meter.measured()!!, 0.6)
    }

    @Test
    fun aSongIsMeasuredOnlyWhenEnoughOfItWasHeard() {
        val p = processor(SoundSettings(evenVolume = true))
        p.run(tone(500.0, seconds = 5.0))
        p.nextSong()
        p.run(tone(500.0, seconds = 50.0))
        assertNull(p.takeMeasured())
        p.nextSong()
        p.run(tone(500.0, seconds = 1.0))
        assertNotNull(p.takeMeasured())
        assertNull("told once", p.takeMeasured())
    }

    @Test
    fun oneSongRunningIntoTheNextKeepsTheSoundGoing() {
        val sound = SoundSettings(on = true, bass = 10)
        val input = tone(80.0, seconds = 1.0)
        val whole = processor(sound).run(input)
        val half = input.size / 2
        val p = processor(sound)
        val first = p.run(input.copyOfRange(0, half))
        // What the player does at every change of song, with no jump in the sound.
        p.flush(StreamMetadata.DEFAULT)
        assertArrayEquals(whole, first + p.run(input.copyOfRange(half, input.size)))
    }

    @Test
    fun aSeekInsideASongIsNotTheNextSong() {
        val p = processor(SoundSettings(evenVolume = true)).apply {
            songGainDb = -6f
            upcomingGainDb = 3f
        }
        val sink = SongAwareSink(java.lang.reflect.Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, m, _ ->
            if (m.returnType == Boolean::class.javaPrimitiveType) true else null
        } as AudioSink, p)
        val sound = ByteBuffer.allocateDirect(4)
        sink.setOutputStreamOffsetUs(1_000)
        sink.handleBuffer(sound, 0, 1)
        assertEquals("the first song", -6f, p.songGainDb)
        sink.flush()
        repeat(3) {
            sink.setOutputStreamOffsetUs(1_000)
            sink.handleDiscontinuity()
        }
        assertEquals("the pieces skipped on the way", -6f, p.songGainDb)
        sink.handleBuffer(sound, 0, 1)
        sink.handleDiscontinuity()
        assertEquals("a packet that could not be read", -6f, p.songGainDb)
        sink.setOutputStreamOffsetUs(2_000)
        assertEquals("the next song", 3f, p.songGainDb)
    }

    @Test
    fun aSongLeftNearItsEndIsStillHeard() {
        val p = processor(SoundSettings(evenVolume = true))
        p.run(tone(500.0, seconds = 60.0))
        val heard = p.leaveSong()!!
        assertTrue("${heard.seconds} s", heard.seconds in 50..60)
        p.run(tone(500.0, seconds = 1.0))
        assertNull("the next one has only begun", p.leaveSong())
    }
}
