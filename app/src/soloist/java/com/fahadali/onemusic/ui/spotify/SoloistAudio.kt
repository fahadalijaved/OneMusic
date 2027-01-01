package com.fahadali.onemusic.ui.spotify

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Square's PulseAudio bridge sends SQPC packets. Only live PCM reaches the Android audio output. */
internal class SoloistAudio(context: Context, private val pause: () -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)!!
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var output: AudioTrack? = null
    @Volatile private var interrupted = false
    private var focused = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0) interrupt() }
        .build()

    fun interrupt() {
        interrupted = true
        pause()
    }

    private fun releaseFocus() {
        if (focused) manager.abandonAudioFocusRequest(focus)
        focused = false
    }

    // O_RDWR keeps the reader cancellable even while Spotify waits for the first connection.
    suspend fun listen(fifo: File) {
        val poll = StructPollfd().apply {
            fd = Os.open(fifo.path, OsConstants.O_RDWR or OsConstants.O_CLOEXEC, 0)
            events = OsConstants.POLLIN.toShort()
        }
        val fds = arrayOf(poll)
        val coroutine = currentCoroutineContext()
        fun read(buffer: ByteArray, length: Int) {
            var offset = 0
            while (offset < length) {
                coroutine.ensureActive()
                if (Os.poll(fds, 200) == 0) continue
                val count = Os.read(poll.fd, buffer, offset, length - offset)
                check(count > 0)
                offset += count
            }
        }
        try {
            val head = ByteArray(12)
            var bytes = ByteArray(65536)
            var direct = ByteBuffer.allocateDirect(bytes.size)
            while (true) {
                read(head, head.size)
                val length = packetLength(head)
                if (length > bytes.size) {
                    bytes = ByteArray(length)
                    direct = ByteBuffer.allocateDirect(length)
                }
                read(bytes, length)
                when (head[4].toInt().toChar()) {
                    'H' -> {
                        require(length >= 8)
                        val format = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        val rate = format.int
                        val channels = format.int
                        val float = length >= 12 && format.int == 2
                        output?.release()
                        output = track(rate, channels, float)
                        interrupted = false
                    }
                    'A' -> {
                        val track = output ?: continue
                        if (interrupted) continue
                        if (!focused) {
                            focused = manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                            if (!focused) {
                                interrupt()
                                continue
                            }
                        }
                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                        direct.clear()
                        direct.put(bytes, 0, length)
                        direct.flip()
                        while (direct.hasRemaining() && !interrupted) {
                            coroutine.ensureActive()
                            check(track.write(direct, direct.remaining(), AudioTrack.WRITE_BLOCKING) > 0)
                        }
                    }
                    'P' -> {
                        output?.pause()
                        releaseFocus()
                    }
                    'R' -> interrupted = false
                    'F' -> {
                        output?.pause()
                        output?.flush()
                    }
                }
            }
        } finally {
            Os.close(poll.fd)
            output?.release()
            releaseFocus()
        }
    }

    private fun track(rate: Int, channels: Int, float: Boolean): AudioTrack {
        require(rate in 8000..192000 && channels in 1..2)
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val encoding = if (float) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioTrack.getMinBufferSize(rate, mask, encoding)
        check(minimum > 0)
        return AudioTrack.Builder().setAudioAttributes(attributes)
            .setAudioFormat(AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate).setChannelMask(mask).build())
            .setBufferSizeInBytes(minimum * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    companion object {
        fun packetLength(header: ByteArray): Int {
            require(header.size == 12 && String(header, 0, 4, Charsets.US_ASCII) == "SQPC")
            return ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).getInt(8).also {
                require(it in 0..1048576)
            }
        }
    }
}
