package com.fahadali.onemusic.engine.lyrics

import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.source.LyricsSourceClient
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.MemoryPrefs
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import java.io.ByteArrayInputStream
import java.io.File

/** A source that answers what the test says, after a (virtual) delay, and counts how often it was asked. */
internal class FakeSource(
    override val source: LyricsSource,
    var delayMs: Long = 0,
    var answer: suspend (LyricsTrack) -> List<LyricLine>? = { null },
) : LyricsSourceClient {
    var asked = 0

    override suspend fun find(track: LyricsTrack): List<LyricLine>? {
        asked++
        delay(delayMs)
        return answer(track)
    }

    companion object {
        fun plain(vararg text: String) = text.map { LyricLine(0L, it) }

        fun lineSynced(vararg text: String) = text.mapIndexed { i, it -> LyricLine(1_000L + i * 2_000L, it) }

        fun wordSynced(vararg text: String) = text.mapIndexed { i, it ->
            val start = 1_000L + i * 2_000L
            LyricLine(start, it, words = listOf(LyricWord(start, start + 1_500L, it)))
        }
    }
}

/** A [LyricsRepository] over fakes, on the test's virtual clock. */
internal class RepositoryRig(
    scope: TestScope,
    root: File,
    val sources: List<FakeSource> = LyricsSource.offered.map { FakeSource(it) },
    val io: CoroutineDispatcher = StandardTestDispatcher(scope.testScheduler),
    var now: Long = 1_000_000L,
    val sourceBudgetMs: Long = LyricsRepository.SOURCE_BUDGET_MS,
) {
    val files = mutableMapOf<String, ByteArray>()
    val settings = SettingsStore(MemoryPrefs())
    var offline = false
    val cache = LyricsCache(File(root, "cache"), clock = { now })
    val choices = LyricsChoices(File(root, "choices.json"), scope.backgroundScope, io, clock = { now })

    val repository = LyricsRepository(
        sources = sources,
        embedded = EmbeddedLyrics { uri -> files[uri]?.let(::ByteArrayInputStream) },
        cache = cache,
        choices = choices,
        settings = settings,
        offline = { offline },
        io = io,
        sourceBudgetMs = sourceBudgetMs,
    )

    fun of(source: LyricsSource): FakeSource = sources.single { it.source == source }

    fun enable(vararg sources: LyricsSource) {
        settings[Keys.LYRICS_SOURCES] = sources.map { it.word }
    }

    companion object {
        val streamed = LyricsTrack(mediaId = "dQw4w9WgXcQ", title = "Paper Boats", artist = "The Made Up Band", durationMs = 201_000, videoId = "dQw4w9WgXcQ")

        val downloaded = streamed.copy(localUri = "file:///downloads/dQw4w9WgXcQ.flac")
    }
}
