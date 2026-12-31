package com.fahadali.onemusic.ui.player.lyrics

import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.ui.library.MemoryPrefs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which settings writes look the lyrics up again: the sources turned on and their order, nothing else. Final counts only. */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsSettingChangesTest {

    @Test
    fun reorderingOrSwitchingSourcesLooksAgainButOtherSettingsDoNot() = runTest {
        val settings = SettingsStore(MemoryPrefs())
        var changes = 0
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            lyricsSourceChanges(settings).collect { changes++ }
        }

        settings[Keys.LYRICS_SOURCES] = listOf(LyricsSource.LRCLIB.word, LyricsSource.YOUTUBE_MUSIC.word) // reordered
        settings[Keys.LYRICS_SOURCES] = listOf(LyricsSource.LRCLIB.word, LyricsSource.YOUTUBE_MUSIC.word, LyricsSource.KUGOU.word) // one on
        settings[Keys.LYRICS_SOURCES] = listOf(LyricsSource.LRCLIB.word, LyricsSource.YOUTUBE_MUSIC.word, LyricsSource.KUGOU.word) // unchanged
        settings[Keys.LYRICS_BLUR] = false
        settings[Keys.LYRICS_OFFSET_MS] = 200
        settings[Keys.LYRICS_IN_DOWNLOADS] = false

        // The first value, then the two real changes.
        assertEquals(3, changes)
        job.cancel()
    }
}
