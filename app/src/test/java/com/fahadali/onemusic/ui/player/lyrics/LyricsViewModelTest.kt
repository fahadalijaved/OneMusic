package com.fahadali.onemusic.ui.player.lyrics

import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsCache
import com.fahadali.onemusic.engine.lyrics.LyricsChoices
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.source.LyricsSourceClient
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.ui.library.MemoryPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The lyrics of the song playing: looked up only with lyrics mode on, again for a new song or a change to the sources (never for an
 * unrelated setting), a local song only once its length is known; the source sheet's pick and Search again; the timing (every song's
 * plus this song's, held to ±5 s). Final values only, after the virtual clock has run everything.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsViewModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()

    @After
    fun tearDown() = Dispatchers.resetMain()

    private inner class Rig(scope: TestScope) {
        val settings = SettingsStore(MemoryPrefs())
        val answers = mutableMapOf<LyricsSource, List<LyricLine>?>()
        val asked = mutableMapOf<LyricsSource, Int>()
        val current = MutableStateFlow<Pair<Song?, Long>>(null to 0L)
        val choices = LyricsChoices(folder.newFile("choices.json").also { it.delete() }, scope.backgroundScope, dispatcher)
        val repository = LyricsRepository(
            sources = LyricsSource.offered.map { s ->
                object : LyricsSourceClient {
                    override val source = s
                    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
                        asked[s] = (asked[s] ?: 0) + 1
                        return answers[s]
                    }
                }
            },
            embedded = EmbeddedLyrics { null },
            cache = LyricsCache(folder.newFolder("cache")),
            choices = choices,
            settings = settings,
            offline = { false },
            io = dispatcher,
        )
        val model = LyricsViewModel({ repository }, choices, settings, current, offlineMode = { false }, io = dispatcher)
    }

    private fun song(id: String, title: String = "Paper boats") = Song(id, title, "The Made Up Band", null, durationText = "3:32")

    private fun lines(vararg text: String) = text.mapIndexed { i, t -> LyricLine(1_000L + i * 2_000L, t) }

    private fun test(body: suspend TestScope.(Rig) -> Unit) = runTest(dispatcher) {
        Dispatchers.setMain(dispatcher)
        body(Rig(this))
    }

    @Test
    fun nothingIsLookedUpUntilLyricsAreAskedFor() = test { rig ->
        rig.answers[LyricsSource.LRCLIB] = lines("The lamps come on one by one")
        rig.current.value = song("aaaaaaaaaaa") to 212_000L
        advanceUntilIdle()
        assertEquals(0, rig.model.lookups)
        assertTrue(rig.model.ui.value.content is LyricsContent.Loading)

        rig.model.setActive(true)
        advanceUntilIdle()
        assertEquals(1, rig.model.lookups)
        val content = rig.model.ui.value.content as LyricsContent.Lines
        assertEquals("The lamps come on one by one", content.lines.single().text)
        assertEquals(LyricsSource.LRCLIB, rig.model.ui.value.source)
    }

    @Test
    fun aNewSongOrNewSourcesLookAgainButAnotherSettingDoesNot() = test { rig ->
        rig.answers[LyricsSource.LRCLIB] = lines("One")
        rig.model.setActive(true)
        rig.current.value = song("aaaaaaaaaaa") to 212_000L
        advanceUntilIdle()
        rig.settings[Keys.LYRICS_BLUR] = false
        rig.settings[Keys.LYRICS_OFFSET_MS] = 300
        advanceUntilIdle()
        assertEquals("unrelated settings ask nothing", 1, rig.model.lookups)

        rig.settings[Keys.LYRICS_SOURCES] = listOf(LyricsSource.LRCLIB.word, LyricsSource.YOUTUBE_MUSIC.word)
        advanceUntilIdle()
        assertEquals("a new order looks again", 2, rig.model.lookups)

        rig.current.value = song("bbbbbbbbbbb", "The lamps") to 180_000L
        advanceUntilIdle()
        assertEquals("a new song looks again", 3, rig.model.lookups)
        // The same song again (a new reading of its length) asks nothing.
        rig.current.value = song("bbbbbbbbbbb", "The lamps") to 181_000L
        advanceUntilIdle()
        assertEquals(3, rig.model.lookups)
    }

    @Test
    fun aSongOnThePhoneWaitsForItsLength() = test { rig ->
        rig.model.setActive(true)
        rig.current.value = Song("content://media/external/audio/media/42", "Paper boats", "The Made Up Band", null) to 0L
        advanceUntilIdle()
        assertEquals(0, rig.model.lookups)
        rig.current.value = Song("content://media/external/audio/media/42", "Paper boats", "The Made Up Band", null) to 200_000L
        advanceUntilIdle()
        assertEquals(1, rig.model.lookups)
    }

    @Test
    fun searchAgainAsksTheSourcesAfreshAndPickingASourceKeepsIt() = test { rig ->
        rig.answers[LyricsSource.YOUTUBE_MUSIC] = lines("From the first")
        rig.answers[LyricsSource.LRCLIB] = lines("From the second")
        rig.model.setActive(true)
        rig.current.value = song("aaaaaaaaaaa") to 212_000L
        advanceUntilIdle()
        val first = rig.asked.values.sum()
        assertTrue(first > 0)

        rig.model.searchAgain()
        advanceUntilIdle()
        assertTrue("asked again, past the cache", rig.asked.values.sum() > first)
        assertNull(rig.model.ui.value.chosen)

        rig.model.choose(LyricsSource.LRCLIB)
        advanceUntilIdle()
        assertEquals(LyricsSource.LRCLIB, rig.model.ui.value.chosen)
        assertEquals("From the second", (rig.model.ui.value.content as LyricsContent.Lines).lines.single().text)
    }

    @Test
    fun theTimingIsEverySongsPlusThisSongsHeldToFiveSeconds() = test { rig ->
        rig.answers[LyricsSource.LRCLIB] = lines("One")
        rig.model.setActive(true)
        rig.current.value = song("aaaaaaaaaaa") to 212_000L
        advanceUntilIdle()
        rig.model.setGlobalOffset(-300)
        rig.model.setSongOffset(1_200)
        advanceUntilIdle()
        assertEquals(900, rig.model.ui.value.offsetMs)
        rig.model.setGlobalOffset(4_500)
        advanceUntilIdle()
        assertEquals(5_000, rig.model.ui.value.offsetMs)
        rig.model.setSongOffset(null)
        advanceUntilIdle()
        assertNull(rig.model.ui.value.songOffsetMs)
        assertEquals(4_500, rig.model.ui.value.offsetMs)
    }

    @Test
    fun hindiLyricsShowInTheLettersChosenAndKeepTheirOwn() = test { rig ->
        val source = LyricsSource.enabled(rig.settings[Keys.LYRICS_SOURCES]).first()
        val hindi = listOf(LyricLine(1_000, "तेरे बिना"), LyricLine(5_000, "baby"), LyricLine(9_000, "दिल कहाँ?"))
        rig.answers[source] = hindi
        rig.settings[Keys.LYRICS_HINDI] = "roman"
        rig.current.value = song("a") to 212_000L
        rig.model.setActive(true)
        advanceUntilIdle()
        fun shown() = rig.model.ui.value.content as LyricsContent.Lines
        assertEquals(listOf("tere bina", "baby", "dil kahan?"), shown().lines.map { it.text })
        assertEquals(hindi.map { it.text }, shown().original.map { it.text })
        rig.settings[Keys.LYRICS_HINDI] = "urdu"
        advanceUntilIdle()
        assertEquals(listOf("تیرے بنا", "baby", "دل کہاں؟"), shown().lines.map { it.text })
        rig.settings[Keys.LYRICS_HINDI] = "as_is"
        advanceUntilIdle()
        assertEquals(hindi.map { it.text }, shown().lines.map { it.text })
    }
}
