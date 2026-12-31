package com.fahadali.onemusic.engine.youtube.explore

import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.MoodGenre
import com.fahadali.onemusic.engine.youtube.model.MoodGenreSection
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import com.fahadali.onemusic.engine.youtube.model.UiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class OnlineExploreTest {

    private val buttons = List(10) { MoodGenre("Mood $it", "FEmusic_moods_and_genres_category", "p$it") }
    private val sections = listOf(MoodGenreSection("Moods", buttons))
    private fun shelf(title: String, id: String) = HomeShelf(title, listOf(ShelfItem(id, "", null, null, id)))

    private fun fetchers(
        moods: suspend () -> Result<List<MoodGenreSection>> = { Result.success(sections) },
        onArtwork: suspend (String?) -> Unit = {},
    ) = ExploreFetchers(
        moods = moods,
        supplement = { id -> if (id == "s2") Result.failure(IOException("down")) else Result.success(listOf(shelf("New releases", "n"))) },
        artwork = { _, params -> onArtwork(params); Result.success("art-$params") },
        moodShelves = { _, params -> if (params == "empty") Result.success(emptyList()) else Result.success(listOf(shelf("Chill", "c"))) },
        mixes = { Result.success(emptyList()) },
        supplementIds = listOf("s1", "s2"),
    )

    @Test
    fun buttonsGainTheirCoversFourAtATime() = runTest {
        var running = 0
        var most = 0
        val explore = OnlineExplore(fetchers(onArtwork = { running++; most = maxOf(most, running); delay(100); running-- }), null, this)
        explore.load()
        advanceUntilIdle()
        val state = explore.state.value
        assertEquals(listOf("New releases"), state.shelves.map { it.title })
        assertTrue(state.sections.single().items.all { it.thumbnailUrl == "art-${it.params}" })
        assertEquals(OnlineExplore.ARTWORK_PARALLEL, most)
        assertFalse(state.loading)
    }

    @Test
    fun aFailureKeepsTheKeptCopyAndSaysSo() = runTest {
        val kept = object : ExploreSnapshots {
            override suspend fun read() = ExploreSnapshot(sections, listOf(shelf("Kept", "k")), 5L)
            override fun write(sections: List<MoodGenreSection>, shelves: List<HomeShelf>) = error("nothing to write")
        }
        val explore = OnlineExplore(fetchers(moods = { Result.failure(IOException("offline")) }), kept, this)
        explore.load()
        advanceUntilIdle()
        val state = explore.state.value
        assertEquals(sections, state.sections)
        assertTrue(state.fromCache)
        assertNotNull(state.failure)
        assertEquals(listOf("New releases"), state.shelves.map { it.title })
    }

    @Test
    fun coversTheKeptCopyHadAreNotAskedForAgain() = runTest {
        val covered = sections.map { section ->
            section.copy(items = section.items.mapIndexed { i, item -> if (i < 7) item.copy(thumbnailUrl = "kept-${item.params}") else item })
        }
        val kept = object : ExploreSnapshots {
            override suspend fun read() = ExploreSnapshot(covered, emptyList(), 5L)
            override fun write(sections: List<MoodGenreSection>, shelves: List<HomeShelf>) = Unit
        }
        val asked = mutableListOf<String?>()
        val explore = OnlineExplore(fetchers(onArtwork = { asked += it }), kept, this)
        explore.load()
        advanceUntilIdle()
        assertEquals(listOf("p7", "p8", "p9"), asked)
        val items = explore.state.value.sections.single().items
        assertEquals("kept-p0", items[0].thumbnailUrl)
        assertEquals("art-p9", items[9].thumbnailUrl)
    }

    @Test
    fun aMoodPageIsLoadingThenItsShelvesOrAnError() = runTest {
        val explore = OnlineExplore(fetchers(), null, this)
        val page = explore.mood("FEmusic_moods_and_genres_category", "p1").toList()
        assertEquals(UiState.Loading, page.first())
        assertEquals(listOf("Chill"), (page.last() as UiState.Success).data.map { it.title })
        assertTrue(explore.mood("x", "empty").toList().last() is UiState.Error)
    }
}
