package com.fahadali.onemusic.ui.library.smart

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.library.SmartRules
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.LibraryScreens
import com.fahadali.onemusic.screens.Screens
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Playlists that fill themselves, with a phone's made-up songs: filled once they are made, again when a rule or a heart changes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class SmartPlaylistsTest {

    private val graph get() = Screens.app().graph

    /** Null until the list, which follows the store a moment later, has the playlist. */
    private fun titles(id: String): List<String>? = graph.playlists.playlists.value.orEmpty().firstOrNull { it.id == id }?.entries?.map { it.song.title }

    private fun becomes(id: String, wanted: List<String>) {
        Screens.settleUntil(20_000) { titles(id) == wanted }
        assertEquals(wanted, titles(id))
    }

    @Test
    fun `it fills itself, and follows its rules and the hearts`() {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = null)
        val byAda = LibraryScreens.songs().filter { it.artist == "Ada Ferreira" }.map { it.title }.sorted()
        val id = runBlocking { graph.playlists.createSmart("Mine", SmartRules(artist = "ferreira", order = SmartRules.Order.TITLE)) }!!
        graph.smartPlaylists.start(graph.appScope)
        becomes(id, byAda)

        runBlocking { graph.playlists.setRules(id, SmartRules(artist = "ferreira", order = SmartRules.Order.TITLE, limit = 1)) }
        becomes(id, byAda.take(1))

        // Only favourites: none yet, then one.
        runBlocking { graph.playlists.setRules(id, SmartRules(favourites = true)) }
        becomes(id, emptyList())
        val liked = LibraryScreens.songs().first()
        runBlocking { graph.favourites.toggle(liked) }
        becomes(id, listOf(liked.title))
    }

    @Test
    fun `its page counts what the rules take`() {
        Screens.prepare()
        LibraryScreens.seedSongs(nowPlaying = null)
        val all = LibraryScreens.songs()
        assertEquals(all.count { it.artist == "Lena Marsh" }, runBlocking { graph.smartPlaylists.count(SmartRules(artist = "Lena Marsh")) })
        assertEquals(0, runBlocking { graph.smartPlaylists.count(SmartRules(artist = "Nobody")) })
    }

    @Test
    fun `a playlist made by hand cannot be given rules`() {
        val id = runBlocking { graph.playlists.create("By hand")!!.also { graph.playlists.setRules(it, SmartRules(favourites = true)) } }
        // The list follows the store a moment later.
        Screens.settleUntil(10_000) { graph.playlists.playlists.value.orEmpty().any { it.id == id } }
        assertNull(graph.playlists.playlists.value.orEmpty().first { it.id == id }.rules)
    }
}
