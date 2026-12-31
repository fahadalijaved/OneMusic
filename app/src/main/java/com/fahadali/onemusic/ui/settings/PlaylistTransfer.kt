package com.fahadali.onemusic.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.FavouritesStore
import com.fahadali.onemusic.engine.library.LibraryState
import com.fahadali.onemusic.engine.library.PlaylistFile
import com.fahadali.onemusic.engine.library.PlaylistFiles
import com.fahadali.onemusic.engine.library.PlaylistStore
import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.library.resolve
import com.fahadali.onemusic.engine.model.Song
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Playlists to and from other players' files ([PlaylistFiles]). Imported ones are added beside the playlists already here; nothing is
 * replaced. A song that isn't on this phone is kept in its place, greyed, and comes back when its file does.
 */
class PlaylistTransfer(
    private val app: Context,
    private val playlists: PlaylistStore,
    private val favourites: FavouritesStore,
    private val library: suspend () -> LibraryState,
) {

    /** [songs]: those found for the playlists; [missing]: those not on this phone; [unread]: files that were no playlist. */
    data class Imported(val playlists: Int, val favourites: Int, val songs: Int, val missing: Int, val unread: Int)

    /** Adds the playlists in the files [uris]; null without access to the phone's music, which every file names its songs by. */
    suspend fun import(uris: List<Uri>): Imported? = withContext(Dispatchers.IO) {
        val ready = library() as? LibraryState.Ready ?: return@withContext null
        var made = 0
        var hearts = 0
        var found = 0
        var missing = 0
        var unread = 0
        for (uri in uris) {
            val file = read(uri)
            if (file == null) {
                unread++
                continue
            }
            val songs = file.entries.map { entry -> PlaylistFiles.find(entry, ready) to entry }
            val here = songs.mapNotNull { it.first }
            if (file.favourites) {
                hearts += favourites.add(here)
                missing += songs.size - here.size
                continue
            }
            val titles = playlists.load().map { it.title }
            val name = freeName(file.name.ifBlank { app.getString(R.string.playlist_default_name) }, titles)
            if (playlists.create(name, songs.mapNotNull { (song, entry) -> song ?: absent(entry) }) == null) {
                unread++
                continue
            }
            made++
            found += here.size
            missing += songs.size - here.size
        }
        Imported(made, hearts, found, missing, unread)
    }

    /** Writes every playlist into the folder [tree] as an M3U8 file. How many were written; null when the folder refused. */
    suspend fun export(tree: Uri): Int? = withContext(Dispatchers.IO) {
        val ready = library() as? LibraryState.Ready
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        var written = 0
        for (playlist in playlists.load()) {
            val songs = playlist.entries.map { ready?.resolve(it.song) ?: it.song.toSong(unknownArtist = "") }
            val text = PlaylistFiles.writeM3u(playlist.title, songs)
            try {
                val target = DocumentsContract.createDocument(app.contentResolver, folder, PlaylistFiles.M3U_TYPE, PlaylistFiles.fileName(playlist.title))
                    ?: return@withContext null
                app.contentResolver.openOutputStream(target, "w")?.use { it.write(text.toByteArray()) } ?: return@withContext null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withContext null
            }
            written++
        }
        written
    }

    private fun read(uri: Uri): PlaylistFile? = try {
        val bytes = app.contentResolver.openInputStream(uri)?.use { input ->
            val limit = PlaylistFiles.MAX_BYTES
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > limit) throw IOException("too large for a playlist")
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        bytes?.let { PlaylistFiles.read(nameOf(uri), it) }
    } catch (_: Exception) {
        null
    }

    private fun nameOf(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    companion object {

        /** A song the file names that isn't here: kept by its path and names. Null when the file gives no name for it at all. */
        internal fun absent(entry: PlaylistFile.Entry): Song? {
            val path = entry.path
            val title = entry.title ?: path?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: return null
            return StoredSong(
                id = path ?: "missing:$title:${entry.artist.orEmpty()}",
                path = path,
                title = title,
                artist = entry.artist,
                durationMs = entry.durationMs,
            ).toSong(unknownArtist = "")
        }

        /** [name], or "[name] (2)" and so on while a playlist in [taken] has it. */
        internal fun freeName(name: String, taken: Collection<String>): String {
            if (name !in taken) return name
            var n = 2
            while ("$name ($n)" in taken) n++
            return "$name ($n)"
        }
    }
}
