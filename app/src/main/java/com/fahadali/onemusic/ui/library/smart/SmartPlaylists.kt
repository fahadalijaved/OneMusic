package com.fahadali.onemusic.ui.library.smart

import com.fahadali.onemusic.engine.download.DownloadSnapshot
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.SmartRules
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.library.storeKey
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.library.LibrarySource
import com.fahadali.onemusic.ui.library.UserLists
import com.fahadali.onemusic.ui.library.list.SmartList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the playlists that fill themselves ([SmartRules]) filled: again when the phone's music, the favourites, the downloads or a rule
 * changes, and when one is looked at ([soon]), which is when what was played since counts. The songs are put into the playlist itself, so
 * whatever plays, downloads or shows a playlist needs to know nothing of rules.
 *
 * What they pick from: the songs on the phone, the favourites, the downloads and everything ever played, streamed or not.
 */
class SmartPlaylists(
    private val store: PlaylistStore,
    private val lists: UserLists,
    private val library: LibrarySource,
    private val downloads: () -> StateFlow<DownloadSnapshot>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val asked = MutableStateFlow(0)

    /** One is being looked at: what was heard since the last time goes in. */
    fun soon() {
        asked.value++
    }

    private val started = AtomicBoolean()

    /** From the first playlist of this kind on, for as long as the app runs. */
    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        if (started.getAndSet(true)) return
        scope.launch {
            val rules: Flow<Map<String, SmartRules>> = store.playlists.filterNotNull()
                .map { all -> all.mapNotNull { list -> list.rules?.let { list.id to it } }.toMap() }.distinctUntilChanged()
            // Which songs are downloaded, not each step of a download.
            val kept = downloads().map { it.songs.keys }.distinctUntilChanged()
            combine(rules, library.state, lists.favourites, kept, asked) { wanted, _, _, _, _ -> wanted }
                .debounce(SETTLE_MS)
                .collectLatest { wanted -> if (wanted.isNotEmpty()) fill(wanted) }
        }
    }

    private suspend fun fill(wanted: Map<String, SmartRules>) {
        val candidates = candidates() ?: return
        withContext(Dispatchers.Default) { store.fill(wanted.mapValues { (_, rules) -> rules.pick(candidates, clock() / 1000) }) }
    }

    /** How many songs [rules] take now, for the page that makes them; null while the music is still being read. */
    suspend fun count(rules: SmartRules): Int? = candidates()?.let { all -> withContext(Dispatchers.Default) { rules.pick(all, clock() / 1000).size } }

    private suspend fun candidates(): List<SmartRules.Candidate>? {
        val ready = when (val state = library.current()) {
            is LibraryState.Ready -> state
            LibraryState.Loading -> return null
            // Without access to the phone's music there is still what was streamed and liked.
            else -> LibraryState.Ready(emptyList(), emptyList(), emptyList(), emptyList(), revision = 0, fromCache = false)
        }
        lists.load()
        val liked = lists.favourites.value.orEmpty()
        val heard = lists.allListening()
        val kept = downloads().value
        return withContext(Dispatchers.Default) {
            val plays = HashMap<String, Int>()
            val last = SmartList.lastPlayed(heard)
            for (month in heard) for (track in month.tracks) plays[track.id] = (plays[track.id] ?: 0) + track.plays
            val songs = LinkedHashMap<String, Song>()
            val added = HashMap<String, Long>()
            fun take(song: Song, seconds: Long) {
                val key = song.storeKey
                songs.putIfAbsent(key, song)
                added[key] = maxOf(added[key] ?: 0L, seconds)
            }
            for (song in ready.songs) take(song, song.localDateAddedSeconds ?: 0L)
            val hearts = HashSet<String>()
            for (item in liked) {
                val song = ready.resolve(item.song) ?: item.song.takeIf { it.isOnline }?.toSong(unknownArtist = "") ?: continue
                take(song, item.added / 1000)
                hearts += song.storeKey
            }
            val downloaded = SmartList.downloaded(kept)
            for (song in downloaded) take(song, 0L)
            for (song in SmartList.fromListening(SmartList.RECENTLY_PLAYED, heard, ready, most = Int.MAX_VALUE)) take(song, 0L)
            val here = downloaded.mapTo(HashSet()) { it.storeKey }
            songs.map { (key, song) ->
                SmartRules.Candidate(
                    song, added[key] ?: 0L, plays[song.videoId] ?: 0, (last[song.videoId] ?: 0L) / 1000,
                    favourite = key in hearts, onPhone = song.localUri != null || key in here,
                )
            }
        }
    }

    private companion object {
        /** Changes come in bursts (a library read, a sync): once is enough. */
        const val SETTLE_MS = 1_500L
    }
}
