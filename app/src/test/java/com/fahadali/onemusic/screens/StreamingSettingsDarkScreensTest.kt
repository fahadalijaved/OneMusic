package com.fahadali.onemusic.screens

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Audio quality and the song cache rows of Storage and data (PHONE_NIGHT). Pictures: app/build/screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = Screens.PHONE_NIGHT)
class StreamingSettingsDarkScreensTest {
    @Test fun audioQuality() = SettingsScreens.audioQuality()
    @Test fun audioQualityEnd() = SettingsScreens.audioQualityEnd()
    @Test fun sleepTimer() = SettingsScreens.sleepTimer()
    @Test fun togetherNone() = SettingsScreens.togetherNone()
    @Test fun togetherHost() = SettingsScreens.togetherHost()
    @Test fun sleepTimerLength() = SettingsScreens.sleepTimerLength()
    @Test fun audioQualityPremium() = SettingsScreens.audioQualityPremium()
    @Test fun storage() = SettingsScreens.storage()
    @Test fun storageCacheLimit() = SettingsScreens.storageCacheLimit()
    @Test fun storageClearConfirm() = SettingsScreens.storageClearConfirm()
    @Test fun storageClearing() = SettingsScreens.storageClearing()
    @Test fun settings() = SettingsScreens.settings()
}
