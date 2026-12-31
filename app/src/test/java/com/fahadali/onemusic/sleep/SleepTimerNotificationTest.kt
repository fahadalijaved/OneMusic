package com.fahadali.onemusic.sleep

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** The timer's notification runs down to the moment the music stops, and its buttons are the timer's. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SleepTimerNotificationTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val timer = app.graph.sleepTimer
    private val host = Proxy.newProxyInstance(ServiceHost::class.java.classLoader, arrayOf(ServiceHost::class.java)) { _, method, _ ->
        if (method.name == "getScope") scope else error("not expected: ${method.name}")
    } as ServiceHost
    private val feature = SleepTimerNotification(app, timer) { PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE) }

    @After
    fun end() {
        timer.cancel()
        scope.cancel()
    }

    @Test
    fun itRunsDownToTheTimersEnd() {
        feature.onAttach(host)
        idle()
        assertEquals(null, posted())
        timer.start(30)
        idle()
        val shown = checkNotNull(posted())
        assertEquals(30 * MINUTE, shown.`when` - System.currentTimeMillis(), 5_000.0)
        assertTrue(shown.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(shown.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        feature.onDetach()
        assertEquals(null, posted())
    }

    @Test
    fun itsButtonsAddTimeAndTurnItOff() {
        feature.onAttach(host)
        timer.start(30)
        SleepTimerReceiver().onReceive(app, Intent(SleepTimerReceiver.MORE))
        idle()
        assertEquals(35 * MINUTE, checkNotNull(posted()).`when` - System.currentTimeMillis(), 5_000.0)
        SleepTimerReceiver().onReceive(app, Intent(SleepTimerReceiver.OFF))
        idle()
        assertEquals(null, timer.deadline.value)
        assertEquals(null, posted())
    }

    @Test
    fun aStopAfterSongsHasNoTimeToShow() {
        feature.onAttach(host)
        timer.startAfterTrack(2)
        idle()
        assertEquals(null, posted())
    }

    private fun assertEquals(expected: Long, actual: Long, within: Double) = assertEquals(expected.toDouble(), actual.toDouble(), within)

    private fun posted(): Notification? = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(SleepTimerNotification.ID)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private companion object {
        const val MINUTE = 60_000L
    }
}
