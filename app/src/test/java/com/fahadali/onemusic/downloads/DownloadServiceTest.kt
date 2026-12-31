package com.fahadali.onemusic.downloads

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.runtime.NETWORK_STATE
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.graph
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The download service: in the foreground at once, on its own quiet channel; when Android's time limit for it runs out it pauses
 * (partials kept), hands the queue to the background job, and stops.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DownloadServiceTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before
    fun clear() = scheduler.cancelAll()

    private companion object {
        const val WAIT_MS = 20_000L
    }

    @Test
    fun `a start goes into the foreground first thing, on the downloads channel`() {
        // The drain is held: with nothing queued it would end at once and leave the foreground on its own thread, racing the reads below.
        DownloadService.workContext = Executor { }.asCoroutineDispatcher()
        val controller = try {
            Robolectric.buildService(DownloadService::class.java, Intent(app, DownloadService::class.java)).create()
        } finally {
            DownloadService.workContext = Dispatchers.Default
        }
        controller.startCommand(0, 1)
        val shadow = shadowOf(controller.get())
        val notification = shadow.lastForegroundNotification
        assertNotNull(notification)
        assertEquals(DownloadNotifications.PROGRESS_ID, shadow.lastForegroundNotificationId)
        assertEquals(DownloadNotifications.CHANNEL_ID, notification.channelId)
        val channel = app.getSystemService(NotificationManager::class.java).getNotificationChannel(DownloadNotifications.CHANNEL_ID)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    /** A song asked for, held by Wi-Fi only on mobile data, with no host started for it. */
    private fun queueHeldSong() {
        val graph = app.graph
        graph.runtime[NETWORK_STATE] = NetworkState.METERED
        graph.settings[Keys.DOWNLOAD_WIFI_ONLY] = true
        graph.downloads.onWork = {}
        graph.downloads.download(listOf(Song("dQw4w9WgXcQ", "Song", "Artist", null)))
        runBlocking { withTimeout(WAIT_MS) { graph.downloads.snapshot.first { "dQw4w9WgXcQ" in it.jobs } } }
        scheduler.cancelAll()
    }

    @Test
    fun `the time limit stops its own drain, hands over to the job and stops`() {
        queueHeldSong()
        val controller = Robolectric.buildService(DownloadService::class.java).create()
        controller.startCommand(0, 1)
        val service = controller.get()
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val shadow = shadowOf(service)
        assertTrue("out of the foreground", shadow.isForegroundStopped)
        assertTrue("stopped", shadow.isStoppedBySelf)
        assertNotNull("the job carries on", scheduler.getPendingJob(DownloadHost.JOB_RESUME))
    }

    @Test
    fun `the older time limit callback does the same`() {
        queueHeldSong()
        val controller = Robolectric.buildService(DownloadService::class.java).create()
        controller.startCommand(0, 1)
        @Suppress("DEPRECATION")
        controller.get().onTimeout(1)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertNotNull(scheduler.getPendingJob(DownloadHost.JOB_RESUME))
    }
}
