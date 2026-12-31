package com.fahadali.onemusic.downloads

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.core.app.ServiceCompat
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.download.Downloads
import com.fahadali.onemusic.engine.download.DrainSupervisor
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs downloads the listener asked for, in the foreground (a dataSync service), with the progress notification. Started only from
 * a tap, with the app on screen ([DownloadHost.start]); never from boot or the background job.
 *
 *  - [onStartCommand] puts the service in the foreground first thing ("Preparing downloads"), then lets [DrainSupervisor] drain the
 *    queue; when it runs dry the service leaves the foreground and stops (the newest start id decides, so a tap that came in while
 *    stopping is not stranded). Work left waiting for the network goes to the background job.
 *  - Android 15 and later give a dataSync service 6 hours a day; when they run out [onTimeout] pauses the drain (partials kept, at
 *    most a second), hands the queue to the background job, and stops at once.
 *
 * The scope runs on [Dispatchers.Default]; the drain itself on IO. Nothing here touches the disk or the network on the main thread.
 */
class DownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + workContext)
    private val downloads: Downloads get() = graph.downloads
    private val host: DownloadHost get() = graph.downloadHost
    private lateinit var notifications: DownloadNotifications
    private lateinit var supervisor: DrainSupervisor

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = DownloadNotifications(this, SystemClock::elapsedRealtime)
        notifications.ensureChannel()
        supervisor = DrainSupervisor(
            scope = scope,
            hasWork = { downloads.hasRunnableWork() },
            drainPass = { downloads.drain() },
            reporter = ::report,
            stopService = ::stopFor,
            clearNotification = { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Within seconds of startForegroundService, whatever the intent asks.
        goForeground()
        when (intent?.action) {
            ACTION_CANCEL_ALL -> {
                downloads.cancel(downloads.snapshot.value.jobs.keys)
                supervisor.onStartCommand(startId, drain = false)
                supervisor.cancelAll()
            }
            ACTION_PAUSE_ALL -> {
                supervisor.onStartCommand(startId, drain = false)
                scope.launch {
                    downloads.pauseAll()
                    // The drain finds nothing runnable and ends; with no drain running, stop now.
                    if (!supervisor.running) supervisor.cancelAll()
                }
            }
            else -> supervisor.onStartCommand(startId)
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, DownloadNotifications.PROGRESS_ID, notifications.preparing(), type)
    }

    /** Keeps the progress notification current, at most once a second, while the drain runs. */
    private suspend fun report() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        // A StateFlow keeps only the latest batch, so the pause below drops the states in between.
        downloads.batch.collect { state ->
            notifications.progress(state)?.let { manager.notify(DownloadNotifications.PROGRESS_ID, it) }
            delay(DownloadNotifications.MIN_INTERVAL_MS)
        }
    }

    /** The queue ran dry: out of the foreground, the batch's summary posted, waiting work handed to the job, and stop. */
    private fun stopFor(startId: Int): Boolean {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val manager = getSystemService(NotificationManager::class.java)
        val state = downloads.batch.value
        if (!state.busy) notifications.summary(state)?.let { manager?.notify(DownloadNotifications.SUMMARY_ID, it) }
        handOver()
        return stopSelfResult(startId)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onTimeout(startId: Int) = timedOut(startId)

    override fun onTimeout(startId: Int, fgsType: Int) = timedOut(startId)

    /** What is left queued goes to the job that may fetch it: the listener's to the resume job, Smart downloads' to its own. */
    private fun handOver() {
        val queued = downloads.snapshot.value.jobs.values.filter { it.state == DownloadJob.STATE_QUEUED }
        if (queued.any { it.origin != DownloadOrigin.SMART }) host.schedule()
        if (queued.any { it.origin == DownloadOrigin.SMART } && graph.settings[Keys.SMART_DOWNLOADS]) host.scheduleSmartDrain()
    }

    /**
     * Android's time limit for this service ran out: stop this service's drain (bounded; another host's is not touched), hand over to
     * the jobs, and stop within the seconds allowed.
     */
    private fun timedOut(startId: Int) {
        val pass = supervisor.halt()
        if (pass != null) {
            runBlocking(Dispatchers.Default) {
                withTimeoutOrNull(Downloads.STOP_BOUND_MS + TIMEOUT_SLACK_MS) { downloads.stop(WaitReason.TIME_LIMIT, host = pass) }
            }
            pass.cancel()
        }
        handOver()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PAUSE_ALL = "com.fahadali.onemusic.downloads.PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "com.fahadali.onemusic.downloads.CANCEL_ALL"

        private const val TIMEOUT_SLACK_MS = 200L

        /** Where the drain runs. Tests that look at the moment of a start hold it, so a drain that ends at once can't race them. */
        @VisibleForTesting
        internal var workContext: CoroutineContext = Dispatchers.Default
    }
}
