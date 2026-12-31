package com.fahadali.onemusic.releases

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.youtube.releases.Release
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.shell.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** New release alerts: the job goes with the switch; what was found is said once each, with one line over several. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class ReleaseAlertsTest {

    private val app: Context get() = Screens.app()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    private fun release(n: Int, artist: String = "Artist $n") = Release("MPREb_$n", "Album $n", artist, art = null, found = 1_000L * n)

    private fun shown(): Map<String?, Notification> = manager.activeNotifications.associate { it.tag to it.notification }

    private fun Notification.line(key: String): String? = extras.getCharSequence(key)?.toString()

    @Test
    fun `the job is there while the switch is on`() {
        ReleaseAlerts.follow(app, on = true)
        val job = scheduler.getPendingJob(ReleaseAlerts.JOB)
        assertNotNull(job)
        assertTrue("it survives a restart", job!!.isPersisted)
        assertTrue(job.isPeriodic)
        ReleaseAlerts.follow(app, on = false)
        assertNull(scheduler.getPendingJob(ReleaseAlerts.JOB))
    }

    @Test
    fun `one release is one alert that opens its page`() {
        shadowOf(Screens.app()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        runBlocking { ReleaseAlerts.show(app, listOf(release(1))) }
        val only = shown().getValue("MPREb_1")
        assertEquals(1, shown().size)
        assertEquals("Album 1", only.line(Notification.EXTRA_TITLE))
        assertEquals("New from Artist 1", only.line(Notification.EXTRA_TEXT))
        val opens = shadowOf(only.contentIntent).savedIntents
        assertEquals("on the main screen, so Back stays in the app", MainActivity::class.java.name, opens.single().component?.className)
    }

    @Test
    fun `several stand under one line, the first ones on their own`() {
        shadowOf(Screens.app()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val many = (1..ReleaseAlerts.MAX_SHOWN + 2).map { release(it, artist = "Artist ${it / 2}") }
        runBlocking { ReleaseAlerts.show(app, many) }
        val all = shown()
        assertEquals(ReleaseAlerts.MAX_SHOWN + 1, all.size)
        val summary = all.getValue(null)
        assertEquals("${many.size} new releases", summary.line(Notification.EXTRA_TITLE))
        assertEquals("Artist 0, Artist 1, Artist 2, Artist 3, Artist 4", summary.line(Notification.EXTRA_TEXT))
    }

    @Test
    fun `nothing is said when notifications are off`() {
        shadowOf(manager).setNotificationsEnabled(false)
        runBlocking { ReleaseAlerts.show(app, listOf(release(1))) }
        assertTrue(shown().isEmpty())
    }
}
