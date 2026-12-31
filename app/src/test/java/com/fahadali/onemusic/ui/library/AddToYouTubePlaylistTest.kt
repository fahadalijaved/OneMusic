package com.fahadali.onemusic.ui.library

import com.fahadali.onemusic.engine.library.Playlist
import com.fahadali.onemusic.engine.youtube.model.UserPlaylist
import com.fahadali.onemusic.ui.library.list.LibraryItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Add to playlist with the account's playlists: OneMusic's group, then (signed in) the YouTube Music group, dimmed and explained when
 * none of the songs is YouTube Music's; one request per playlist, and the snackbar naming the playlists that refused the songs.
 */
class AddToYouTubePlaylistTest {

    private object Words : AddToPlaylistRows.Words {
        override fun count(size: Int) = "$size songs"
        override fun youTubePlaylist(count: Int?) = if (count == null) "YouTube Music" else "YouTube Music · $count songs"
        override val heading = "YouTube Music"
        override val onlyOnline = "Only YouTube Music songs"
    }

    private object Snack : OnlinePlaylistAdds.Words {
        override fun addedTo(names: String) = "Added to $names"
        override fun failed(names: String) = "Couldn't add to $names"
        override fun partly(added: String, failed: String) = "Added to $added. Couldn't add to $failed"
        override fun join(first: String, second: String) = "$first, $second"
    }

    private val local = listOf(
        Playlist("p1", "Older", created = 1, modified = 1),
        Playlist("p2", "Newer", created = 1, modified = 5),
    )
    private val account = listOf(
        UserPlaylist("PLa", "Road trip", "Playlist • You • 12 songs", null),
        UserPlaylist("PLb", "Evening", "Playlist • You", null),
    )

    private fun labels(items: List<LibraryItem>) = items.map {
        when (it) {
            LibraryItem.NewPlaylistRow -> "+new"
            is LibraryItem.PlaceRow -> "<${it.place}>"
            is LibraryItem.NewOnlinePlaylistRow -> if (it.enabled) "+online" else "+online(off)"
            is LibraryItem.PlaylistRow -> it.title + if (it.unavailable) "(off)" else ""
            is LibraryItem.Section -> "[${it.label}]"
            is LibraryItem.Caption -> "{${it.text}}"
            else -> it.toString()
        }
    }

    @Test
    fun onlyTheAccountsOwnPlaylistsAreOffered() {
        val library = listOf(
            UserPlaylist("PLmine", "Bedroom pop", "Playlist • Alex • 34 songs", null),
            UserPlaylist("PLyou", "Sunday", "You • 3 songs", null),
            UserPlaylist("PLsaved", "Top 50", "Playlist • Chart Curator • 50 songs", null),
        )
        assertEquals(listOf("PLmine", "PLyou"), AddToPlaylistRows.owned(library, setOf("Alex", "Alex Brand")).map { it.playlistId })
        // A library whose lines never name the account: nothing is hidden (a refusal is named after the add).
        assertEquals(library.drop(2), AddToPlaylistRows.owned(library.drop(2), setOf("Someone")))
    }

    @Test
    fun signedOutOnlyOneMusicsPlaylistsShow() {
        val model = AddToPlaylistRows.model(local, { emptyList() }, null, Words)
        assertEquals(listOf("+new", "<QUEUE>", "<FAVOURITES>", "Newer", "Older"), labels(model.items))
    }

    @Test
    fun signedInTheAccountsGroupFollowsWithItsOwnNewPlaylist() {
        val model = AddToPlaylistRows.model(local, { emptyList() }, AddToPlaylistRows.Online(account, songs = 2), Words)
        assertEquals(listOf("+new", "<QUEUE>", "<FAVOURITES>", "Newer", "Older", "[YouTube Music]", "+online", "Road trip", "Evening"), labels(model.items))
        val road = model.items.filterIsInstance<LibraryItem.PlaylistRow>().single { it.title == "Road trip" }
        assertEquals("YouTube Music · 12 songs", road.subtitle)
        assertTrue("the page's rows are names alone", model.items.filterIsInstance<LibraryItem.PlaylistRow>().all { it.count == "" })
        assertEquals("VLPLa", road.online)
        assertEquals("ids are unique", model.items.size, model.items.map { it.id }.toSet().size)
    }

    @Test
    fun withNoYouTubeMusicSongTheGroupIsDimmedAndSaysWhy() {
        val model = AddToPlaylistRows.model(local, { emptyList() }, AddToPlaylistRows.Online(account, songs = 0), Words)
        assertEquals(
            listOf("+new", "<QUEUE>", "<FAVOURITES>", "Newer", "Older", "[YouTube Music]", "+online(off)", "Road trip(off)", "Evening(off)", "{Only YouTube Music songs}"),
            labels(model.items),
        )
        val offline = AddToPlaylistRows.model(local, { emptyList() }, AddToPlaylistRows.Online(account, songs = 3, connected = false), Words)
        assertTrue(offline.items.filterIsInstance<LibraryItem.PlaylistRow>().filter { it.online != null }.all { it.unavailable })
        assertFalse("offline is not explained as the songs' kind", offline.items.any { it is LibraryItem.Caption })
    }

    @Test
    fun eachPlaylistIsAskedOnceAndTheRefusingOnesAreNamed() = runBlocking {
        val asked = ArrayList<String>()
        val outcome = OnlinePlaylistAdds.add(listOf("PLa" to "Road trip", "PLb" to "Evening", "PLc" to "Gym"), listOf("v1", "v2")) { id, ids ->
            asked += "$id:${ids.size}"
            when (id) {
                "PLb" -> Result.failure<Unit>(IOException("refused"))
                "PLc" -> throw IOException("dropped")
                else -> Result.success(Unit)
            }
        }
        assertEquals(listOf("PLa:2", "PLb:2", "PLc:2"), asked)
        assertEquals(OnlinePlaylistAdds.Outcome(listOf("Road trip"), listOf("Evening", "Gym")), outcome)
        assertEquals("Added to Road trip. Couldn't add to Evening, Gym", OnlinePlaylistAdds.text(outcome, Snack))
        assertEquals("Added to Road trip", OnlinePlaylistAdds.text(OnlinePlaylistAdds.Outcome(listOf("Road trip"), emptyList()), Snack))
        assertEquals("Couldn't add to Evening", OnlinePlaylistAdds.text(OnlinePlaylistAdds.Outcome(emptyList(), listOf("Evening")), Snack))
    }
}
