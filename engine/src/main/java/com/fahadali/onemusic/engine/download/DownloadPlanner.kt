package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.settings.DownloadQualities

/**
 * The decisions a download makes before and between its bytes, apart from any I/O so they can be tested on values alone: whether it
 * may run now, which stream rung it asks for, whether its partial can be carried on, and what it will cost in space.
 */
object DownloadPlanner {

    /**
     * The bitrate ceiling [quality] ([DownloadQualities]) resolves a download under: Normal is AAC at about 128 kbps; High is Opus at
     * about 160 kbps (and the best AAC rung under it when a song has no Opus, or the phone cannot write Ogg).
     */
    fun maxKbps(quality: String): Int = if (quality == DownloadQualities.HIGH) 160 else 128

    /** How a download gets its bytes. */
    sealed interface Route {
        /** From the song cache, which holds all of it: no data. [container] is what the cache's copy is (MP4, or WebM to remux). */
        data class CacheCopy(val container: Downloader.Container) : Route

        /** Opus in WebM from YouTube Music, then moved into Ogg (High quality). */
        data object OpusStream : Route

        /** AAC in MP4 from YouTube Music. */
        data object AacStream : Route
    }

    /**
     * The routes a download tries, in order, until one gives a file: the song cache's copy when it holds the whole song in a container
     * a download can be ([cached]: MP4 as it is, WebM when the phone can move it into Ogg), then Opus when the quality is High and the
     * phone can write Ogg, then AAC, which every song has and every phone keeps.
     */
    fun routes(cached: Downloader.Container?, quality: String, oggWritable: Boolean): List<Route> = buildList {
        when (cached) {
            Downloader.Container.MP4 -> add(Route.CacheCopy(cached))
            Downloader.Container.WEBM -> if (oggWritable) add(Route.CacheCopy(cached))
            else -> Unit
        }
        if (quality == DownloadQualities.HIGH && oggWritable) add(Route.OpusStream)
        add(Route.AacStream)
    }

    /**
     * Why a queued download may not run now, or null when it may.
     *
     * A song the song cache holds whole ([fromCache]) is made from that copy, with no network and no data: nothing holds it. Offline
     * mode is the strongest reason otherwise (nothing is fetched while it is on), then Smart downloads' own songs ([smart]), which only
     * a Smart downloads job ([smartHost]: on Wi-Fi, charging, or the listener's Update now) fetches, and never on mobile data; then no
     * network at all; only then the Wi-Fi-only setting, which a one-shot "Download now" ([allowMetered]) lifts for that download.
     */
    fun waitReason(
        network: NetworkState,
        offlineReason: OfflineReason,
        wifiOnly: Boolean,
        allowMetered: Boolean = false,
        smart: Boolean = false,
        smartHost: Boolean = false,
        fromCache: Boolean = false,
    ): WaitReason? = when {
        fromCache -> null
        offlineReason == OfflineReason.OFFLINE_MODE -> WaitReason.OFFLINE_MODE
        smart && !smartHost -> WaitReason.SMART
        network == NetworkState.OFFLINE -> WaitReason.NETWORK
        smart && network == NetworkState.METERED -> WaitReason.SMART
        network == NetworkState.METERED && wifiOnly && !allowMetered -> WaitReason.WIFI
        else -> null
    }

    /** Where a transfer starts: [from] bytes in, after deleting the old partial when [discard]. */
    data class Resume(val from: Long, val discard: Boolean)

    /**
     * Whether the [partial] a job kept can be carried on with a stream of [itag] and [length]: only the same rung of the same length,
     * and only as far as the bytes really on disk ([onDisk], which can be fewer than recorded after a kill, never more than the
     * length). Anything else starts again from the first byte; a partial is never appended to with another stream's bytes.
     */
    fun resume(partial: PartialInfo?, onDisk: Long, itag: Int, length: Long): Resume {
        if (partial == null) return Resume(0, discard = onDisk > 0)
        val same = partial.itag == itag && partial.length == length && length > 0
        if (!same || onDisk <= 0 || onDisk > length) return Resume(0, discard = onDisk > 0)
        return Resume(onDisk, discard = false)
    }

    /** The bytes [kbps] for [seconds] takes; 0 when either is unknown. */
    fun estimatedBytes(kbps: Int, seconds: Long): Long = if (kbps <= 0 || seconds <= 0) 0 else kbps.toLong() * 1000 / 8 * seconds

    /** A file's bitrate from its size and length, when the source stated none; null when either is unknown. */
    fun estimatedKbps(sizeBytes: Long?, durationSeconds: Long?): Int? {
        if (sizeBytes == null || durationSeconds == null || sizeBytes <= 0 || durationSeconds <= 0) return null
        return (sizeBytes * 8 / durationSeconds / 1000).toInt()
    }

    /**
     * The jobs to start next, oldest first: queued, not running, with nothing holding them ([held] says why one may not run), at most
     * [slots] of them.
     */
    fun next(jobs: List<DownloadJob>, running: Set<String>, slots: Int, held: (DownloadJob) -> WaitReason?): List<DownloadJob> {
        if (slots <= 0) return emptyList()
        return jobs.asSequence()
            .filter { it.state == DownloadJob.STATE_QUEUED && it.videoId !in running }
            .sortedBy { it.sequence }
            .filter { held(it) == null }
            .take(slots)
            .toList()
    }

    /** Whether a file at [uri] counts as this id's own download (adopting it skips a second copy). */
    fun isOwnedDownload(videoId: String, uri: String, saved: Map<String, String>): Boolean = saved[videoId] == uri

    /** Whether [videoId] is downloaded already and its file is still there ([exists]): a second tap is not a second copy. */
    fun alreadyDownloaded(saved: Map<String, String>, videoId: String, exists: (String) -> Boolean): Boolean =
        saved[videoId]?.let(exists) == true
}
