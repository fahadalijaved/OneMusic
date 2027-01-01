package com.fahadali.onemusic.ui.youtube

import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

/**
 * Save without an account: an album or a playlist of YouTube Music, all of it, becomes one of the playlists on this phone, which knows the
 * page it came from. Its songs are fetched in the app's [scope], so leaving the page does not end it; how it went is then said by [say].
 */
class SavedHere(
    private val playlists: PlaylistStore,
    private val scope: CoroutineScope,
    /** All songs of a page, or a failure if some of them could not be had: never a playlist with a part missing. */
    private val whole: suspend (source: String, art: String?) -> Result<List<Song>>,
    private val say: (title: String, saved: Boolean) -> Unit = { _, _ -> },
) {
    enum class State { NOT, SAVING, SAVED }

    /** The pages saved, and those being saved now. */
    data class Pages(val saved: Set<String> = emptySet(), val saving: Set<String> = emptySet()) {
        fun of(source: String): State = when (source) {
            in saving -> State.SAVING
            in saved -> State.SAVED
            else -> State.NOT
        }
    }

    private val running = MutableStateFlow<Map<String, Deferred<String?>>>(emptyMap())

    /** The pages left while they were being saved. */
    private val left = HashSet<String>()

    val pages: Flow<Pages> = combine(playlists.playlists.onStart { playlists.load() }, running) { all, now ->
        Pages(all.orEmpty().mapNotNullTo(HashSet()) { it.source }, now.keys)
    }.distinctUntilChanged()

    /** Saves the page [source] as [title]: with [songs] if the page has them all, else they are fetched. The new playlist's id, or null; null at once if it is being saved already. */
    fun save(source: String, title: String, art: String?, songs: List<Song>?): Deferred<String?>? = synchronized(left) {
        if (source in running.value) return null
        val job = scope.async(start = CoroutineStart.LAZY) {
            val id = try {
                (songs ?: whole(source, art).getOrNull())?.takeIf { it.isNotEmpty() }?.let { playlists.create(title, it, source, art) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val alone = synchronized(left) {
                running.update { it - source }
                left.remove(source)
            }
            if (alone) say(title, id != null)
            id
        }
        running.update { it + (source to job) }
        job.also { it.start() }
    }

    /** The page [source] is gone from the screen. */
    fun leave(source: String): Unit = synchronized(left) { if (source in running.value) left += source }

    /** The playlist saved from [source], if the listener has changed it since: it is theirs now, so it does not go without a question. */
    suspend fun changed(source: String): Playlist? = playlists.load().firstOrNull { it.source == source && it.modified != it.created }

    suspend fun remove(source: String): List<IndexedValue<Playlist>> = playlists.delete(playlists.load().filter { it.source == source }.map { it.id })

    suspend fun restore(gone: List<IndexedValue<Playlist>>) = playlists.restore(gone)
}
