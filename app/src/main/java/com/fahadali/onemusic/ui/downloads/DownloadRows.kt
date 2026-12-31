package com.fahadali.onemusic.ui.downloads

import android.content.res.Resources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.download.DownloadFailure
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.download.DownloadPlanner
import com.fahadali.onemusic.engine.download.DownloadProgress
import com.fahadali.onemusic.engine.download.DownloadStatus
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.runtime.OfflineReason
import java.util.Locale

/** The Downloads page's words (from resources in the app, plain in tests). */
interface DownloadText {
    /** "45% · 3.2 of 7.1 MB" */
    fun progress(percent: Int, bytes: Long, total: Long): String = "$percent% · ${Sizes.megabytes(bytes)} of ${Sizes.megabytes(total)} MB"

    val starting: String get() = "Downloading…"
    val waiting: String get() = "Waiting"
    val waitingWifi: String get() = "Waiting for Wi-Fi"
    val waitingNetwork: String get() = "Waiting for network"
    val waitingOfflineMode: String get() = "Paused in Offline mode"
    val continuesLater: String get() = "Paused · Continues later"
    val waitingSmart: String get() = "Waits for Wi-Fi and charging"
    val paused: String get() = "Paused"
    val noSpace: String get() = "Not enough storage · Free up space"
    val unavailable: String get() = "Can't be downloaded"
    val failed: String get() = "Couldn't download · Tap to retry"
    val missing: String get() = "File missing · Download again"

    /** "In progress (3)" */
    fun inProgress(count: Int): String = "In progress ($count)"
    val pauseAll: String get() = "Pause all"
    val resumeAll: String get() = "Resume all"
    val retryFailed: String get() = "Retry failed"
    val downloaded: String get() = "Downloaded"
    fun sortName(sort: String): String = when (sort) {
        "name" -> "Name"
        "size" -> "Size"
        else -> "Date added"
    }

    /** "86 songs · 1.4 GB" */
    fun summary(songs: Int, bytes: Long): String = "${songs(songs)} · ${Sizes.short(bytes)}"
    fun songs(count: Int): String = if (count == 1) "1 song" else "$count songs"

    /** A downloaded song's line: "Artist · 7.1 MB". */
    fun songLine(artist: String, bytes: Long): String = if (artist.isBlank()) Sizes.short(bytes) else "$artist · ${Sizes.short(bytes)}"

    /** A collection's line: "Album · 12 songs · 84 MB". */
    fun collectionLine(kind: String, songs: Int, bytes: Long): String = "${kindName(kind)} · ${songs(songs)} · ${Sizes.short(bytes)}"
    fun kindName(kind: String): String = when (kind) {
        "album" -> "Album"
        "favorites" -> "Favourites"
        else -> "Playlist"
    }

    val notificationsHint: String get() = "Turn on notifications to see download progress"
    val notificationsAction: String get() = "Settings"
    val offlineModeHint: String get() = "Downloads are paused in Offline mode"
    val offlineModeAction: String get() = "Turn off"
    val wifiHint: String get() = "Waiting for Wi-Fi"
    val wifiAction: String get() = "Use mobile data"
    val offlineHint: String get() = "You're offline. Downloads continue when you're back online."
    val relinkHint: String get() = "Find earlier downloads"
    val relinkAction: String get() = "Allow access to music"

    /** "● Downloads 1.4 GB  ● Other 98 GB", then "22.3 GB free": the bar's key, a dot of each part's colour before its name. */
    fun storageLine(downloads: Long, other: Long, free: Long): String =
        "●\u00A0Downloads ${Sizes.short(downloads)} \u2003●\u00A0Other ${Sizes.short(other)}\n${Sizes.short(free)} free"

    /** The storage bar spoken: "Downloads use 1.4 GB and the song cache 640 MB. 22.3 GB of 128 GB free." */
    fun storageDescription(downloads: Long, cache: Long, free: Long, total: Long): String =
        "Downloads use ${Sizes.short(downloads)} and the song cache ${Sizes.short(cache)}. ${Sizes.short(free)} of ${Sizes.short(total)} free."
    val storageFull: String get() = "Not enough storage · Free up space"
    val storageSettings: String get() = "Download settings"
}

/** [DownloadText] from the app's resources. */
class ResourceDownloadText(private val res: Resources) : DownloadText {
    override fun progress(percent: Int, bytes: Long, total: Long) =
        res.getString(R.string.download_progress_text, percent, Sizes.megabytes(bytes), Sizes.megabytes(total))
    override val starting: String get() = res.getString(R.string.downloads_starting)
    override val waiting: String get() = res.getString(R.string.downloads_waiting)
    override val waitingWifi: String get() = res.getString(R.string.downloads_waiting_wifi)
    override val waitingNetwork: String get() = res.getString(R.string.downloads_waiting_network)
    override val waitingOfflineMode: String get() = res.getString(R.string.downloads_waiting_offline_mode)
    override val continuesLater: String get() = res.getString(R.string.downloads_continues_later)
    override val waitingSmart: String get() = res.getString(R.string.downloads_waiting_smart)
    override val paused: String get() = res.getString(R.string.downloads_paused)
    override val noSpace: String get() = res.getString(R.string.downloads_no_space)
    override val unavailable: String get() = res.getString(R.string.downloads_unavailable)
    override val failed: String get() = res.getString(R.string.downloads_failed)
    override val missing: String get() = res.getString(R.string.downloads_missing)
    override fun inProgress(count: Int) = res.getString(R.string.downloads_in_progress, count)
    override val pauseAll: String get() = res.getString(R.string.download_action_pause_all)
    override val resumeAll: String get() = res.getString(R.string.downloads_resume_all)
    override val retryFailed: String get() = res.getString(R.string.downloads_retry_failed)
    override val downloaded: String get() = res.getString(R.string.downloads_downloaded)
    override fun sortName(sort: String) = res.getString(
        when (sort) {
            "name" -> R.string.downloads_sort_name
            "size" -> R.string.downloads_sort_size
            else -> R.string.downloads_sort_date
        },
    )
    override fun summary(songs: Int, bytes: Long) = res.getString(R.string.downloads_summary, songs(songs), Sizes.short(bytes))
    override fun songs(count: Int) = res.getQuantityString(R.plurals.downloads_songs, count, count)
    override fun songLine(artist: String, bytes: Long) =
        if (artist.isBlank()) Sizes.short(bytes) else res.getString(R.string.downloads_song_line, artist, Sizes.short(bytes))
    override fun collectionLine(kind: String, songs: Int, bytes: Long) =
        res.getString(R.string.downloads_collection_line, kindName(kind), songs(songs), Sizes.short(bytes))
    override fun kindName(kind: String) = res.getString(
        when (kind) {
            "album" -> R.string.card_kind_album
            "favorites" -> R.string.tab_favorites
            else -> R.string.card_kind_playlist
        },
    )
    override val notificationsHint: String get() = res.getString(R.string.downloads_notifications_hint)
    override val relinkHint: String get() = res.getString(R.string.downloads_relink_title)
    override val relinkAction: String get() = res.getString(R.string.downloads_relink_action)
    override val notificationsAction: String get() = res.getString(R.string.downloads_notifications_action)
    override val offlineModeHint: String get() = res.getString(R.string.downloads_offline_mode_hint)
    override val offlineModeAction: String get() = res.getString(R.string.downloads_offline_mode_action)
    override val wifiHint: String get() = res.getString(R.string.downloads_waiting_wifi)
    override val wifiAction: String get() = res.getString(R.string.downloads_wifi_action)
    override val offlineHint: String get() = res.getString(R.string.downloads_offline_hint)
    override fun storageLine(downloads: Long, other: Long, free: Long) =
        res.getString(R.string.downloads_storage_line, Sizes.short(downloads), Sizes.short(other), Sizes.short(free))
    override fun storageDescription(downloads: Long, cache: Long, free: Long, total: Long) =
        res.getString(R.string.downloads_storage_description, Sizes.short(downloads), Sizes.short(cache), Sizes.short(free), Sizes.short(total))
    override val storageFull: String get() = res.getString(R.string.downloads_no_space)
    override val storageSettings: String get() = res.getString(R.string.downloads_settings)
}

/** Sizes as the downloads show them: binary units, as the notification does ("7.1 MB", "640 MB", "1.4 GB"). */
object Sizes {
    private const val MB = 1024.0 * 1024.0
    private const val GB = MB * 1024.0

    /** "3.2" (megabytes, one decimal). */
    fun megabytes(bytes: Long): String = String.format(Locale.getDefault(), "%.1f", bytes.coerceAtLeast(0) / MB)

    /** "0.4 MB", "7.1 MB", "640 MB", "1.4 GB", "22.3 GB". */
    fun short(bytes: Long): String {
        val b = bytes.coerceAtLeast(0).toDouble()
        return when {
            b >= GB -> String.format(Locale.getDefault(), "%.1f GB", b / GB)
            b >= 100 * MB -> String.format(Locale.getDefault(), "%.0f MB", b / MB)
            else -> String.format(Locale.getDefault(), "%.1f MB", b / MB)
        }
    }
}

/**
 * The unfinished downloads as the Downloads page lists them: each one's state ([statusOf]), its line, its ring and the order (running,
 * then waiting, then paused, then failed; the order they were asked in within each).
 */
object DownloadRows {

    /** What one unfinished download shows: its [status], its [line], its [mark] and the ring's [fraction] (null: the quarter arc). */
    data class Row(val job: DownloadJob, val status: DownloadStatus, val line: String, val mark: DownloadMark, val fraction: Float?)

    /**
     * [job]'s state now: its bytes while [progress] has them; else paused or failed as kept; else what holds it (Offline mode, no
     * network, Wi-Fi only on mobile data, a Smart downloads song waiting for its job, or the system's stop [stopped]); else waiting its
     * turn. A song whole in the song cache ([cached]) waits for no network: it is made from that copy.
     */
    fun statusOf(
        job: DownloadJob,
        progress: DownloadProgress?,
        network: NetworkState,
        offlineReason: OfflineReason,
        wifiOnly: Boolean,
        stopped: WaitReason?,
        cached: Set<String> = emptySet(),
    ): DownloadStatus = when (job.state) {
        DownloadJob.STATE_PAUSED -> DownloadStatus.Paused
        DownloadJob.STATE_FAILED -> DownloadStatus.Failed(
            runCatching { DownloadFailure.valueOf(job.failure ?: "") }.getOrDefault(DownloadFailure.UNKNOWN),
        )
        else -> when {
            progress != null -> DownloadStatus.Running(progress.bytes, progress.total)
            else -> (
                DownloadPlanner.waitReason(
                    network, offlineReason, wifiOnly, job.allowMetered,
                    smart = job.origin == DownloadOrigin.SMART, fromCache = job.videoId in cached,
                ) ?: stopped
                )
                ?.let(DownloadStatus::Waiting) ?: DownloadStatus.Queued
        }
    }

    /** The line under the title for [status]. */
    fun lineOf(status: DownloadStatus, text: DownloadText): String = when (status) {
        is DownloadStatus.Running ->
            if (status.total > 0) text.progress((status.fraction * 100).toInt().coerceIn(0, 100), status.bytes, status.total) else text.starting
        DownloadStatus.Queued -> text.waiting
        is DownloadStatus.Waiting -> when (status.reason) {
            WaitReason.WIFI -> text.waitingWifi
            WaitReason.NETWORK -> text.waitingNetwork
            WaitReason.OFFLINE_MODE -> text.waitingOfflineMode
            WaitReason.STORAGE -> text.noSpace
            WaitReason.TIME_LIMIT, WaitReason.JOB_STOPPED -> text.continuesLater
            WaitReason.SMART -> text.waitingSmart
        }
        DownloadStatus.Paused -> text.paused
        is DownloadStatus.Failed -> when (status.reason) {
            DownloadFailure.NO_SPACE -> text.noSpace
            DownloadFailure.UNAVAILABLE -> text.unavailable
            else -> text.failed
        }
    }

    fun markOf(status: DownloadStatus): DownloadMark = when (status) {
        is DownloadStatus.Running -> DownloadMark.RUNNING
        DownloadStatus.Queued, is DownloadStatus.Waiting -> DownloadMark.QUEUED
        DownloadStatus.Paused -> DownloadMark.PAUSED
        is DownloadStatus.Failed -> DownloadMark.FAILED
    }

    /** The ring's end: the bytes so far (a paused one keeps its partial's), none while waiting. */
    fun fractionOf(job: DownloadJob, status: DownloadStatus): Float? = when (status) {
        is DownloadStatus.Running -> status.fraction.takeIf { status.total > 0 }
        DownloadStatus.Paused -> job.partial?.takeIf { it.length > 0 }?.let { (it.bytes.toFloat() / it.length).coerceIn(0f, 1f) }
        else -> null
    }

    private fun rank(mark: DownloadMark): Int = when (mark) {
        DownloadMark.RUNNING -> 0
        DownloadMark.QUEUED -> 1
        DownloadMark.PAUSED -> 2
        else -> 3
    }

    /** Every unfinished download of [jobs] as a [Row], in the page's order. */
    fun rows(
        jobs: Collection<DownloadJob>,
        progress: Map<String, DownloadProgress>,
        network: NetworkState,
        offlineReason: OfflineReason,
        wifiOnly: Boolean,
        stopped: WaitReason?,
        text: DownloadText,
        cached: Set<String> = emptySet(),
    ): List<Row> = jobs.map { job ->
        val status = statusOf(job, progress[job.videoId], network, offlineReason, wifiOnly, stopped, cached)
        Row(job, status, lineOf(status, text), markOf(status), fractionOf(job, status))
    }.sortedWith(compareBy<Row> { rank(it.mark) }.thenBy { it.job.sequence })
}
