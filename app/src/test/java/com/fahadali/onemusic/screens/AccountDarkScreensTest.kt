package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** YouTube Music sign-in screens (PHONE_NIGHT). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE_NIGHT)
class AccountDarkScreensTest {
    @Test fun onboardingIdle() = AccountScreens.onboardingIdle()
    @Test fun onboardingOffline() = AccountScreens.onboardingOffline()
    @Test fun onboardingFailed() = AccountScreens.onboardingFailed()
    @Test fun onboardingDone() = AccountScreens.onboardingDone()
    @Test fun signInPage() = AccountScreens.signInPage()
    @Test fun signInPick() = AccountScreens.signInPick()
    @Test fun signedOut() = AccountScreens.signedOut()
    @Test fun signedIn() = AccountScreens.signedIn()
    @Test fun signedInOffline() = AccountScreens.signedInOffline()
    @Test fun expired() = AccountScreens.expired()
    @Test fun channelPicker() = AccountScreens.channelPicker()
}
