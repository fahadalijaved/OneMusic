package com.fahadali.onemusic.playback

import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.playback.readsNotifications
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** An island app pauses the music (issue 4): known by its notification access, without the app being visible to this one. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class OtherAppsControlsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun access(listeners: String?) = Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", listeners)

    @Test
    fun anAppWithNotificationAccessMayControlTheMusic() {
        access("com.example.island/com.example.island.Listener:org.watch/.Companion")
        assertTrue(readsNotifications(app, "com.example.island"))
        assertTrue(readsNotifications(app, "org.watch"))
        assertFalse("its name alone is not enough", readsNotifications(app, "com.example.island.fake"))
        assertFalse(readsNotifications(app, "com.example.other"))
    }

    @Test
    fun withoutItNobodyMay() {
        access(null)
        assertFalse(readsNotifications(app, "com.example.island"))
        access("")
        assertFalse(readsNotifications(app, ""))
    }
}
