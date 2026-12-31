package com.fahadali.onemusic.engine.playback

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.TextMatch
import com.fahadali.onemusic.engine.model.Song

/**
 * What an assistant asks to play: the words said, and what they name when it knows (Android's "play from search": the media focus and
 * the title, artist, album or playlist beside it).
 */
data class SpokenRequest(
    val words: String,
    val focus: Focus = Focus.ANY,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playlist: String? = null,
) {
    enum class Focus { ANY, SONG, ARTIST, ALBUM, PLAYLIST }

    /** "Play some music": nothing in particular was asked for. */
    val anything: Boolean get() = listOf(words, title, artist, album, playlist).all { it.isNullOrBlank() }

    /** What to look for online: the name asked for with its artist, else the words as said. */
    val searchText: String
        get() {
            val name = when (focus) {
                Focus.SONG, Focus.ANY -> title
                Focus.ALBUM -> album
                Focus.PLAYLIST -> playlist
                Focus.ARTIST -> null
            }
            return listOfNotNull(name, artist).filter { it.isNotBlank() }.joinToString(" ").ifBlank { words.trim() }
        }

    /** Whether an online search's first song is the answer (a song was asked for), or all of its songs are. */
    val wantsOneSong: Boolean get() = focus == Focus.SONG || focus == Focus.ANY

    companion object {

        fun of(query: String?, extras: Bundle?): SpokenRequest {
            fun text(key: String) = extras?.getString(key)?.trim()?.takeIf { it.isNotEmpty() }
            return SpokenRequest(
                words = query.orEmpty().trim(),
                focus = focusOf(text(MediaStore.EXTRA_MEDIA_FOCUS)),
                title = text(MediaStore.EXTRA_MEDIA_TITLE),
                artist = text(MediaStore.EXTRA_MEDIA_ARTIST),
                album = text(MediaStore.EXTRA_MEDIA_ALBUM),
                playlist = text(EXTRA_PLAYLIST),
            )
        }

        /** The request in an Android "play from search" [intent]. */
        fun of(intent: Intent): SpokenRequest = of(intent.getStringExtra(SearchManager.QUERY), intent.extras)

        /** The focus's content type ("vnd.android.cursor.item/artist"), read by its last word. Anything else is a plain search. */
        internal fun focusOf(type: String?): Focus = when (type?.substringAfterLast('/')) {
            "audio" -> Focus.SONG
            "artist" -> Focus.ARTIST
            "album" -> Focus.ALBUM
            "playlist" -> Focus.PLAYLIST
            else -> Focus.ANY
        }

        /** MediaStore.EXTRA_MEDIA_PLAYLIST, which is marked deprecated with the playlists table but is still what assistants send. */
        private const val EXTRA_PLAYLIST = "android.intent.extra.playlist"
    }
}

/** Finds what a [SpokenRequest] means among songs on the phone. */
object SpokenSongs {

    /**
     * The songs of [library] (in its title order) that [request] names, or none. A name said in full wins over a part of one, and for
     * plain words a song's title comes before an artist, an album and any other match.
     */
    fun find(request: SpokenRequest, library: List<Song>): List<Song> {
        if (request.anything) return emptyList()
        return when (request.focus) {
            SpokenRequest.Focus.ARTIST -> byArtist(request.artist ?: request.words, library)
            SpokenRequest.Focus.ALBUM -> byAlbum(request.album ?: request.words, request.artist, library)
            SpokenRequest.Focus.SONG -> byTitle(request.title ?: request.words, request.artist, library)
            SpokenRequest.Focus.PLAYLIST -> emptyList()
            SpokenRequest.Focus.ANY -> anyOf(request, library)
        }
    }

    /** The best of [names] for what was said, by its place; null when none fits. For playlists' names. */
    fun nameFor(said: String, names: List<String>): Int? {
        val wanted = TextMatch.fold(said).trim()
        if (wanted.isEmpty()) return null
        val folded = names.map { TextMatch.fold(it).trim() }
        val exact = folded.indexOf(wanted)
        if (exact >= 0) return exact
        val words = TextMatch.words(said)
        return folded.indices.filter { i -> TextMatch.startsWords(folded[i], words) }.minByOrNull { folded[it].length }
    }

    private fun anyOf(request: SpokenRequest, library: List<Song>): List<Song> {
        request.title?.let { title -> byTitle(title, request.artist, library).ifEmpty { null }?.let { return it } }
        request.album?.let { album -> byAlbum(album, request.artist, library).ifEmpty { null }?.let { return it } }
        request.artist?.takeIf { request.title == null && request.album == null }
            ?.let { artist -> byArtist(artist, library).ifEmpty { null }?.let { return it } }
        val said = request.words
        if (said.isBlank()) return emptyList()
        val wanted = TextMatch.fold(said).trim()
        library.filter { TextMatch.fold(it.title).trim() == wanted }.ifEmpty { null }?.let { return it }
        library.filter { isArtist(it, wanted) }.ifEmpty { null }?.let { return it }
        library.filter { it.albumName != null && TextMatch.fold(it.albumName).trim() == wanted }.ifEmpty { null }?.let { return inAlbumOrder(it) }
        return holding(library, said, TextMatch::searchText)
    }

    private fun byTitle(title: String, artist: String?, library: List<Song>): List<Song> {
        val from = if (artist.isNullOrBlank()) library else holding(library, artist) { it.artist }
        val wanted = TextMatch.fold(title).trim()
        return from.filter { TextMatch.fold(it.title).trim() == wanted }.ifEmpty { holding(from, title) { it.title } }
            .takeIf { title.isNotBlank() }.orEmpty()
    }

    private fun byArtist(artist: String, library: List<Song>): List<Song> {
        if (artist.isBlank()) return emptyList()
        val wanted = TextMatch.fold(artist).trim()
        return library.filter { isArtist(it, wanted) }.ifEmpty { holding(library, artist) { it.artist } }
    }

    private fun byAlbum(album: String, artist: String?, library: List<Song>): List<Song> {
        if (album.isBlank()) return emptyList()
        val from = library.filter { it.albumName != null && (artist.isNullOrBlank() || TextMatch.startsWords(TextMatch.searchText(it), TextMatch.words(artist))) }
        val wanted = TextMatch.fold(album).trim()
        val found = from.filter { TextMatch.fold(it.albumName!!).trim() == wanted }
            .ifEmpty { holding(from, album) { it.albumName!! } }
        return inAlbumOrder(found)
    }

    /** The songs whose [text] has every word of [said]. */
    private fun holding(songs: List<Song>, said: String, text: (Song) -> String): List<Song> {
        val words = TextMatch.words(said)
        return if (words.isEmpty()) emptyList() else songs.filter { TextMatch.startsWords(text(it), words) }
    }

    private fun isArtist(song: Song, wanted: String): Boolean =
        TextMatch.fold(song.artist).trim() == wanted || TextMatch.fold(LibraryGroups.artistOf(song)).trim() == wanted

    /** The songs of the first album among [songs], in its track order. */
    private fun inAlbumOrder(songs: List<Song>): List<Song> {
        val key = songs.firstNotNullOfOrNull(LibraryGroups::albumKeyOf) ?: return songs
        return LibraryGroups.songsOf(key, songs)
    }
}
