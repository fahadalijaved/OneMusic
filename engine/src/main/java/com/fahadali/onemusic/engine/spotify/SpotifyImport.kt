package com.fahadali.onemusic.engine.spotify

import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class SpotifyMatch(
    val target: TrackMatcher.Target,
    val options: List<Song>,
    val choice: Song?,
)

data class SpotifyImport(
    val source: SpotifyPlaylist,
    val previous: Playlist?,
    val matches: List<SpotifyMatch>,
) {
    private val existing = previous?.entries.orEmpty().mapTo(HashSet()) { it.song.key }
    val additions = matches.mapNotNull { it.choice }.distinctBy { it.videoId }.filterNot { it.videoId in existing }
    val skipped = source.skipped + matches.count { it.choice == null }

    fun choose(index: Int, song: Song?): SpotifyImport {
        val row = matches[index]
        require(song == null || song in row.options)
        return copy(matches = matches.toMutableList().apply { set(index, row.copy(choice = song)) })
    }

    companion object {
        /** Resolve each distinct recording only once. Failed searches abort the preview, never a partial save. */
        suspend fun preview(
            source: SpotifyPlaylist,
            previous: Playlist?,
            search: suspend (String) -> List<Song>,
            progress: (Int, Int) -> Unit,
        ): SpotifyImport {
            val saved = previous?.entries.orEmpty().filter { it.song.uri == null }.map { it.song.toSong("") }
            val tracks = source.tracks.distinct()
            val byTitle = saved.groupBy { it.title.lowercase() }
            val matches = tracks.mapIndexed { index, target ->
                currentCoroutineContext().ensureActive()
                progress(index + 1, tracks.size)
                val known = TrackMatcher.best(byTitle[target.title.lowercase()].orEmpty(), target)
                if (known != null) return@mapIndexed SpotifyMatch(target, listOf(known), known)
                val results = mutableListOf<Song>()
                var selected: Song? = null
                for (query in TrackMatcher.queries(target)) {
                    results += search(query)
                    selected = TrackMatcher.best(results, target)
                    if (selected != null) break
                }
                val options = (listOfNotNull(selected) + results).distinctBy { it.videoId }.take(10)
                SpotifyMatch(target, options, selected)
            }
            return SpotifyImport(source, previous, matches)
        }
    }
}
