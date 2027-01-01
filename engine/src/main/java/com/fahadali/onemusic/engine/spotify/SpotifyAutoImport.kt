package com.fahadali.onemusic.engine.spotify

import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher.Target
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One sync, including Liked Songs. Reuse recording matches across lists, never across accounts or runs. */
class SpotifyAutoImport(
    private val store: PlaylistStore,
    private val search: suspend (String) -> List<Song>,
) {
    private val resolved = mutableMapOf<Target, Song?>()
    private val pending = mutableListOf<SpotifyPlaylist>()
    val review: List<SpotifyPlaylist> get() = pending.toList()
    var added = 0
        private set
    var unmatched = 0
        private set

    /** Commit small batches so a long list becomes playable while the rest is being matched.
     * Stop updating this list if the user edits or deletes it during matching. */
    suspend fun import(source: SpotifyPlaylist, progress: (Int, Int) -> Unit): Boolean {
        var previous = store.load().firstOrNull { it.spotifyId == source.id }
        val known = previous?.entries.orEmpty().filter { it.song.uri == null }.map { it.song.toSong("") }
            .groupBy { TrackMatcher.parseTitle(it.title, it.artist).core }
        val tracks = source.tracks.distinct()
        val batch = mutableListOf<Song>()
        val missing = mutableListOf<Target>()
        unmatched += source.skipped
        for ((index, target) in tracks.withIndex()) {
            currentCoroutineContext().ensureActive()
            progress(index + 1, tracks.size)
            val core = TrackMatcher.parseTitle(target.title, target.artist).core
            val saved = best(known[core].orEmpty(), target, core)
            if (saved != null) {
                resolved[target] = saved
            } else {
                val song = if (resolved.containsKey(target)) resolved[target] else {
                    val found = match(target, search)
                    resolved[target] = found
                    found
                }
                if (song == null) {
                    unmatched++
                    missing += target
                } else batch += song
            }
            if (batch.isNotEmpty() && (batch.size >= 50 || index == tracks.lastIndex)) {
                currentCoroutineContext().ensureActive()
                val count = store.importSpotify(source.id, source.title, previous, batch) ?: return false
                if (!store.flush()) return false
                added += count
                batch.clear()
                previous = store.load().firstOrNull { it.spotifyId == source.id } ?: return false
            }
        }
        if (missing.isNotEmpty()) pending += source.copy(tracks = missing, skipped = 0)
        return !source.possiblyPartial
    }

    companion object {
        /** Use the same conservative recording check for live Connect metadata and imports. */
        suspend fun match(target: Target, search: suspend (String) -> List<Song>): Song? {
            val core = TrackMatcher.parseTitle(target.title, target.artist).core
            if (core.isBlank() || target.artist.isBlank()) return null
            for (query in TrackMatcher.queries(target)) {
                currentCoroutineContext().ensureActive()
                best(search(query), target, core)?.let { return it }
            }
            return null
        }

        // The interactive picker can offer approximate titles. An unattended save needs the same
        // full title core, a credited artist and the normal matcher’s recording/version checks.
        private fun best(songs: List<Song>, target: Target, core: String): Song? =
            TrackMatcher.best(songs.filter {
                (it.artist.equals(target.artist, ignoreCase = true) || TrackMatcher.sharesArtist(target.artist, it.artist)) &&
                    TrackMatcher.parseTitle(it.title, it.artist).core == core
            }, target)
    }
}
