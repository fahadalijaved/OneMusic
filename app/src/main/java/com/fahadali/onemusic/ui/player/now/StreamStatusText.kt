package com.fahadali.onemusic.ui.player.now

import android.content.Context
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.playback.stream.ResolveStep
import com.fahadali.onemusic.engine.playback.stream.status.StreamPhase
import com.fahadali.onemusic.engine.playback.stream.status.StreamProblem
import com.fahadali.onemusic.engine.playback.stream.status.StreamStatus
import com.fahadali.onemusic.engine.playback.video.VideoQuality
import java.util.Locale

/**
 * The words for a [StreamStatus]: Now Playing's status line ([line]), the mini player's short form ([short]), what TalkBack says
 * ([phrase]: the phase only) and the figures Stream details shows. Parts that are not known are left out.
 */
class StreamStatusText(private val context: Context) {

    private val sep = context.getString(R.string.stream_separator)
    private val parts = ArrayList<String>(4)

    private fun s(id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun joined(): String = parts.joinToString(sep).also { parts.clear() }

    /** Now Playing's status line, or null when there is nothing worth saying. */
    fun line(st: StreamStatus, format: Boolean = true, streaming: Boolean = true): String? {
        if (!streaming) {
            when (st.phase) {
                StreamPhase.WAITING_OFFLINE, StreamPhase.RETRYING, StreamPhase.FAILED -> Unit
                StreamPhase.LOCAL -> return if (format) formatLine(st) else null
                StreamPhase.STREAMING, StreamPhase.SAVED, StreamPhase.DOWNLOADED, StreamPhase.FROM_CACHE ->
                    return if (format) codecAndRate(st) else null
                else -> return null
            }
        }
        return streamLine(st, format)
    }

    private fun streamLine(st: StreamStatus, format: Boolean): String? = when (st.phase) {
        StreamPhase.NONE -> null
        StreamPhase.LOCAL -> if (format) formatLine(st) else null
        StreamPhase.FINDING -> finding(st)
        StreamPhase.CONNECTING -> s(R.string.stream_connecting)
        StreamPhase.BUFFERING -> {
            if (st.startsInMs == 0L && st.aheadMs > 0) {
                s(R.string.stream_starting, duration(st.aheadMs))
            } else {
                parts += s(R.string.stream_buffering)
                if (st.throughputBps > 0) parts += speed(st.throughputBps)
                if (st.startsInMs >= START_ESTIMATE_SHOWN_MS) parts += s(R.string.stream_starts_in, wholeSeconds(st.startsInMs))
                if (parts.size == 1) {
                    parts.clear()
                    s(R.string.stream_buffering_short)
                } else {
                    joined()
                }
            }
        }
        StreamPhase.STREAMING -> {
            parts += s(R.string.stream_streaming)
            picture(st)?.let { parts += it }
            if (format) codecAndRate(st)?.let { parts += it }
            if (st.transferring && st.throughputBps > 0 && !st.loadedToEnd) parts += speed(st.throughputBps)
            parts += if (st.loadedToEnd) s(R.string.stream_all_loaded) else s(R.string.stream_ahead, duration(st.aheadMs))
            joined()
        }
        StreamPhase.FROM_CACHE -> {
            parts += s(R.string.stream_from_cache)
            picture(st)?.let { parts += it }
            if (st.sizeBytes > 0) parts += s(R.string.stream_saved_percent, percent(st))
            joined()
        }
        StreamPhase.SAVED -> {
            parts += s(R.string.stream_saved)
            picture(st)?.let { parts += it }
            if (format) codecAndRate(st)?.let { parts += it }
            joined()
        }
        StreamPhase.DOWNLOADED -> {
            parts += s(R.string.stream_downloaded)
            picture(st)?.let { parts += it }
            if (format) codecAndRate(st)?.let { parts += it }
            joined()
        }
        StreamPhase.WAITING_OFFLINE -> s(R.string.stream_waiting)
        StreamPhase.RETRYING -> {
            parts += s(R.string.stream_retrying, st.attempt.coerceAtLeast(1))
            problem(st.problem)?.let { parts += it }
            joined()
        }
        StreamPhase.FAILED -> s(R.string.stream_failed, problem(st.problem) ?: s(R.string.stream_problem_other))
    }

    /** The mini player's second line while a song loads: the phase and, while bytes flow, the speed. Null when not loading. */
    fun short(st: StreamStatus): String? = when (st.phase) {
        StreamPhase.FINDING -> s(R.string.stream_finding_short)
        StreamPhase.CONNECTING -> s(R.string.stream_connecting)
        StreamPhase.BUFFERING ->
            if (st.throughputBps > 0) s(R.string.stream_buffering) + sep + speed(st.throughputBps) else s(R.string.stream_buffering_short)
        StreamPhase.WAITING_OFFLINE -> s(R.string.stream_waiting)
        StreamPhase.RETRYING -> s(R.string.stream_retrying, st.attempt.coerceAtLeast(1))
        else -> null
    }

    /** What TalkBack says: the phase alone, so it speaks when the phase changes and not with every figure. */
    fun phrase(st: StreamStatus): String? = when (st.phase) {
        StreamPhase.NONE -> null
        StreamPhase.LOCAL -> s(R.string.stream_a11y_local)
        StreamPhase.FINDING -> s(R.string.stream_a11y_finding)
        StreamPhase.CONNECTING -> s(R.string.stream_a11y_connecting)
        StreamPhase.BUFFERING -> s(R.string.stream_a11y_buffering)
        StreamPhase.STREAMING -> s(R.string.stream_a11y_streaming)
        StreamPhase.FROM_CACHE -> s(R.string.stream_a11y_from_cache)
        StreamPhase.SAVED -> s(if (st.justSaved) R.string.stream_a11y_just_saved else R.string.stream_a11y_saved)
        StreamPhase.DOWNLOADED -> s(R.string.stream_a11y_downloaded)
        StreamPhase.WAITING_OFFLINE -> s(R.string.stream_a11y_waiting)
        StreamPhase.RETRYING -> s(R.string.stream_a11y_retrying)
        StreamPhase.FAILED -> s(R.string.stream_a11y_failed)
    }

    private fun finding(st: StreamStatus): String {
        val time = tenths(st.findingMs)
        return when (st.step) {
            ResolveStep.ASKING -> s(R.string.stream_finding_asking, time)
            ResolveStep.CHECKING -> s(R.string.stream_finding_checking, time)
            ResolveStep.EXTRACTING -> s(R.string.stream_finding_extracting, time)
            null -> s(R.string.stream_finding, time)
        }
    }

    /** A file's line: codec, bitrate (lossy only) and sample rate. */
    private fun formatLine(st: StreamStatus): String? {
        val codec = codecName(st.codecMime)
        if (codec != null) parts += codec
        if (st.kbps > 0 && !isLossless(st.codecMime)) parts += kbps(st)
        if (st.sampleRateHz > 0) parts += khz(st.sampleRateHz)
        return if (parts.isEmpty()) null else joined()
    }

    /** A music video's picture playing with the song: "720p" (its short side), or null when there is none. */
    fun picture(st: StreamStatus): String? = VideoQuality.label(st.videoWidth, st.videoHeight)

    /** "Opus 160 kbps", "AAC", "160 kbps", or null. */
    fun codecAndRate(st: StreamStatus): String? {
        val codec = codecName(st.codecMime)
        val rate = if (st.kbps > 0) kbps(st) else null
        return when {
            codec != null && rate != null -> s(R.string.stream_codec_kbps, codec, rate)
            else -> codec ?: rate
        }
    }

    fun kbps(st: StreamStatus): String = s(if (st.kbpsEstimated) R.string.stream_kbps_about else R.string.stream_kbps, st.kbps)

    /** "44.1 kHz"; DSD's runs into "2.8 MHz". */
    fun khz(hz: Int): String =
        if (hz >= 1_000_000) s(R.string.stream_mhz, decimal(hz / 1_000_000.0)) else s(R.string.stream_khz, decimal(hz / 1000.0).removeSuffix(".0").removeSuffix(",0"))

    fun channels(n: Int): String? = when {
        n <= 0 -> null
        n == 1 -> s(R.string.stream_mono)
        n == 2 -> s(R.string.stream_stereo)
        else -> s(R.string.stream_channels, n)
    }

    fun problem(p: StreamProblem): String? = when (p) {
        StreamProblem.NONE -> null
        StreamProblem.CONNECTION -> s(R.string.stream_problem_connection)
        StreamProblem.TIMEOUT -> s(R.string.stream_problem_timeout)
        StreamProblem.REFUSED -> s(R.string.stream_problem_refused)
        StreamProblem.OFFLINE -> s(R.string.stream_problem_offline)
        StreamProblem.UNPLAYABLE -> s(R.string.stream_problem_unplayable)
        StreamProblem.FORMAT -> s(R.string.stream_problem_format)
        StreamProblem.OTHER -> s(R.string.stream_problem_other)
    }

    fun percent(st: StreamStatus): Int = (st.cachedFraction * 100).toInt()

    /** Bytes a second: "640 B/s", "840 KB/s", "1.8 MB/s". */
    fun speed(bps: Long): String = when {
        bps < 1_000 -> s(R.string.stream_speed_b, bps.toInt())
        bps < 1_000_000 -> s(R.string.stream_speed_kb, (bps / 1_000).toInt())
        else -> s(R.string.stream_speed_mb, decimal(bps / 1_000_000.0))
    }

    /** A size: "820 KB", "4.2 MB", "1.1 GB". */
    fun size(bytes: Long): String = when {
        bytes < 1_000_000 -> s(R.string.stream_size_kb, ((bytes + 999) / 1_000).toInt())
        bytes < 1_000_000_000 -> s(R.string.stream_size_mb, decimal(bytes / 1_000_000.0))
        else -> s(R.string.stream_size_gb, decimal(bytes / 1_000_000_000.0))
    }

    /** "58 s", "3 min". */
    fun duration(ms: Long): String =
        if (ms < 60_000) s(R.string.stream_seconds, (ms / 1000).toInt()) else s(R.string.stream_minutes, (ms / 60_000).toInt())

    /** "1.2 s". */
    fun tenths(ms: Long): String = s(R.string.stream_seconds_tenths, decimal(ms / 1000.0))

    /** Rounded up to whole seconds: "2 s". */
    private fun wholeSeconds(ms: Long): String = s(R.string.stream_seconds, ((ms + 999) / 1000).toInt())

    private fun decimal(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

    companion object {
        /** A start estimate under a second is not worth saying. */
        const val START_ESTIMATE_SHOWN_MS = 1_000L

        /** A line that changes phase crossfades; within a phase only the figures change in place. */
        fun keyOf(st: StreamStatus): Int = st.phase.ordinal * 8 + (st.step?.ordinal?.plus(1) ?: 0)

        fun codecName(mime: String?): String? = when (mime) {
            null -> null
            "audio/opus" -> "Opus"
            "audio/mp4a-latm" -> "AAC"
            "audio/mpeg", "audio/mpeg-L2", "audio/mpeg-L1" -> "MP3"
            "audio/flac" -> "FLAC"
            "audio/vorbis" -> "Vorbis"
            "audio/alac" -> "ALAC"
            "audio/raw" -> "PCM"
            "audio/ac3" -> "Dolby Digital"
            "audio/eac3", "audio/eac3-joc" -> "Dolby Digital Plus"
            "audio/ac4" -> "Dolby AC-4"
            "audio/true-hd" -> "Dolby TrueHD"
            "audio/vnd.dts", "audio/vnd.dts.hd" -> "DTS"
            "audio/amr-wb" -> "AMR-WB"
            "audio/3gpp" -> "AMR"
            "audio/midi" -> "MIDI"
            else -> mime.substringAfter('/').uppercase(Locale.ROOT).takeIf { it.isNotBlank() }
        }

        fun containerName(mime: String?): String? = when (mime) {
            null -> null
            "audio/webm", "video/webm" -> "WebM"
            "audio/mp4", "video/mp4" -> "MP4"
            "audio/ogg" -> "Ogg"
            "audio/x-matroska", "video/x-matroska" -> "Matroska"
            "audio/wav", "audio/x-wav" -> "WAV"
            "audio/x-dsf" -> "DSF"
            "audio/x-dff" -> "DFF"
            else -> null
        }

        fun isLossless(mime: String?): Boolean =
            mime == "audio/flac" || mime == "audio/alac" || mime == "audio/raw" || mime == "audio/true-hd" || mime?.startsWith("audio/dsd") == true
    }
}
