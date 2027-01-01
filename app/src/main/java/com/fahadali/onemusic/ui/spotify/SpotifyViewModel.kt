package com.fahadali.onemusic.ui.spotify

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.net.Http
import com.fahadali.onemusic.engine.spotify.SpotifyEmbed
import com.fahadali.onemusic.engine.spotify.SpotifyImport
import com.fahadali.onemusic.engine.spotify.SpotifyLinks
import com.fahadali.onemusic.engine.spotify.SpotifyPlaylist
import com.fahadali.onemusic.engine.youtube.match.TrackMatcher
import com.fahadali.onemusic.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SpotifyViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val playlists = graph.playlists
    private var work: Job? = null
    val saved = playlists.playlists

    data class State(
        val library: List<Pair<String, String>> = emptyList(),
        val link: String? = null,
        val status: String? = null,
        val loading: Boolean = false,
        val saving: Boolean = false,
        val preview: SpotifyImport? = null,
        val reviewing: Boolean = false,
    )

    val state = MutableStateFlow(State())

    init {
        viewModelScope.launch { playlists.load() }
        viewModelScope.launch {
            graph.spotifyLibrary.playlists.collect { rows -> state.update { it.copy(library = rows) } }
        }
    }

    private fun text(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    fun home() {
        if (state.value.saving) return
        work?.cancel()
        state.value = State(state.value.library)
    }

    fun reviewing(open: Boolean) = state.update { it.copy(reviewing = open) }

    fun clearStatus() = state.update { it.copy(status = null) }

    fun shared(link: String) {
        state.update { it.copy(link = SpotifyLinks.extract(link)) }
    }

    fun receive(data: Intent) {
        val id = data.getStringExtra(SpotifyBrowserActivity.KEY) ?: return
        val words = data.getStringArrayListExtra(SpotifyBrowserActivity.ROWS) ?: return
        val partial = data.getBooleanExtra(SpotifyBrowserActivity.PARTIAL, false)
        val rows = words.chunked(2).filter { it.size == 2 }.map { it.first() to it.last() }.distinct()
        if (rows.isEmpty()) return
        if (id == SpotifyBrowserActivity.LIKED || id.matches(Regex("[A-Za-z0-9]{22}"))) {
            val title = if (id == SpotifyBrowserActivity.LIKED) text(R.string.spotify_liked)
                else data.getStringExtra(SpotifyBrowserActivity.TITLE).orEmpty().ifBlank { text(R.string.spotify_playlist) }
            val tracks = rows.map { (title, artist) -> TrackMatcher.Target(title, artist) }
            match { SpotifyPlaylist(id, title, tracks, partial, 0) }
        }
    }

    fun reviewMissing(source: SpotifyPlaylist) {
        match { source }
        reviewing(true)
    }

    fun publicLink(link: String) = match { SpotifyEmbed.read(link) }

    fun stop() {
        work?.cancel()
        state.update { it.copy(status = null, loading = false) }
    }

    fun more() {
        val plan = state.value.preview ?: return
        match(plan) { plan.source }
    }

    // Work in batches so a long playlist can be played and reviewed without waiting for every search.
    private fun match(previous: SpotifyImport? = null, load: suspend () -> SpotifyPlaylist) {
        if (state.value.loading || state.value.saving) return
        val initial = state.value.copy(link = null, status = text(R.string.spotify_loading), loading = true,
            preview = previous, reviewing = previous != null && state.value.reviewing)
        state.value = initial
        work = viewModelScope.launch {
            var error = R.string.spotify_unavailable
            try {
                val source = load()
                val playlist = if (previous != null) previous.previous else playlists.load().firstOrNull { it.spotifyId == source.id }
                error = R.string.spotify_search_failed
                graph.youtube.start()
                val unique = source.copy(tracks = source.tracks.distinct())
                val search = SpotifySearch { graph.onlineSongSearch.songs(it).getOrThrow() }
                var old = previous?.matches.orEmpty()
                do {
                    val preview = withContext(Dispatchers.Default) {
                        val page = unique.copy(tracks = unique.tracks.drop(old.size).take(30))
                        val batch = SpotifyImport.preview(page, playlist, search::songs) { index, _ ->
                            ensureActive()
                            state.update { it.copy(status = text(R.string.spotify_matching, old.size + index, unique.tracks.size)) }
                        }
                        SpotifyImport(unique, playlist, old + batch.matches)
                    }
                    old = preview.matches
                    state.update { it.copy(preview = preview) }
                } while (previous != null && old.size < unique.tracks.size)
                state.update { it.copy(status = null, loading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                state.update { it.copy(loading = false, reviewing = it.preview != null && it.reviewing, status = text(if (Http.offlineMode()) R.string.spotify_offline else error)) }
            }
        }
    }

    fun change(index: Int, choice: Int) {
        val plan = state.value.preview ?: return
        if (!state.value.saving && !state.value.loading) {
            state.update { it.copy(preview = plan.choose(index, plan.matches[index].options.getOrNull(choice))) }
        }
    }

    fun save() {
        val current = state.value
        val plan = current.preview ?: return
        if (current.saving || current.loading || plan.additions.isEmpty()) return
        state.value = current.copy(saving = true)
        // Finish a confirmed write even if the user leaves the page.
        graph.appScope.launch {
            val count = playlists.importSpotify(plan.source.id, plan.source.title, plan.previous, plan.additions)
            val name = plan.previous?.title ?: plan.source.title
            val saved = count != null && playlists.flush()
            val message = if (count != null && saved) {
                SpotifyScanService.reviewed(plan.source)
                SpotifyHistory(graph.device).record(SpotifyScanService.Status.Imported(count, plan.skipped, 0,
                    plan.source.possiblyPartial || plan.matches.size < plan.source.tracks.size))
                text(R.string.spotify_saved, getApplication<Application>().resources.getQuantityString(R.plurals.tracks_count, count, count), name)
            } else text(R.string.spotify_save_failed)
            state.update {
                if (!saved) it.copy(status = message, saving = false)
                else it.copy(status = message, saving = false, preview = null, reviewing = false)
            }
        }
    }

    fun play(index: Int = 0) {
        val plan = state.value.preview ?: return
        val songs = plan.matches.mapNotNull { it.choice }
        val start = plan.matches.take(index).count { it.choice != null }
        play { graph.playbackActions.playSongs(songs, start) }
    }

    fun playImported(songs: List<Song>, index: Int) {
        if (index in songs.indices) play { graph.playbackActions.playSongs(songs, index) }
    }

    fun playSaved(playlist: Playlist) = play { graph.musicRequests.play(playlist.id, playlist.title, false) }

    private fun play(action: suspend () -> Boolean) {
        viewModelScope.launch {
            if (!action()) state.update { it.copy(status = text(R.string.spotify_play_failed)) }
        }
    }
}
