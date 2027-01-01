package com.fahadali.onemusic.ui.spotify

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SpotifySearchTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun firstSearchIsImmediateAndCancellationStopsPendingSearches() = runTest {
        val calls = mutableListOf<Long>()
        val search = SpotifySearch { calls += testScheduler.currentTime; emptyList() }
        search.songs("one")
        search.songs("two")
        val pending = launch { search.songs("cancelled") }
        testScheduler.runCurrent()
        pending.cancelAndJoin()
        assertEquals(listOf(0L, 250L), calls)
    }
}
