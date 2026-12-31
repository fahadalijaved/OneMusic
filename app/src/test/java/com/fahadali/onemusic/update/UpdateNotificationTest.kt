package com.fahadali.onemusic.update

import android.Manifest
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.settings.SettingsActivity
import com.fahadali.onemusic.ui.shell.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class UpdateNotificationTest {

    @Test
    fun `after an update what is new opens, with the app under it`() {
        val app = Screens.app()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        UpdateNotification.updated(app, "1.0.0")
        val note = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(UpdateNotification.ID)
        val opens = shadowOf(note.contentIntent).savedIntents.toList()
        assertEquals(listOf(MainActivity::class.java.name, SettingsActivity::class.java.name), opens.map { it.component?.className })
        assertEquals(SettingsActivity.intent(app, SettingsActivity.Page.UPDATE_LAST).extras.toString(), opens.last().extras.toString())
    }
}
