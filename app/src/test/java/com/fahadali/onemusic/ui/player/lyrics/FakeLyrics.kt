package com.fahadali.onemusic.ui.player.lyrics

import com.fahadali.onemusic.AppGraph
import com.fahadali.onemusic.engine.lyrics.LyricLine
import com.fahadali.onemusic.engine.lyrics.LyricsCache
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsSource
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.embedded.EmbeddedLyrics
import com.fahadali.onemusic.engine.lyrics.source.LyricsSourceClient
import java.io.File
import java.nio.file.Files

/**
 * Lyrics for tests and screens with no network: every source answers from the test ([answers]: made-up lines, or null for none),
 * counting what it was asked. Installed in place of the app's repository.
 */
class FakeLyrics(private val graph: AppGraph) {

    /** What each source answers; a source not here has nothing. */
    val answers = mutableMapOf<LyricsSource, List<LyricLine>?>()

    /** How often each source was asked. */
    val asked = mutableMapOf<LyricsSource, Int>()

    private val clients = LyricsSource.offered.map { source ->
        object : LyricsSourceClient {
            override val source = source
            override suspend fun find(track: LyricsTrack): List<LyricLine>? {
                asked[source] = (asked[source] ?: 0) + 1
                return answers[source]
            }
        }
    }

    val repository = LyricsRepository(
        sources = clients,
        embedded = EmbeddedLyrics { null },
        cache = LyricsCache(File(Files.createTempDirectory("lyrics-cache").toFile(), LyricsCache.DIRECTORY)),
        choices = graph.lyricsChoices,
        settings = graph.settings,
        offline = { false },
    )

    fun install(): FakeLyrics {
        graph.lyricsRepository = repository
        return this
    }
}
