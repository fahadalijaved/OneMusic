package com.fahadali.onemusic.engine.playback

import androidx.media3.common.Player
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatPersistenceTest {

    @Test
    fun everyRepeatChangeIsStored() {
        val settings = SettingsStore(MemoryPrefs())
        val persistence = RepeatPersistence(settings)
        assertEquals(Player.REPEAT_MODE_OFF, settings[Keys.REPEAT_MODE])

        persistence.onRepeatModeChanged(Player.REPEAT_MODE_ALL)
        assertEquals(Player.REPEAT_MODE_ALL, settings[Keys.REPEAT_MODE])

        persistence.onRepeatModeChanged(Player.REPEAT_MODE_ONE)
        assertEquals(Player.REPEAT_MODE_ONE, settings[Keys.REPEAT_MODE])
    }

    @Test
    fun aNewDeckStartsWithTheStoredRepeat() {
        val prefs = MemoryPrefs()
        RepeatPersistence(SettingsStore(prefs)).onRepeatModeChanged(Player.REPEAT_MODE_ONE)

        // The next start reads the same file again.
        val log = mutableListOf<String>()
        val deck = RecordingPlayers.exoPlayer(log, "deck", mapOf("getPlaybackParameters" to null))
        PlayerFactory.applySettings(deck, SettingsStore(prefs))

        assertTrue(log.toString(), "deck.setRepeatMode(${Player.REPEAT_MODE_ONE})" in log)
        // The app shuffles the queue itself: the deck's own shuffle stays off.
        assertTrue(log.toString(), "deck.setShuffleModeEnabled(false)" in log)
    }

    @Test
    fun repeatCyclesOffAllOne() {
        assertEquals(Player.REPEAT_MODE_ALL, nextRepeatMode(Player.REPEAT_MODE_OFF))
        assertEquals(Player.REPEAT_MODE_ONE, nextRepeatMode(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_OFF, nextRepeatMode(Player.REPEAT_MODE_ONE))
    }
}
