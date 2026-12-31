package com.fahadali.onemusic.engine.playback

import com.fahadali.onemusic.engine.playback.stream.VersionSwapFeature
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Test

/** The service's YouTube Music features: radio and the music-video swap are registered with AutoPlay, each once. */
class OnlineFeaturesTest {

    @Test
    fun radioAndTheVersionSwapAreRegistered() {
        val features = onlineFeatures(SettingsStore(MemoryPrefs()), clearContext = {})
        assertEquals(1, features.count { it is RadioFeature })
        assertEquals(1, features.count { it is VersionSwapFeature })
        assertEquals(1, features.count { it is AutoplayFeature })
    }

    @Test
    fun theRadioCommandIsOneTheAppMaySend() {
        assertEquals(1, SessionCommands.ACTIONS.count { it == SessionCommands.START_RADIO })
        // Only OneMusic itself: not a button other controllers are given.
        assertEquals(false, SessionCommands.START_RADIO in SessionCommands.BUTTON_ACTIONS)
    }
}
