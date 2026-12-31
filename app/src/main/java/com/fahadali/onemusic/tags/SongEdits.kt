package com.fahadali.onemusic.tags

import android.net.Uri
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.LocalLibrary
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.client.PlaybackActions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

/** Editing a song's info: the file itself ([SongFileEditor]), then the queue and the library's lists, which show the new info at once. */
class SongEdits(
    private val editor: SongFileEditor,
    private val library: LocalLibrary,
    private val playback: PlaybackActions,
) {

    suspend fun load(uri: Uri): SongFileEditor.Loaded? = editor.load(uri)

    /** Saves [changes] and [cover] into the song at [uri] ([path]: its file). */
    suspend fun save(uri: Uri, path: String?, changes: Map<TagField, String>, cover: SongFileEditor.CoverEdit): SongFileEditor.Result {
        val before = song(uri)
        val result = editor.save(uri, path, changes, cover)
        if (result == SongFileEditor.Result.Saved) {
            // At once: a player in the middle of the song would read on from where its bytes no longer are.
            before?.let { playback.songChanged(with(changes, it), fileMoved = true) }
            follow(uri, path, before)
        }
        return result
    }

    /** Whether the last save of the song at [uri] was cut short; [finish] finishes it. */
    suspend fun unfinished(uri: Uri): Boolean = editor.unfinished(uri)

    suspend fun finish(uri: Uri, path: String?): SongFileEditor.Result {
        val before = song(uri)
        val result = editor.finish(uri)
        if (result == SongFileEditor.Result.Saved) {
            before?.let { playback.songChanged(it, fileMoved = true) }
            follow(uri, path, before)
        }
        return result
    }

    /** At start: saves that were cut short are finished where that needs no asking. The media list reads those songs again. */
    suspend fun finishAll() {
        for ((_, path) in editor.finishAll()) path?.let { editor.scan(it) }
    }

    private fun song(uri: Uri): Song? = (library.state.value as? LibraryState.Ready)?.byId?.get(uri.toString())

    /** The phone's media list and the library read the song again; the queue then has its new cover too. */
    private suspend fun follow(uri: Uri, path: String?, before: Song?) {
        path?.let { editor.scan(it) }
        library.refresh()
        val now = withTimeoutOrNull(LIBRARY_WAIT_MS) {
            library.state.mapNotNull { (it as? LibraryState.Ready)?.byId?.get(uri.toString()) }.first { it != before }
        }
        now?.let { playback.songChanged(it, fileMoved = false) }
    }

    companion object {
        private const val LIBRARY_WAIT_MS = 5_000L

        /** [song] as it reads with [changes] made, until the library has it. */
        internal fun with(changes: Map<TagField, String>, song: Song): Song = song.copy(
            title = changes[TagField.TITLE]?.ifEmpty { null } ?: song.title,
            artist = changes[TagField.ARTIST]?.ifEmpty { null } ?: song.artist,
            albumName = if (TagField.ALBUM in changes) changes[TagField.ALBUM]?.ifEmpty { null } else song.albumName,
        )
    }
}
