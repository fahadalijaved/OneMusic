package com.fahadali.onemusic.downloads

import android.app.ForegroundServiceStartNotAllowedException
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Where downloads run.
 *
 *  - [start], after a tap with the app on screen: the foreground [DownloadService], with its progress notification. Android may
 *    refuse to start one (the app went to the background in between: ForegroundServiceStartNotAllowedException, or an
 *    IllegalStateException on older versions); then the work goes to the background job instead, and the songs wait for it.
 *  - [schedule]: the background job ([DownloadJobService], [JOB_RESUME]), persisted across reboots, which runs when the network allows
 *    (unmetered only while Downloads are set to Wi-Fi only) and drains within its own window. It never starts the service.
 *  - Smart downloads' own songs are fetched only by its jobs ([JOB_SMART], [JOB_SMART_NOW], and [scheduleSmartDrain] for what one
 *    left queued), on Wi-Fi and, but for the listener's Update now, while charging; the service and [JOB_RESUME] leave them queued.
 */
class DownloadHost(
    private val context: Context,
    private val wifiOnly: () -> Boolean,
) {

    /** Starts the foreground service; false (and the job scheduled instead) when Android refuses. Any thread. */
    fun start(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        true
    } catch (e: IllegalStateException) {
        refused(e)
    } catch (e: SecurityException) {
        refused(e)
    } catch (e: RuntimeException) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) refused(e) else throw e
    }

    private fun refused(e: Exception): Boolean {
        Log.w(TAG, "the download service could not start (${e::class.simpleName}); the job takes over")
        schedule()
        return false
    }

    /**
     * Smart downloads on: its periodic job ([JOB_SMART], persisted; every 12 hours within a 4-hour window, on Wi-Fi, charging, with
     * storage not low). Scheduling it again while it is pending changes nothing. Off: the job goes.
     */
    fun followSmart(on: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching {
            if (!on) {
                scheduler.cancel(JOB_SMART)
                scheduler.cancel(JOB_SMART_NOW)
                scheduler.cancel(JOB_SMART_DRAIN)
            } else if (scheduler.getPendingJob(JOB_SMART) == null) {
                scheduler.schedule(smartJob(context))
            }
        }.onFailure { Log.w(TAG, "could not schedule Smart downloads: ${it.message}") }
    }

    /**
     * Smart downloads once, as soon as the phone is on Wi-Fi (and charging, when [needsCharging]: the catch-up at start; "Update
     * now" and an ask's Download do not wait for a charger). [approved]: the playlist whose big batch the listener said yes to.
     */
    fun runSmartNow(approved: String? = null, needsCharging: Boolean = false) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching { scheduler.schedule(smartNowJob(context, approved, needsCharging)) }
            .onFailure { Log.w(TAG, "could not schedule Smart downloads: ${it.message}") }
    }

    /**
     * Smart downloads' songs left queued (its job's window ended, or there were more than one window holds): fetched by [JOB_SMART_DRAIN]
     * once the phone is on Wi-Fi and charging again, after [delayMs] at the earliest.
     */
    fun scheduleSmartDrain(delayMs: Long = 0) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching { scheduler.schedule(smartDrainJob(context, delayMs)) }
            .onFailure { Log.w(TAG, "could not schedule Smart downloads: ${it.message}") }
    }

    /** Schedules the background job (replacing a pending one), after [delayMs] at the earliest. */
    fun schedule(delayMs: Long = 0) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching { scheduler.schedule(jobInfo(context, wifiOnly(), delayMs)) }
            .onFailure { Log.w(TAG, "could not schedule the download job: ${it.message}") }
    }

    /**
     * "Add lyrics to downloaded songs": [JOB_LYRICS_RETAG], persisted, once the phone has a network, after [delayMs] at the earliest.
     * Scheduling it again while it waits changes nothing but the delay.
     */
    fun scheduleLyricsRetag(delayMs: Long = 0) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        runCatching { scheduler.schedule(lyricsRetagJob(context, delayMs)) }
            .onFailure { Log.w(TAG, "could not schedule adding lyrics: ${it.message}") }
    }

    companion object {
        private const val TAG = "OM/Download"

        /** The job that carries on downloads after a kill, a time limit or a wait for the network. */
        const val JOB_RESUME = 0x0D12

        /** Smart downloads' periodic job. */
        const val JOB_SMART = 0x0D13

        /** Smart downloads once (Update now, the catch-up at start, an ask's Download). */
        const val JOB_SMART_NOW = 0x0D14

        /** Smart downloads' queued songs, fetched on Wi-Fi while charging (no new plan). */
        const val JOB_SMART_DRAIN = 0x0D15

        /** Lyrics written into songs downloaded before they were saved with them (Settings > Lyrics). */
        const val JOB_LYRICS_RETAG = 0x0D16

        /** The jobs that fetch Smart downloads' own songs. */
        val SMART_JOBS = setOf(JOB_SMART, JOB_SMART_NOW, JOB_SMART_DRAIN)

        /** The extra of [JOB_SMART_NOW] naming the playlist the listener allowed. */
        const val EXTRA_APPROVED = "approved_collection"

        const val SMART_PERIOD_MS = 12L * 60 * 60 * 1000
        const val SMART_FLEX_MS = 4L * 60 * 60 * 1000

        fun smartJob(context: Context): JobInfo =
            JobInfo.Builder(JOB_SMART, ComponentName(context, DownloadJobService::class.java))
                .setPersisted(true)
                .setPeriodic(SMART_PERIOD_MS, SMART_FLEX_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(true)
                .setRequiresStorageNotLow(true)
                .build()

        fun smartNowJob(context: Context, approved: String?, needsCharging: Boolean): JobInfo =
            JobInfo.Builder(JOB_SMART_NOW, ComponentName(context, DownloadJobService::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(needsCharging)
                .setRequiresStorageNotLow(true)
                .apply { if (approved != null) setExtras(PersistableBundle().apply { putString(EXTRA_APPROVED, approved) }) }
                .build()

        fun smartDrainJob(context: Context, delayMs: Long = 0): JobInfo =
            JobInfo.Builder(JOB_SMART_DRAIN, ComponentName(context, DownloadJobService::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(true)
                .setRequiresStorageNotLow(true)
                .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_LINEAR)
                .apply { if (delayMs > 0) setMinimumLatency(delayMs) }
                .build()

        fun lyricsRetagJob(context: Context, delayMs: Long = 0): JobInfo =
            JobInfo.Builder(JOB_LYRICS_RETAG, ComponentName(context, DownloadJobService::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_LINEAR)
                .apply { if (delayMs > 0) setMinimumLatency(delayMs) }
                .build()

        /** The job's backoff after a failed run. */
        const val BACKOFF_MS = 30_000L

        fun jobInfo(context: Context, wifiOnly: Boolean, delayMs: Long = 0): JobInfo =
            JobInfo.Builder(JOB_RESUME, ComponentName(context, DownloadJobService::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(BACKOFF_MS, JobInfo.BACKOFF_POLICY_LINEAR)
                .apply { if (delayMs > 0) setMinimumLatency(delayMs) }
                .build()
    }
}
