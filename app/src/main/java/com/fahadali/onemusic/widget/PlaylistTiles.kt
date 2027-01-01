package com.fahadali.onemusic.widget

import com.fahadali.onemusic.engine.library.Favourite
import com.fahadali.onemusic.engine.library.LibraryGroups
import com.fahadali.onemusic.engine.library.Pin
import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.ui.library.list.SmartList
import org.json.JSONArray
import org.json.JSONObject

/** What a tile of the playlist widget plays, and how it looks. */
data class PlaylistTile(
    /** A library key, a playlist's id, a YouTube Music browse id ([online]) or [FAVOURITES]. */
    val key: String,
    val title: String,
    val art: String? = null,
    val online: Boolean = false,
    /** An artist: a round picture. */
    val round: Boolean = false,
    /** How many songs are in it, where that is known. */
    val songs: Int? = null,
) {
    /** Whether the queue was made from this list. */
    fun isSourceOf(now: NowPlaying): Boolean = !now.idle && now.from == NowPlaying.from(key.takeIf { it != FAVOURITES }, title)

    /**
     * It is there whether or not it is pinned or among the listener's own playlists: a page of YouTube Music's, an album, artist or folder on
     * the phone, or a list the app keeps by itself.
     */
    private val lasts: Boolean get() = online || LibraryGroups.kindOf(key) != null || SmartList.byKey(key) != null

    companion object {
        const val FAVOURITES = "favourites"

        /**
         * The tiles in the order they show: what the listener pinned, Favourites once there are any, then their own playlists, the one
         * changed last first. Empty playlists are left out (there is nothing to play), and nothing shows twice.
         */
        fun of(pins: List<Pin>, favourites: List<Favourite>, playlists: List<Playlist>, favouritesTitle: String): List<PlaylistTile> = buildList {
            pins.mapTo(this) { PlaylistTile(it.key, it.title, it.art, it.online, it.round) }
            if (favourites.isNotEmpty()) add(PlaylistTile(FAVOURITES, favouritesTitle, songs = favourites.size))
            playlists.filter { it.entries.isNotEmpty() }.sortedByDescending { it.modified }.mapTo(this, ::of)
        }.distinctBy { it.key }

        fun of(list: Playlist) = PlaylistTile(list.id, list.title, list.cover ?: list.entries.firstNotNullOfOrNull { it.song.artworkUrl }, songs = list.entries.size)

        /**
         * What a widget with [picked] lists shows: each as it is now (its name and cover may have changed), one that is not a playlist of the
         * listener's as it was picked. A playlist that was deleted is left out; with none of them left it is as if none had been picked.
         */
        fun shown(picked: List<PlaylistTile>?, byItself: List<PlaylistTile>, own: List<PlaylistTile>): List<PlaylistTile> =
            left(picked, byItself, own).ifEmpty { byItself }

        /** Those of [picked] there still are. */
        fun left(picked: List<PlaylistTile>?, byItself: List<PlaylistTile>, own: List<PlaylistTile>): List<PlaylistTile> {
            val now = (byItself + own).associateBy { it.key }
            return picked.orEmpty().mapNotNull { now[it.key] ?: it.takeIf(PlaylistTile::lasts) }
        }

        fun write(lists: List<PlaylistTile>): String = JSONArray().apply {
            for (list in lists) put(JSONObject().put("k", list.key).put("t", list.title).put("a", list.art).put("o", list.online).put("r", list.round))
        }.toString()

        fun read(text: String): List<PlaylistTile> = runCatching {
            val all = JSONArray(text)
            List(all.length()) { i ->
                val one = all.getJSONObject(i)
                PlaylistTile(one.getString("k"), one.optString("t"), one.optString("a").ifEmpty { null }, one.optBoolean("o"), one.optBoolean("r"))
            }
        }.getOrDefault(emptyList())
    }
}
