package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.model.ROW_ART_PX
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.artworkAt
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import com.fahadali.onemusic.ui.library.list.LibraryItem
import com.fahadali.onemusic.ui.library.list.LibraryListViewModel.Event
import com.fahadali.onemusic.ui.library.list.LibraryLists
import com.fahadali.onemusic.ui.library.list.ListModel
import com.fahadali.onemusic.ui.library.list.ListPlayback
import kotlinx.coroutines.CancellationException

/**
 * Add to playlist's rows: New playlist, the queue and the favourites, in One UI 9.5's order, and OneMusic's playlists (the one changed
 * last on top); then, signed in, a "YouTube Music"
 * group: New YouTube Music playlist and the account's playlists. Only YouTube Music songs can go in those: with none among the songs
 * picked (or offline) the group is shown dimmed, and says why.
 */
object AddToPlaylistRows {

    /** The texts the rows need (the app's strings; plain words in tests). */
    interface Words {
        fun count(size: Int): String
        fun youTubePlaylist(count: Int?): String
        val heading: String
        val onlyOnline: String
    }

    /** The account's side: its [playlists], how many of the picked songs are YouTube Music's ([songs]), and the connection. */
    data class Online(val playlists: List<UserPlaylist>, val songs: Int, val connected: Boolean = true) {
        val usable: Boolean get() = songs > 0 && connected
    }

    /**
     * The account's own playlists among [playlists] (the library lists saved ones too, which refuse songs): those whose line names
     * the account (one of its [names], or "You") as their owner ("Playlist • Alex • 12 songs"). Should none of them name it (a line
     * written otherwise), all are kept, as before, and a refusal is named after the add.
     */
    fun owned(playlists: List<UserPlaylist>, names: Set<String>): List<UserPlaylist> {
        val owners = (names + YOU).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val mine = playlists.filter { playlist -> playlist.subtitle.split(SEPARATOR).any { it.trim().lowercase() in owners } }
        return mine.ifEmpty { playlists }
    }

    private const val SEPARATOR = "•"
    private const val YOU = "You"

    /** [favourites]: the songs may go there (not when they were picked among the favourites). */
    fun model(local: List<Playlist>, arts: (Playlist) -> List<String>, online: Online?, words: Words, favourites: Boolean = true): ListModel {
        val rows = ArrayList<LibraryItem>(local.size + (online?.playlists?.size ?: 0) + 6)
        rows += LibraryItem.NewPlaylistRow
        rows += LibraryItem.PlaceRow(LibraryItem.PlaceRow.Place.QUEUE)
        if (favourites) rows += LibraryItem.PlaceRow(LibraryItem.PlaceRow.Place.FAVOURITES)
        local.sortedByDescending { it.modified }.forEach { playlist ->
            rows += LibraryItem.PlaylistRow(
                key = playlist.id,
                title = playlist.title,
                subtitle = words.count(playlist.entries.size),
                arts = arts(playlist),
                id = LibraryItem.groupId(playlist.id),
                playlistId = playlist.id,
                count = NAME_ONLY,
            )
        }
        if (online != null) {
            rows += LibraryItem.Section(words.heading, LibraryItem.sectionId(words.heading, 0))
            rows += LibraryItem.NewOnlinePlaylistRow(enabled = online.usable)
            for (playlist in online.playlists.distinctBy { it.playlistId }) {
                val key = LibraryLists.ONLINE_PLAYLIST_PREFIX + playlist.browseId
                rows += LibraryItem.PlaylistRow(
                    key = key,
                    title = playlist.title,
                    subtitle = words.youTubePlaylist(LibraryLists.songCountOf(playlist.subtitle)),
                    arts = listOfNotNull(playlist.thumbnailUrl.artworkAt(ROW_ART_PX)),
                    id = LibraryItem.groupId(key),
                    online = playlist.browseId,
                    unavailable = !online.usable,
                    count = NAME_ONLY,
                )
            }
            if (online.songs == 0) rows += LibraryItem.Caption(words.onlyOnline, ONLY_ONLINE_ID)
        }
        return ListModel(0, rows, emptyList())
    }

    private const val ONLY_ONLINE_ID = -70L

    /** The rows are one line, with nothing at its end. */
    private const val NAME_ONLY = ""
}

/** Songs to the queue and to the favourites from the Add to playlist page, as the lists' own menus do it; what came of it, to be said. */
object PlaceAdds {

    /** [songs] in their order after those already added to the queue by hand; with nothing in the queue, they play. */
    suspend fun queue(songs: List<Song>, playback: ListPlayback, source: QueueSource): Event {
        val result = playback.addAllToQueue(songs, next = false, source)
        return if (result.failed) Event.PlayFailed else Event.QueuedMany(result)
    }

    /** All of [songs] into the favourites; [add] says how many were not there before. */
    suspend fun favourites(songs: List<Song>, add: suspend (List<Song>) -> Int): Event = Event.FavouritesAdded(add(songs), songs.size)
}

/**
 * Songs into YouTube Music playlists: one request per playlist, so one refusing does not stop the others, and what the page says
 * after: where they went, and by name where they did not.
 */
object OnlinePlaylistAdds {

    /** Where the songs went ([added]) and did not ([failed]), by playlist title. */
    data class Outcome(val added: List<String>, val failed: List<String>)

    /** The texts of the snackbar (the app's strings; plain words in tests). */
    interface Words {
        fun addedTo(names: String): String
        fun failed(names: String): String
        fun partly(added: String, failed: String): String
        fun join(first: String, second: String): String
    }

    /** [videoIds] into each of [targets] (playlist id to its title), one [call] per playlist. */
    suspend fun add(
        targets: List<Pair<String, String>>,
        videoIds: List<String>,
        call: suspend (playlistId: String, videoIds: List<String>) -> Result<*>,
    ): Outcome {
        val added = ArrayList<String>()
        val failed = ArrayList<String>()
        for ((id, title) in targets) {
            val result = try {
                call(id, videoIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure<Unit>(e)
            }
            if (result.isSuccess) added += title else failed += title
        }
        return Outcome(added, failed)
    }

    /** "Added to Road trip", "Couldn't add to Road trip", or (some refused) "Added to Road trip. Couldn't add to Evening". */
    fun text(outcome: Outcome, words: Words): String {
        val added = outcome.added.reduceOrNull(words::join)
        val failed = outcome.failed.reduceOrNull(words::join)
        return when {
            failed == null -> words.addedTo(added.orEmpty())
            added == null -> words.failed(failed)
            else -> words.partly(added, failed)
        }
    }
}
