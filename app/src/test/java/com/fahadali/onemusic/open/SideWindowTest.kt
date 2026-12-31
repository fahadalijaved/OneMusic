package com.fahadali.onemusic.open

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.fahadali.onemusic.engine.playback.SideWindow
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.widget.WidgetSettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The music stops when the app is swiped away, not when Android tidies away a window that Recents never showed. */
@RunWith(RobolectricTestRunner::class)
class SideWindowTest {

    private val app: android.app.Application = ApplicationProvider.getApplicationContext()

    private fun removed(screen: Class<*>) = SideWindow.isOne(app, Intent(app, screen))

    @Test
    fun `a widget's settings and the opener of songs are side windows, the app is not`() {
        assertTrue(removed(WidgetSettingsActivity::class.java))
        assertTrue(removed(OpenMusicActivity::class.java))
        assertFalse(removed(MainActivity::class.java))
        assertTrue(SideWindow.isOne(app, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)))
        assertFalse("not known what it was: as before", SideWindow.isOne(app, null))
    }

    @Test
    fun `every window kept out of Recents counts`() {
        val all = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES).activities.orEmpty()
        for (info in all) {
            val hidden = info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0
            assertEquals(info.name, hidden, SideWindow.isOne(app, Intent().setComponent(ComponentName(app, info.name))))
        }
    }
}
