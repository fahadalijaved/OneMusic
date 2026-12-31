package com.fahadali.onemusic.ui.onboarding

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.ui.common.EmptyStateView
import com.fahadali.onemusic.ui.permissions.Permissions
import com.fahadali.onemusic.ui.shell.MainActivity
import com.fahadali.onemusic.ui.shell.MainTab
import com.fahadali.onemusic.ui.shell.TabPageFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The first run: the main screen opens it until it is done; Continue walks Welcome -> Permissions -> YouTube Music and asks for the
 * music permission only on Permissions; a refusal still goes on; notifications are asked only by their own button; Back goes page by
 * page; the page survives folding and unfolding. And the local tabs without the music permission: their Allow button asks again, or opens Android's
 * settings once Android no longer shows its prompt.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.FOLD_COVER)
class OnboardingFlowTest {

    private val device get() = Screens.app().graph.device

    private fun launchOnboarding() =
        ActivityScenario.launch<OnboardingActivity>(Intent(Screens.app(), OnboardingActivity::class.java))

    /** By the app's own clock, which a busy computer moves less than the time that passes: a tap too soon after a page came is not taken. */
    private fun waitForThePage() = shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))

    private fun OnboardingActivity.tapContinue() {
        waitForThePage()
        findViewById<Button>(R.id.onboarding_continue).performClick()
        // Longer than two quick taps: the page that came takes the next one.
        Screens.settle(400)
    }

    @Test
    fun mainScreenOpensTheFirstRunUntilItIsDone() {
        Screens.prepare(onboarded = false)
        val main = Robolectric.buildActivity(MainActivity::class.java).create().get()
        assertTrue("the main screen steps aside", main.isFinishing)
        assertEquals(OnboardingActivity::class.java.name, shadowOf(main).nextStartedActivity?.component?.className)
    }

    @Test
    fun continueAndBackGoPageByPage() {
        Screens.prepare(onboarded = false, musicAccess = false)
        launchOnboarding().use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                assertEquals(OnboardingActivity.WELCOME, a.page)
                a.tapContinue()
                assertEquals(OnboardingActivity.PERMISSIONS, a.page)
                assertNull("Continue on Welcome asks for nothing", shadowOf(a).lastRequestedPermission)
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.onboarding_permissions).visibility)
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(200)
                assertEquals(OnboardingActivity.WELCOME, a.page)
                assertFalse(a.isFinishing)
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(200)
                assertTrue("Back on Welcome leaves", a.isFinishing)
                assertFalse("and the first run shows again next time", device[DeviceKeys.ONBOARDING_DONE])
            }
        }
    }

    @Test
    fun refusingMusicStillOpensTheApp() {
        Screens.prepare(onboarded = false, musicAccess = false)
        launchOnboarding().use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                a.tapContinue()
                a.tapContinue()
                val request = shadowOf(a).lastRequestedPermission
                assertNotNull("Continue on Permissions asks for the music permission", request)
                assertEquals(listOf(Permissions.musicPermission), request!!.requestedPermissions.toList())
                assertFalse("not done before Android answers", device[DeviceKeys.ONBOARDING_DONE])
                @Suppress("DEPRECATION")
                a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
                Screens.settle(200)
                assertFalse("one quiet refusal: the prompt can still show", device[DeviceKeys.MUSIC_ACCESS.refusedForGood])
                assertEquals(1, device[DeviceKeys.MUSIC_ACCESS.quietRefusals])
                assertEquals("the YouTube Music page follows", OnboardingActivity.SIGN_IN, a.page)
                assertFalse(device[DeviceKeys.ONBOARDING_DONE])
                a.findViewById<Button>(R.id.onboarding_not_now).performClick()
                assertTrue(device[DeviceKeys.ONBOARDING_DONE])
                assertEquals(MainActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
                assertTrue(a.isFinishing)
            }
        }
    }

    @Test
    fun aQuickSecondTapDoesNotAskBeforeThePageIsShown() {
        Screens.prepare(onboarded = false, musicAccess = false)
        launchOnboarding().use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                waitForThePage()
                val next = a.findViewById<Button>(R.id.onboarding_continue)
                next.performClick()
                next.performClick()
                assertEquals(OnboardingActivity.PERMISSIONS, a.page)
                assertNull("the second tap belonged to the page before: no prompt", shadowOf(a).lastRequestedPermission)
                Screens.settle(1000)
                waitForThePage()
                next.performClick()
                assertNotNull("once the page is shown, Continue asks", shadowOf(a).lastRequestedPermission)
            }
        }
    }

    @Test
    fun musicAlreadyAllowedGoesStraightToYouTubeMusic() {
        Screens.prepare(onboarded = false, musicAccess = true)
        launchOnboarding().use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                a.tapContinue()
                a.tapContinue()
                assertNull(shadowOf(a).lastRequestedPermission)
                assertEquals(OnboardingActivity.SIGN_IN, a.page)
                a.findViewById<Button>(R.id.onboarding_skip).performClick()
                assertTrue("Skip opens the app signed out", device[DeviceKeys.ONBOARDING_DONE])
                assertEquals(MainActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
            }
        }
    }

    @Test
    fun notificationsAreAskedOnlyByTheirButton() {
        Screens.prepare(onboarded = false, musicAccess = false)
        launchOnboarding().use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                a.tapContinue()
                val allow = a.findViewById<View>(R.id.permission_notifications).findViewById<Button>(R.id.permission_action)
                assertEquals(View.VISIBLE, allow.visibility)
                assertEquals(a.getString(R.string.action_allow), allow.text.toString())
                allow.performClick()
                assertEquals(
                    listOf(Manifest.permission.POST_NOTIFICATIONS),
                    shadowOf(a).lastRequestedPermission?.requestedPermissions?.toList(),
                )
                assertFalse(device[DeviceKeys.NOTIFICATIONS.askedWithReason])
                assertFalse(device[DeviceKeys.ONBOARDING_DONE])
                // The required row has no button: Continue asks for it.
                val musicButton = a.findViewById<View>(R.id.permission_music).findViewById<Button>(R.id.permission_action)
                assertEquals(View.GONE, musicButton.visibility)
            }
        }
    }

    @Test
    fun unfoldingAndFoldingKeepThePage() {
        Screens.prepare(onboarded = false, musicAccess = false)
        launchOnboarding().use { sc ->
            sc.onActivity { a ->
                Screens.settle(300)
                a.tapContinue()
            }
            RuntimeEnvironment.setQualifiers(Screens.UNFOLDED)
            sc.recreate()
            sc.onActivity { a ->
                Screens.settle(300)
                assertEquals(OnboardingActivity.PERMISSIONS, a.page)
                assertEquals(View.VISIBLE, a.findViewById<View>(R.id.onboarding_permissions).visibility)
                assertEquals(View.GONE, a.findViewById<View>(R.id.onboarding_welcome).visibility)
            }
            RuntimeEnvironment.setQualifiers(Screens.FOLD_COVER)
            sc.recreate()
            sc.onActivity { a ->
                Screens.settle(300)
                assertEquals(OnboardingActivity.PERMISSIONS, a.page)
                a.onBackPressedDispatcher.onBackPressed()
                Screens.settle(200)
                assertEquals(OnboardingActivity.WELCOME, a.page)
            }
        }
    }

    private fun MainActivity.emptyState(tab: MainTab): EmptyStateView =
        supportFragmentManager.fragments.filterIsInstance<TabPageFragment>().first { it.tab == tab }
            .requireView().findViewById(R.id.page_empty)

    @Test
    fun localTabsAskForMusicAndFollowTheAnswer() {
        Screens.prepare(musicAccess = false)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                a.selectTab(MainTab.TRACKS)
                Screens.settle(500)
                val tracks = a.emptyState(MainTab.TRACKS)
                assertEquals(a.getString(R.string.action_allow), tracks.actionLabel?.toString())
                assertTrue(tracks.contentDescription.startsWith(a.getString(R.string.music_access_title)))
                assertTrue(tracks.performAction())
                val request = shadowOf(a).lastRequestedPermission
                assertEquals(listOf(Permissions.musicPermission), request?.requestedPermissions?.toList())

                shadowOf(Screens.app()).grantPermissions(Permissions.musicPermission)
                @Suppress("DEPRECATION")
                a.onRequestPermissionsResult(request!!.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
                Screens.settle(300)
                assertNull("allowed: the tab's own empty state", tracks.actionLabel)
                assertTrue(tracks.contentDescription.startsWith(a.getString(MainTab.TRACKS.emptyTitleRes)))
            }
        }
    }

    @Test
    fun otherTabsDoNotNeedMusic() {
        Screens.prepare(musicAccess = false)
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                a.selectTab(MainTab.FAVORITES)
                Screens.settle(500)
                assertNull(a.emptyState(MainTab.FAVORITES).actionLabel)
            }
        }
    }

    @Test
    fun refusedForGoodOpensAndroidSettings() {
        Screens.prepare(musicAccess = false)
        device[DeviceKeys.MUSIC_ACCESS.refusedForGood] = true
        ActivityScenario.launch<MainActivity>(Intent(Screens.app(), MainActivity::class.java)).use { sc ->
            sc.onActivity { a ->
                Screens.settle(500)
                a.selectTab(MainTab.ALBUMS)
                Screens.settle(500)
                val albums = a.emptyState(MainTab.ALBUMS)
                assertEquals(a.getString(R.string.action_open_settings), albums.actionLabel?.toString())
                assertTrue(albums.performAction())
                assertNull("no prompt", shadowOf(a).lastRequestedPermission)
                assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(a).nextStartedActivity?.action)
            }
        }
    }
}
