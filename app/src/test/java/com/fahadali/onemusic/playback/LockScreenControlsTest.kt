package com.fahadali.onemusic.playback

import android.app.Notification
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.OneMusicApp
import com.fahadali.onemusic.engine.playback.LockScreenNotifications
import com.fahadali.onemusic.engine.playback.PlaybackService
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings > Lock-screen controls: the playback notification is public on a locked phone while on, secret while off, later versions of it too. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LockScreenControlsTest {

    private val app = ApplicationProvider.getApplicationContext<OneMusicApp>()

    /** Makes plain notifications, and a later one through the callback (as a cover loaded after the first does). */
    private class Plain(private val app: OneMusicApp) : MediaNotification.Provider {
        var later: MediaNotification.Provider.Callback? = null

        fun make() = MediaNotification(1, Notification.Builder(app, "playback").setContentTitle("Song").build())

        override fun createNotification(
            mediaSession: MediaSession,
            mediaButtonPreferences: ImmutableList<CommandButton>,
            actionFactory: MediaNotification.ActionFactory,
            onNotificationChangedCallback: MediaNotification.Provider.Callback,
        ): MediaNotification {
            later = onNotificationChangedCallback
            return make()
        }

        override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle) = false
        override fun getNotificationChannelInfo() = MediaNotification.Provider.NotificationChannelInfo("playback", "Playback")
    }

    @Test
    fun theNotificationIsSecretOnALockedPhoneWhileTheSettingIsOff() {
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        shadowOf(Looper.getMainLooper()).idle()
        val info = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            app.packageName, 0, 0, MediaLibraryInfo.VERSION_INT, MediaLibraryInfo.VERSION_INT, true, Bundle.EMPTY, true,
        )
        val session = checkNotNull(controller.get().onGetSession(info))
        var shown = true
        val inner = Plain(app)
        val provider = LockScreenNotifications(inner) { shown }
        val factory = object : MediaNotification.ActionFactory {
            override fun createMediaAction(s: MediaSession, icon: androidx.core.graphics.drawable.IconCompat, title: CharSequence, command: Int) =
                throw UnsupportedOperationException()
            override fun createCustomAction(s: MediaSession, icon: androidx.core.graphics.drawable.IconCompat, title: CharSequence, action: String, extras: Bundle) =
                throw UnsupportedOperationException()
            override fun createCustomActionFromCustomCommandButton(s: MediaSession, button: CommandButton) = throw UnsupportedOperationException()
            override fun createMediaActionPendingIntent(s: MediaSession, command: Int) = throw UnsupportedOperationException()
        }
        val posted = ArrayList<MediaNotification>()
        val first = provider.createNotification(session, ImmutableList.of(), factory) { posted += it }
        assertEquals(Notification.VISIBILITY_PUBLIC, first.notification.visibility)

        shown = false
        assertEquals(Notification.VISIBILITY_SECRET, provider.createNotification(session, ImmutableList.of(), factory) { posted += it }.notification.visibility)
        inner.later!!.onNotificationChanged(inner.make())
        assertEquals("a later version follows the setting too", Notification.VISIBILITY_SECRET, posted.single().notification.visibility)
        controller.destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }
}
