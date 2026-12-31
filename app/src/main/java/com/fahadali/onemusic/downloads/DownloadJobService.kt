package com.fahadali.onemusic.downloads

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.download.WaitReason
import com.fahadali.onemusic.engine.download.tag.LyricsRetag
import com.fahadali.onemusic.engine.runtime.OFFLINE_REASON
import com.fahadali.onemusic.engine.runtime.OfflineReason
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The background jobs: Smart downloads ([DownloadHost.JOB_SMART], [DownloadHost.JOB_SMART_NOW]) works out what to keep downloaded,
 * and every job ([DownloadHost.JOB_RESUME] too) drains the download queue within the window Android gives it, after a kill, a reboot
 * (the job is persisted), the foreground service's time limit, or a wait for the network. Only Smart downloads' jobs
 * ([DownloadHost.SMART_JOBS]) fetch Smart downloads' own songs; the resume job leaves them queued for those.
 *
 * It never starts the foreground service. Every path ends in `jobFinished` (Android 16 stops jobs that never finish); work still
 * waiting when it ends is scheduled again, a little later, so a network Android calls usable and OneMusic does not (a captive portal)
 * cannot spin it. [onStopJob] (the window ended) stops this run's drain, when it is the one draining, with every partial kept, and
 * asks to run again; a drain of another host (the foreground service after a tap) goes on.
 */
class DownloadJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The latest run per job id (Smart downloads and the resume job can both be running; tests join them). */
    private val runs = ConcurrentHashMap<Int, Job>()

    /**
     * The runs Android stopped ([onStopJob]): they are not finished by us then. By run, not by job id: a job scheduled again while it
     * runs is stopped and started anew under the same id, and the old run's end must not finish (or reschedule over) the new one.
     */
    private val stopped = ConcurrentHashMap.newKeySet<Job>()

    /** The drain of the resume job (tests). */
    @VisibleForTesting
    internal val running: Job? get() = runs[DownloadHost.JOB_RESUME]

    /** The run of job [id] (tests). */
    @VisibleForTesting
    internal fun runOf(id: Int): Job? = runs[id]

    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.jobId
        if (id == DownloadHost.JOB_LYRICS_RETAG) return startRetag(params)
        val downloads = graph.downloads
        val smart = id in DownloadHost.SMART_JOBS
        val run = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]!!
            try {
                // Smart downloads first works out what to keep (its downloads are queued with no host), then drains with its songs.
                if (id == DownloadHost.JOB_SMART || id == DownloadHost.JOB_SMART_NOW) {
                    graph.smartDownloads.run(approved = params.extras?.getString(DownloadHost.EXTRA_APPROVED))
                }
                downloads.drain(smartHost = smart)
            } catch (e: CancellationException) {
                // Stopped by Android (below): finished by the system then.
            } catch (e: Throwable) {
                Log.w(TAG, "the download job's drain failed: ${e::class.simpleName}")
            } finally {
                val wasStopped = stopped.remove(self)
                if (!wasStopped) jobFinished(params, false)
                handOver(id, wasStopped)
            }
        }
        runs[id] = run
        run.start()
        return true
    }

    /**
     * What this run of job [id] leaves queued goes to the job that may fetch it: the listener's songs to the resume job (not in Offline
     * mode: turning it off asks for a host itself), Smart downloads' to its drain job, on Wi-Fi while charging. A stopped run is asked
     * again by Android, but the periodic Smart downloads job is not.
     */
    private fun handOver(id: Int, wasStopped: Boolean) {
        val queued = graph.downloads.snapshot.value.jobs.values.filter { it.state == DownloadJob.STATE_QUEUED }
        val host = graph.downloadHost
        if (!wasStopped) {
            val waiting = queued.any { it.origin != DownloadOrigin.SMART }
            if (waiting && graph.runtime[OFFLINE_REASON] != OfflineReason.OFFLINE_MODE) host.schedule(RESCHEDULE_DELAY_MS)
        }
        val smartLeft = queued.any { it.origin == DownloadOrigin.SMART } && graph.settings[Keys.SMART_DOWNLOADS]
        if (smartLeft && (!wasStopped || id == DownloadHost.JOB_SMART)) host.scheduleSmartDrain(RESCHEDULE_DELAY_MS)
    }

    /**
     * "Add lyrics to downloaded songs": one pass, the cursor kept after every song. While a download drain holds the queue it stops
     * and asks to run again a little later.
     */
    private fun startRetag(params: JobParameters): Boolean {
        val id = params.jobId
        val run = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]!!
            var again = false
            try {
                again = graph.lyricsRetag.run() == LyricsRetag.Outcome.WAITING
            } catch (e: CancellationException) {
                // Stopped by Android: finished by the system, and asked for again (onStopJob).
            } catch (e: Throwable) {
                Log.w(TAG, "adding lyrics failed: ${e::class.simpleName}")
            } finally {
                if (!stopped.remove(self)) {
                    jobFinished(params, false)
                    if (again) graph.downloadHost.scheduleLyricsRetag(RESCHEDULE_DELAY_MS)
                }
            }
        }
        runs[id] = run
        run.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val id = params.jobId
        if (id == DownloadHost.JOB_LYRICS_RETAG) {
            runs[id]?.takeIf { it.isActive }?.let { run ->
                stopped.add(run)
                run.cancel()
            }
            return true
        }
        val run = runs[id]
        if (run != null && run.isActive) {
            stopped.add(run)
            scope.launch {
                // Only this run's drain stops; a run still waiting its turn behind another host's has nothing to stop but itself.
                graph.downloads.stop(WaitReason.JOB_STOPPED, host = run)
                run.cancel()
            }
        }
        // The periodic Smart downloads job comes round again by itself; the others ask to run again.
        return id != DownloadHost.JOB_SMART
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OM/Download"

        /** How soon a job that left work waiting may run again. */
        const val RESCHEDULE_DELAY_MS = 30_000L
    }
}
