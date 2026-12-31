package com.fahadali.onemusic.downloads

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.download.DownloadBatch
import com.fahadali.onemusic.engine.download.DownloadFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The downloads' notifications: a quiet channel, the progress at most once a second (on a fake clock), and the end of a batch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class DownloadNotificationTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var now = 10_000L
    private val notifications = DownloadNotifications(context) { now }

    private fun batch(block: DownloadBatch.() -> Unit) = DownloadBatch().apply(block).state.value

    @Test
    fun `the channel is low importance and has its own id`() {
        notifications.ensureChannel()
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(DownloadNotifications.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals("onemusic_downloads", channel.id)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals("Downloads", channel.name)
    }

    @Test
    fun `progress says which song of how many, and how far`() {
        val state = batch {
            (1..12).forEach { queued("id$it", "Song $it") }
            done("id1")
            done("id2")
            running("id3", 18L * 1024 * 1024, 40L * 1024 * 1024)
        }
        val n = notifications.progress(state)!!
        assertEquals("Downloading 3 of 12", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("20% · 18.0 of 40.0 MB", n.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(listOf("Pause all", "Cancel"), n.actions.map { it.title.toString() })
        assertTrue("only alert once", n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(DownloadNotifications.CHANNEL_ID, n.channelId)
    }

    @Test
    fun `progress changes at most once a second, but a song finishing shows at once`() {
        var state = batch {
            queued("a", "A")
            queued("b", "B")
            running("a", 100, 1_000)
        }
        assertNotNull(notifications.progress(state))
        now += 400
        assertNull("bytes alone within the second", notifications.progress(state))
        now += 599
        assertNull(notifications.progress(state))
        now += 1
        assertNotNull("a second later", notifications.progress(state))

        state = batch {
            queued("a", "A")
            queued("b", "B")
            done("a")
        }
        assertNotNull("the count changed", notifications.progress(state))
    }

    @Test
    fun `the percentage alone while the sizes are not known`() {
        assertEquals("45%", notifications.textFor(45, 0, 0))
        assertEquals("45% · 18.0 of 40.0 MB", notifications.textFor(45, 18L * 1024 * 1024, 40L * 1024 * 1024))
    }

    @Test
    fun `a batch ends with what it did`() {
        val done = batch { (1..12).forEach { queued("id$it", "S"); done("id$it") } }
        assertEquals("12 songs downloaded", notifications.summary(done)!!.extras.getString(Notification.EXTRA_TITLE))
        val one = batch { queued("a", "A"); done("a") }
        assertEquals("1 song downloaded", notifications.summary(one)!!.extras.getString(Notification.EXTRA_TITLE))
        val failed = batch { queued("a", "A"); queued("b", "B"); done("a"); failed("b", DownloadFailure.NETWORK) }
        assertEquals("1 download failed", notifications.summary(failed)!!.extras.getString(Notification.EXTRA_TITLE))
        assertNull(notifications.summary(batch { }))
    }
}
