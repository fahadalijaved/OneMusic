package com.fahadali.onemusic.ui.spotify

import android.content.res.Resources
import com.fahadali.onemusic.R
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.ui.shelf.CardKind
import com.fahadali.onemusic.ui.shelf.CardTarget
import com.fahadali.onemusic.ui.shelf.PageItem
import com.fahadali.onemusic.ui.shelf.ShelfCard
import com.fahadali.onemusic.ui.shelf.ShelfChip

internal enum class SpotifyChip(override val labelRes: Int) : ShelfChip {
    CANCEL(android.R.string.cancel),
    REVIEW(R.string.spotify_review_action),
    DISMISS(R.string.spotify_dismiss),
    SHUFFLE(R.string.spotify_shuffle),
    LIKED(R.string.spotify_liked),
    IMPORT(R.string.spotify_import),
    CONNECT(R.string.soloist_title),
}

/** Saved music is playable. Synced playlists without a local copy lead to the match preview. */
internal data class SpotifyHome(
    val items: List<PageItem> = emptyList(),
    val songs: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
) {
    companion object {
        private val colours = intArrayOf(0xff21745f.toInt(), 0xff495799.toInt(), 0xff994668.toInt(),
            0xff326781.toInt(), 0xff805343.toInt(), 0xff694a94.toInt())

        fun build(res: Resources, saved: List<Playlist>, library: List<Pair<String, String>>, connect: Boolean = false): SpotifyHome {
            val playlists = saved.filter { it.spotifyId != null }.sortedByDescending { it.modified }
            val imported = playlists.mapTo(hashSetOf()) { it.spotifyId }
            val other = library.filterNot { it.first in imported }
            if (playlists.isEmpty() && other.isEmpty()) return SpotifyHome()
            val unknown = res.getString(R.string.unknown_artist)
            val songs = playlists.flatMap { it.entries }.sortedByDescending { it.added }
                .distinctBy { it.song.key }.map { it.song.toSong(unknown) }
            val items = mutableListOf<PageItem>()
            items += PageItem.Chips(buildList {
                if (songs.isNotEmpty()) add(SpotifyChip.SHUFFLE)
                if (SpotifyBrowserActivity.LIKED in imported) add(SpotifyChip.LIKED)
                add(SpotifyChip.IMPORT)
                if (connect) add(SpotifyChip.CONNECT)
            })
            fun heading(key: String, title: Int) {
                items += PageItem.Header(key, res.getString(title), false, "", afterShortcuts = items.size == 1)
            }
            if (songs.isNotEmpty()) {
                heading("songs", R.string.spotify_imported_songs)
                items += PageItem.Shelf("songs", CardKind.ROW, songs.map { song ->
                    ShelfCard(song.videoId, CardKind.ROW, song.title, song.artist, song.thumbnailUrl,
                        CardTarget.Play(song), moreDescription = res.getString(R.string.row_more, song.title))
                })
            }
            if (playlists.isNotEmpty()) {
                heading("playlists", R.string.spotify_imported_playlists)
                items += PageItem.Shelf("playlists", CardKind.SQUARE, playlists.map { list ->
                    val count = list.entries.size
                    val artwork = list.cover ?: list.entries.firstNotNullOfOrNull { it.song.artworkUrl }
                    ShelfCard(list.id, CardKind.SQUARE, list.title, res.getQuantityString(R.plurals.tracks_count, count, count),
                        artwork, CardTarget.Kept(list.id), moreDescription = res.getString(R.string.row_more, list.title))
                })
            }
            if (other.isNotEmpty()) {
                heading("library", R.string.spotify_discover_playlists)
                for ((key, title) in other) {
                    val card = ShelfCard(key, CardKind.SQUARE, title, "", null, CardTarget.None)
                    items += PageItem.Tile(card, colours[Math.floorMod(key.hashCode(), colours.size)])
                }
            }
            return SpotifyHome(items, songs, playlists)
        }
    }
}
