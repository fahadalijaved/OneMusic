package com.fahadali.onemusic.downloads

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Where downloads run: the foreground service after a tap; the background job when Android refuses it, or when nothing was tapped. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DownloadHostTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before
    fun clear() {
        scheduler.cancelAll()
        while (shadowOf(app).nextStartedService != null) Unit
    }

    private fun pending(): JobInfo? = scheduler.getPendingJob(DownloadHost.JOB_RESUME)

    @Test
    fun `a tap starts the foreground service`() {
        assertTrue(DownloadHost(app) { true }.start())
        val started = shadowOf(app).nextStartedService
        assertNotNull(started)
        assertEquals(ComponentName(app, DownloadService::class.java), started.component)
        assertNull("no job when the service runs", pending())
    }

    @Test
    fun `when Android refuses the service, the job takes over`() {
        val refusing = object : ContextWrapper(app) {
            override fun startForegroundService(service: Intent?) = throw ForegroundServiceStartNotAllowedException("not now")
        }
        assertFalse(DownloadHost(refusing) { true }.start())
        assertNotNull(pending())
    }

    @Test
    fun `an older refusal (IllegalStateException) is handled the same way`() {
        val refusing = object : ContextWrapper(app) {
            override fun startForegroundService(service: Intent?) = throw IllegalStateException("background start")
        }
        assertFalse(DownloadHost(refusing) { false }.start())
        assertNotNull(pending())
    }

    @Test
    fun `the job is persisted, waits for Wi-Fi when set to, and backs off linearly by 30 seconds`() {
        DownloadHost(app) { true }.schedule()
        val job = pending()!!
        assertTrue(job.isPersisted)
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, job.networkType)
        assertEquals(30_000L, job.initialBackoffMillis)
        assertEquals(JobInfo.BACKOFF_POLICY_LINEAR, job.backoffPolicy)
        assertEquals(ComponentName(app, DownloadJobService::class.java), job.service)

        DownloadHost(app) { false }.schedule()
        assertEquals("rescheduling replaces the job", JobInfo.NETWORK_TYPE_ANY, pending()!!.networkType)
        assertEquals(1, scheduler.allPendingJobs.size)
    }

    @Test
    fun `Smart downloads runs every 12 hours on Wi-Fi while charging, persisted, and goes when turned off`() {
        val host = DownloadHost(app, wifiOnly = { true })
        host.followSmart(true)
        val job = scheduler.getPendingJob(DownloadHost.JOB_SMART)!!
        assertTrue(job.isPersisted)
        assertTrue(job.isPeriodic)
        assertEquals(DownloadHost.SMART_PERIOD_MS, job.intervalMillis)
        assertEquals(DownloadHost.SMART_FLEX_MS, job.flexMillis)
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, job.networkType)
        assertTrue(job.isRequireCharging)
        assertTrue(job.isRequireStorageNotLow)
        host.followSmart(false)
        assertNull(scheduler.getPendingJob(DownloadHost.JOB_SMART))
    }

    @Test
    fun `Update now is on Wi-Fi without a charger, and carries the playlist allowed`() {
        val host = DownloadHost(app, wifiOnly = { false })
        host.runSmartNow(approved = "VLPL1", needsCharging = false)
        val job = scheduler.getPendingJob(DownloadHost.JOB_SMART_NOW)!!
        assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, job.networkType)
        assertFalse(job.isRequireCharging)
        assertFalse(job.isPeriodic)
        assertEquals("VLPL1", job.extras.getString(DownloadHost.EXTRA_APPROVED))
        host.runSmartNow(needsCharging = true)
        assertTrue("the catch-up at start waits for a charger", scheduler.getPendingJob(DownloadHost.JOB_SMART_NOW)!!.isRequireCharging)
    }

    @Test
    fun `a job scheduled after a wait starts no sooner than asked`() {
        DownloadHost(app) { false }.schedule(delayMs = 30_000)
        assertEquals(30_000L, pending()!!.minLatencyMillis)
    }
}
