package com.fahadali.onemusic.engine.playback.stream

import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.fahadali.onemusic.engine.net.TrackLog
import java.util.Locale

/**
 * What this phone can decode, asked once and remembered: whether it plays Opus, the codec of YouTube's best audio. A phone without
 * an Opus decoder is asked for AAC-in-MP4 instead ([requireM4a]), which every Android phone decodes.
 *
 * The renderer's own verdict is asked first ([MediaCodecUtil], which is what the audio renderer is given, with Media3's device
 * workarounds and blocklists), then the platform's codec list. Uncertainty counts as yes: guessing no on a capable phone would
 * quietly cap it at AAC, guessing yes only keeps the behaviour every phone had before the question was asked.
 */
object DeviceCodecs {

    private const val TAG = "OM/Codecs"
    private const val OPUS = "audio/opus"

    @Volatile
    private var probed: Boolean? = null

    /** Test seam: stands in for a device with (true) or without (false) an Opus decoder. */
    @Volatile
    internal var forced: Boolean? = null

    /** Whether an Opus stream would find a decoder here. Cached for the process: the codec list cannot change while it runs. */
    val playsOpus: Boolean
        get() = forced ?: probed ?: probe().also { probed = it }

    /** Whether streams must be AAC-in-MP4 because this phone cannot decode Opus. */
    val requireM4a: Boolean get() = !playsOpus

    private fun probe(): Boolean {
        media3Decoders()?.let { names ->
            TrackLog.d(TAG, "Opus decoders (Media3): ${names.ifEmpty { listOf("none") }}")
            return names.isNotEmpty()
        }
        return runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                !info.isEncoder && info.supportedTypes.any { it.lowercase(Locale.ROOT) == OPUS }
            }.map { it.name }
        }.onSuccess {
            TrackLog.d(TAG, "Opus decoders (platform): ${it.ifEmpty { listOf("none") }}")
        }.map { it.isNotEmpty() }.getOrElse {
            TrackLog.w(TAG, "could not read the codec list; assuming Opus plays: ${it.message}")
            true
        }
    }

    /** The decoders Media3 would give the renderer for Opus, or null when the query failed. */
    @OptIn(UnstableApi::class)
    private fun media3Decoders(): List<String>? = runCatching {
        MediaCodecUtil.getDecoderInfos(OPUS, false, false).map { it.name }.distinct()
    }.getOrElse {
        TrackLog.w(TAG, "Media3 could not list Opus decoders: ${it.message}")
        null
    }
}
