package com.fahadali.onemusic.screens

import android.app.Activity
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.ui.library.SetAsActivity
import com.fahadali.onemusic.ui.library.list.LibraryMenus
import com.fahadali.onemusic.ui.settings.SettingsActivity
import org.robolectric.Shadows.shadowOf

/** The pages a song's More options open: Set as, and its details. */
object SongPageScreens {

    fun setAs() = page("set-as") { SetAsActivity.intent(Screens.app(), LibraryScreens.songs()[1]) }

    fun details() = page("song-details") {
        // The page is asked for from a screen, as a row's menu does.
        ActivityScenario.launch<SettingsActivity>(SettingsActivity.intent(Screens.app(), SettingsActivity.Page.ABOUT)).use { sc ->
            lateinit var opened: Intent
            sc.onActivity { a ->
                LibraryMenus.details(a, LibraryScreens.songs()[1])
                opened = shadowOf(a).nextStartedActivity
            }
            opened
        }
    }

    private fun page(name: String, intent: () -> Intent) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare()
        LibraryScreens.seedSongs()
        ActivityScenario.launch<Activity>(intent()).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(1500)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }
}
