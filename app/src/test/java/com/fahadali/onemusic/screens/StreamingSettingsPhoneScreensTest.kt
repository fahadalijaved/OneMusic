package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Audio quality and the song cache rows of Storage and data (PHONE). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class StreamingSettingsPhoneScreensTest {
    @Test fun audioQuality() = SettingsScreens.audioQuality()
    @Test fun audioQualityEnd() = SettingsScreens.audioQualityEnd()
    @Test fun sleepTimer() = SettingsScreens.sleepTimer()
    @Test fun togetherNoServer() = SettingsScreens.togetherNoServer()
    @Test fun togetherNone() = SettingsScreens.togetherNone()
    @Test fun togetherJoin() = SettingsScreens.togetherJoin()
    @Test fun togetherHost() = SettingsScreens.togetherHost()
    @Test fun togetherAlone() = SettingsScreens.togetherAlone()
    @Test fun togetherGuest() = SettingsScreens.togetherGuest()
    @Test fun sleepTimerLength() = SettingsScreens.sleepTimerLength()
    @Test fun audioQualityPremium() = SettingsScreens.audioQualityPremium()
    @Test fun storage() = SettingsScreens.storage()
    @Test fun storageCacheLimit() = SettingsScreens.storageCacheLimit()
    @Test fun storageClearConfirm() = SettingsScreens.storageClearConfirm()
    @Test fun storageClearing() = SettingsScreens.storageClearing()
    @Test fun settings() = SettingsScreens.settings()
}
