package com.fahadali.onemusic.ui.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Storage and data's song cache rows through [StorageViewModel]: the size worked out on refresh, the Clearing state while a clear
 * runs (one at a time, a refresh meanwhile ignored), the size worked out again after it, and what the page is told. A stand-in cache
 * whose clear waits for the test to let it go; every step is driven by the test's scheduler, never by time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StorageViewModelTest {

    private class FakeCache(var bytes: Long) : SongCache {
        var sizeFails = false
        var clearFails = false
        var clears = 0
        var gate = CompletableDeferred<Unit>().apply { complete(Unit) }

        override suspend fun sizeBytes(): Long {
            if (sizeFails) throw IOException("unreadable")
            return bytes
        }

        override suspend fun clear() {
            clears++
            gate.await()
            if (clearFails) throw IOException("busy")
            bytes = 0
        }
    }

    /** The view model on [cache], its work run by the test's scheduler (a scope of its own: [advanceUntilIdle] runs it). */
    private fun TestScope.viewModel(cache: FakeCache): StorageViewModel {
        val app = Screens.app()
        val work = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        backgroundScope.coroutineContext.job.invokeOnCompletion { work.cancel() }
        app.graph.songCacheWork = SongCacheWork(work) { cache }
        return StorageViewModel(app)
    }

    @Test
    fun theSizeIsWorkedOutOnRefresh() = runTest {
        val cache = FakeCache(1_250_000_000)
        val vm = viewModel(cache)
        assertEquals(SongCacheWork.State.Measuring, vm.songCache.value)
        vm.refreshSongCache()
        advanceUntilIdle()
        assertEquals(SongCacheWork.State.Used(1_250_000_000), vm.songCache.value)

        cache.bytes = 2_000
        vm.refreshSongCache()
        advanceUntilIdle()
        assertEquals("refreshed when the page comes back", SongCacheWork.State.Used(2_000), vm.songCache.value)
    }

    @Test
    fun anUnreadableCacheShowsNoSize() = runTest {
        val cache = FakeCache(10).apply { sizeFails = true }
        val vm = viewModel(cache)
        vm.refreshSongCache()
        advanceUntilIdle()
        assertEquals(SongCacheWork.State.Unknown, vm.songCache.value)
    }

    @Test
    fun aClearShowsClearingThenTheNewSize() = runTest {
        val cache = FakeCache(500_000).apply { gate = CompletableDeferred() }
        val vm = viewModel(cache)
        val outcomes = mutableListOf<StorageViewModel.Outcome>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.outcomeFlow.toList(outcomes) }
        vm.refreshSongCache()
        advanceUntilIdle()

        vm.clearSongCache()
        advanceUntilIdle()
        assertEquals(SongCacheWork.State.Clearing, vm.songCache.value)

        vm.clearSongCache()
        vm.refreshSongCache()
        advanceUntilIdle()
        assertEquals("one clear at a time", 1, cache.clears)
        assertEquals("a refresh waits for the clear", SongCacheWork.State.Clearing, vm.songCache.value)
        assertEquals(emptyList<StorageViewModel.Outcome>(), outcomes)

        cache.gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(SongCacheWork.State.Used(0), vm.songCache.value)
        assertEquals(listOf<StorageViewModel.Outcome>(StorageViewModel.Outcome.SongCacheCleared), outcomes)
    }

    @Test
    fun aFailedClearSaysSoAndShowsWhatIsLeft() = runTest {
        val cache = FakeCache(700).apply { clearFails = true }
        val vm = viewModel(cache)
        val outcomes = mutableListOf<StorageViewModel.Outcome>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.outcomeFlow.toList(outcomes) }

        vm.clearSongCache()
        advanceUntilIdle()
        assertEquals(SongCacheWork.State.Used(700), vm.songCache.value)
        assertEquals(listOf<StorageViewModel.Outcome>(StorageViewModel.Outcome.SongCacheClearFailed), outcomes)

        cache.clearFails = false
        vm.clearSongCache()
        advanceUntilIdle()
        assertEquals("a clear can be tried again", SongCacheWork.State.Used(0), vm.songCache.value)
        assertEquals(2, cache.clears)
    }
}
