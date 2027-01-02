package com.fahadali.onemusic.engine.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.fahadali.onemusic.engine.sound.SoundProcessor
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The old sound comes to its end at every change of key or speed: if it never did, the player would hang there, silent. */
@OptIn(UnstableApi::class)
class SpeedAndKeyTest {

    private fun song(rate: Int, seed: Int): ByteBuffer {
        val random = Random(seed.toLong())
        val frames = rate / 2 + random.nextInt(rate / 2)
        val hz = 110 + random.nextInt(400)
        val pcm = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames) { i ->
            val x = (9_000 * sin(2 * PI * hz * i / rate) + 4_000 * sin(2 * PI * hz * 2.7 * i / rate) + random.nextInt(800)).toInt().toShort()
            pcm.putShort(x).putShort(x)
        }
        pcm.flip()
        return pcm
    }

    /** Whether the sound ends, with a few rounds for what is left. */
    private fun ends(rate: Int, speed: Float, key: Int, seed: Int): Boolean {
        val sonic = SonicAudioProcessor()
        val wanted = PlayerFactory.playbackParameters(speed, key)
        sonic.setSpeed(wanted.speed)
        sonic.setPitch(wanted.pitch)
        val last = EndsOnce(sonic)
        val chain = AudioProcessingPipeline(ImmutableList.of(SoundProcessor(), last))
        chain.configure(AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        // The same one again after it ended: a key change goes on with it.
        repeat(2) { round ->
            chain.flush()
            val pcm = song(rate, seed + round)
            var out = 0
            while (pcm.hasRemaining()) {
                chain.queueInput(pcm)
                while (true) out += chain.output.takeIf { it.hasRemaining() }?.let { b -> b.remaining().also { b.position(b.limit()) } } ?: break
            }
            assertTrue("sound came out", out > rate)
            chain.queueEndOfStream()
            var left = 1_000
            while (!chain.isEnded) {
                chain.output.let { it.position(it.limit()) }
                if (--left == 0) return false
            }
        }
        return true
    }

    @Test
    fun theSoundEndsAtEveryKeyAndSpeed() {
        val stuck = buildList {
            for (rate in intArrayOf(22_050, 44_100, 48_000)) {
                for (key in -6..6) for (speed in floatArrayOf(1f, 1.25f)) {
                    if (key == 0 && speed == 1f) continue
                    for (seed in 0 until 8) if (!ends(rate, speed, key, seed)) add("$rate Hz, key $key, speed $speed, song $seed")
                }
            }
        }
        assertEquals(emptyList<String>(), stuck)
    }
}
