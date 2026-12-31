package com.fahadali.onemusic.downloads

import android.app.Application
import android.app.job.JobScheduler
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.download.DownloadJob
import com.fahadali.onemusic.engine.download.DownloadOrigin
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The background job: it drains what it may, always finishes, asks again later for work still waiting, and never starts the
 * foreground service. Android stopping it pauses the drain with the partials kept.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DownloadJobServiceTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before
    fun clear() {
        scheduler.cancelAll()
    }

    @Test
    fun `with nothing queued the job finishes and asks for nothing more`() {
        val service = Robolectric.buildService(DownloadJobService::class.java).create().get()
        assertTrue("running in the background", service.onStartJob(jobParameters()))
        runBlocking { withTimeout(WAIT_MS) { service.running!!.join() } }
        assertTrue(shadowOf(service).isJobFinished)
        assertFalse(shadowOf(service).isRescheduleNeeded)
        assertNull(scheduler.getPendingJob(DownloadHost.JOB_RESUME))
        assertNull("never the foreground service", shadowOf(app).nextStartedService)
    }

    @Test
    fun `work held by the network finishes the job and schedules it again`() {
        val graph = app.graph
        graph.runtime[NETWORK_STATE] = NetworkState.METERED
        graph.settings[Keys.DOWNLOAD_WIFI_ONLY] = true
        // Asked for with no host behind it (a tap would start the service; that is DownloadHostTest's).
        graph.downloads.onWork = {}
        graph.downloads.download(listOf(Song("dQw4w9WgXcQ", "Song", "Artist", null)))
        runBlocking { withTimeout(WAIT_MS) { graph.downloads.snapshot.first { "dQw4w9WgXcQ" in it.jobs } } }

        // The app's own look at its downloads at start hands the song over too, once and without a delay: when that lands after the
        // job's own request, the job is run once more, with nothing left to come between.
        fun askedAgainAfter(): Long {
            scheduler.cancelAll()
            val service = Robolectric.buildService(DownloadJobService::class.java).create().get()
            service.onStartJob(jobParameters())
            runBlocking { withTimeout(WAIT_MS) { service.running!!.join() } }
            assertTrue(shadowOf(service).isJobFinished)
            val again = scheduler.getPendingJob(DownloadHost.JOB_RESUME)
            assertNotNull(again)
            return again!!.minLatencyMillis
        }
        val delay = askedAgainAfter().takeIf { it > 0 } ?: askedAgainAfter()
        assertEquals(DownloadJobService.RESCHEDULE_DELAY_MS, delay)
        assertNull("never the foreground service", shadowOf(app).nextStartedService)
    }

    @Test
    fun `a stop from Android with no drain of its own touches nothing and asks to run again`() {
        val service = Robolectric.buildService(DownloadJobService::class.java).create().get()
        assertTrue(service.onStopJob(jobParameters()))
        // Nothing of this job's was draining: the rows are not told a job stopped (another host's drain, if any, goes on).
        assertNull(app.graph.downloads.stoppedFor.value)
    }

    @Test
    fun `the resume job leaves Smart downloads songs queued for Smart downloads' own job`() {
        val graph = app.graph
        graph.runtime[NETWORK_STATE] = NetworkState.UNMETERED
        graph.settings[Keys.SMART_DOWNLOADS] = true
        graph.downloads.onWork = {}
        graph.downloads.download(listOf(Song("dQw4w9WgXcQ", "Song", "Artist", null)), origin = DownloadOrigin.SMART, host = false)
        runBlocking { withTimeout(WAIT_MS) { graph.downloads.snapshot.first { "dQw4w9WgXcQ" in it.jobs } } }
        scheduler.cancelAll()

        val service = Robolectric.buildService(DownloadJobService::class.java).create().get()
        service.onStartJob(jobParameters())
        runBlocking { withTimeout(WAIT_MS) { service.running!!.join() } }
        assertTrue(shadowOf(service).isJobFinished)
        assertEquals(DownloadJob.STATE_QUEUED, graph.downloads.snapshot.value.jobs.getValue("dQw4w9WgXcQ").state)
        assertNull("not the resume job again: it would only leave it again", scheduler.getPendingJob(DownloadHost.JOB_RESUME))
        val smart = scheduler.getPendingJob(DownloadHost.JOB_SMART_DRAIN)
        assertNotNull(smart)
        assertTrue("charging", smart!!.isRequireCharging)
        assertEquals(android.app.job.JobInfo.NETWORK_TYPE_UNMETERED, smart.networkType)
        graph.settings[Keys.SMART_DOWNLOADS] = false
    }

    @Test
    fun `the Smart downloads job works out what to keep, drains, finishes, and never starts the service`() {
        val graph = app.graph
        graph.runtime[NETWORK_STATE] = NetworkState.OFFLINE
        graph.downloads.onWork = {}
        graph.settings[Keys.SMART_DOWNLOADS] = true
        val service = Robolectric.buildService(DownloadJobService::class.java).create().get()
        assertTrue(service.onStartJob(jobParameters(DownloadHost.JOB_SMART)))
        runBlocking { withTimeout(WAIT_MS) { service.runOf(DownloadHost.JOB_SMART)?.join() } }
        assertTrue(shadowOf(service).isJobFinished)
        assertNull("never the foreground service", shadowOf(app).nextStartedService)
        graph.settings[Keys.SMART_DOWNLOADS] = false
    }

    @Test
    fun `a stop of the periodic Smart downloads job leaves it to come round again`() {
        val service = Robolectric.buildService(DownloadJobService::class.java).create().get()
        assertFalse(service.onStopJob(jobParameters(DownloadHost.JOB_SMART)))
        assertTrue(service.onStopJob(jobParameters(DownloadHost.JOB_SMART_NOW)))
    }

    private companion object {
        const val WAIT_MS = 20_000L
    }
}
