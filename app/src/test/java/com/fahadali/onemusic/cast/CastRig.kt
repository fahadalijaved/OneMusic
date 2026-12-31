package com.fahadali.onemusic.cast

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A quiet song of [ms] in [dir], named [name]. */
fun wav(dir: File, name: String, ms: Long): File {
    val bytes = (FakeTv.BYTES_PER_SECOND * ms / 1000).toInt() / 4 * 4
    val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray()).putInt(16)
        .putShort(1).putShort(2).putInt(44_100).putInt(FakeTv.BYTES_PER_SECOND).putShort(4).putShort(16)
        .put("data".toByteArray()).putInt(bytes)
    return File(dir, "$name.wav").apply { writeBytes(head.array() + ByteArray(bytes)) }
}

/** Plays the samples of a WAV file as they are, into [sink]: the player's own way to a sink, without the phone's decoders. */
class PlainRenderer(handler: Handler, sink: AudioSink) : DecoderAudioRenderer<PlainRenderer.Plain>(handler, null, sink) {

    class Plain : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, DecoderException>(arrayOfNulls(4), arrayOfNulls(4)) {
        init { setInitialInputBufferSize(64 * 1024) }
        override fun getName() = "plain"
        override fun createInputBuffer() = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT)
        override fun createOutputBuffer() = SimpleDecoderOutputBuffer(::releaseOutputBuffer)
        override fun createUnexpectedDecodeException(error: Throwable) = DecoderException(error)
        override fun decode(input: DecoderInputBuffer, output: SimpleDecoderOutputBuffer, reset: Boolean): DecoderException? {
            val data = input.data!!
            output.init(input.timeUs, data.limit()).apply { put(data); flip() }
            return null
        }
    }

    override fun getName() = "plain"
    override fun createDecoder(format: Format, crypto: CryptoConfig?) = Plain()
    override fun getOutputFormat(decoder: Plain): Format =
        Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).setChannelCount(2).setSampleRate(44_100).build()
    override fun supportsFormatInternal(format: Format): Int = if (format.sampleMimeType == MimeTypes.AUDIO_RAW) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_TYPE
}

/** A phone's speaker: takes a fifth of a second ahead and plays at the pace of [clock]. [soundedMs] is how much has come out of it. */
class Speaker(private val clock: Clock) {
    private var start = AudioSink.CURRENT_POSITION_NOT_SET
    private var written = 0L
    private var playedUs = 0L
    private var since: Long? = null
    private var last = false
    @Volatile var soundedMs = 0L; private set
    @Volatile var playing = false; private set

    private fun played(): Long {
        val s = since ?: return playedUs
        val now = minOf(playedUs + (clock.elapsedRealtime() - s) * 1000, maxOf(0, written - start))
        soundedMs += (now - playedUs) / 1000
        playedUs = now
        since = clock.elapsedRealtime()
        return now
    }

    private fun flush() {
        if (start != AudioSink.CURRENT_POSITION_NOT_SET) played()
        start = AudioSink.CURRENT_POSITION_NOT_SET
        written = 0
        playedUs = 0
        last = false
        since = if (playing) clock.elapsedRealtime() else null
    }

    val sink: AudioSink = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { self, method, args ->
        try {
            when (method.name) {
                "supportsFormat" -> true
                "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
                "handleBuffer" -> {
                    val at = args[1] as Long
                    if (start == AudioSink.CURRENT_POSITION_NOT_SET) { start = at; written = at; since = if (playing) clock.elapsedRealtime() else null }
                    if (at > start + played() + 200_000) false else {
                        val data = args[0] as ByteBuffer
                        written = maxOf(written, at + data.remaining() * C.MICROS_PER_SECOND / FakeTv.BYTES_PER_SECOND)
                        data.position(data.limit())
                        true
                    }
                }
                "getCurrentPositionUs" -> if (start == AudioSink.CURRENT_POSITION_NOT_SET) start else start + played()
                "play" -> { playing = true; since = clock.elapsedRealtime() }
                "pause" -> { played(); playing = false; since = null }
                "flush", "reset" -> flush()
                "playToEndOfStream" -> last = true
                "isEnded" -> start == AudioSink.CURRENT_POSITION_NOT_SET || last && start + played() >= written
                "hasPendingData" -> start != AudioSink.CURRENT_POSITION_NOT_SET && start + played() < written
                "getPlaybackParameters" -> PlaybackParameters.DEFAULT
                "getSkipSilenceEnabled" -> false
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args[0]
                "toString" -> "speaker"
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Void.TYPE -> null
                    else -> null
                }
            }.let { if (method.returnType == Void.TYPE) null else it }
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    } as AudioSink
}
