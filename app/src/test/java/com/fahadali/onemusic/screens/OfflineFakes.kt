package com.fahadali.onemusic.screens

import com.fahadali.onemusic.engine.download.OfflineReady
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.ui.downloads.OfflineLists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/**
 * What plays offline, made up: the songs whole in the song cache ([cached], also the "Also ready offline" songs unless downloaded)
 * and the songs played lately that play offline ([recent]). The downloads are the graph's downloads port. Nothing touches the real
 * song cache.
 */
object OfflineFakes {

    fun install(cached: List<Song> = emptyList(), recent: List<Song> = emptyList()) {
        val graph = Screens.app().graph
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val ids = MutableStateFlow(cached.mapTo(HashSet()) { it.videoId } as Set<String>)
        val ready = OfflineReady(graph.downloadsPort.snapshot, ids, scope)
        graph.offlineReady = ready
        // The ready set is worked out off the main thread: the screens are drawn once it is there.
        val expected = OfflineReady.readyOf(graph.downloadsPort.snapshot.value, ids.value)
        Screens.settleUntil(5_000) { ready.readyIds.value == expected }
        graph.offlineLists = object : OfflineLists {
            override val alsoReady: Flow<List<Song>> = flowOf(cached)
            override val recentReady: Flow<List<Song>> = flowOf(recent)
        }
    }
}
