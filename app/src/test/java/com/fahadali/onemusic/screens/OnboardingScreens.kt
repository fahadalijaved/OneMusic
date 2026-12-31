package com.fahadali.onemusic.screens

import android.Manifest
import android.content.Intent
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import com.fahadali.onemusic.R
import com.fahadali.onemusic.ui.onboarding.OnboardingActivity
import com.fahadali.onemusic.ui.permissions.Permissions
import org.junit.Assert.assertEquals
import org.robolectric.Shadows.shadowOf

/** The first-run pages, shared by the phone, dark and unfolded picture classes. */
object OnboardingScreens {

    /** Page 1. */
    fun welcome() = shot("onboarding-welcome", OnboardingActivity.WELCOME)

    /** Page 2 on a new install: nothing allowed yet. */
    fun permissions() = shot("onboarding-permissions", OnboardingActivity.PERMISSIONS)

    /** Page 2 with both permissions allowed (as after the Allow button and Android's prompt). */
    fun permissionsAllowed() = shot("onboarding-permissions-allowed", OnboardingActivity.PERMISSIONS) {
        shadowOf(Screens.app()).grantPermissions(Permissions.musicPermission, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun shot(name: String, page: Int, seed: () -> Unit = {}) {
        Screens.watchdog("$name-${Screens.mode()}")
        Screens.prepare(onboarded = false, musicAccess = false)
        seed()
        ActivityScenario.launch<OnboardingActivity>(Intent(Screens.app(), OnboardingActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.systemBars(a)
                Screens.settle(300)
                if (page == OnboardingActivity.PERMISSIONS) a.findViewById<Button>(R.id.onboarding_continue).performClick()
                Screens.settle(800)
                assertEquals(page, a.page)
                println("SCREENS $name: ${Screens.texts(a.window.decorView)}")
                Screens.shot(a, name)
            }
        }
    }
}
