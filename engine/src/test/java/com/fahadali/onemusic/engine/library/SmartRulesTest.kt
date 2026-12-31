package com.fahadali.onemusic.engine.library

import com.fahadali.onemusic.engine.library.SmartRules.Candidate
import com.fahadali.onemusic.engine.library.SmartRules.Order
import com.fahadali.onemusic.engine.model.Song
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which songs a playlist that fills itself takes, and that filling it is no edit of the listener's. */
class SmartRulesTest {

    private val now = 1_800_000_000L
    private fun ago(days: Int) = now - days * 86_400L

    private fun song(id: String, title: String, artist: String = "Ada", year: Int? = null, genre: String? = null) =
        Song(id, title, artist, null, "3:00", year = year, genre = genre)

    private val all = listOf(
        Candidate(song("1", "New", year = 2025, genre = "Rock; Pop"), ago(2), 0, 0, favourite = false, onPhone = true),
        Candidate(song("2", "Worn", "Milo, Ada", 1994, "Jazz"), ago(400), 40, ago(1), favourite = true, onPhone = true),
        Candidate(song("3", "Forgotten", "Lena", 1999, "pop"), ago(300), 9, ago(200), favourite = true, onPhone = false),
        Candidate(song("4", "Unknown", "Lena"), 0, 1, ago(20), favourite = false, onPhone = false),
    )

    private fun titles(rules: SmartRules) = rules.pick(all, now).map { it.title }

    @Test
    fun everyRuleNarrowsTheListAndTogetherTheyAllCount() {
        assertEquals("no rule: all, the newest first", listOf("New", "Forgotten", "Worn", "Unknown"), titles(SmartRules()))
        assertEquals(listOf("New"), titles(SmartRules(addedDays = 30)))
        assertEquals("never played", listOf("New"), titles(SmartRules(plays = 0)))
        assertEquals(listOf("Forgotten", "Worn"), titles(SmartRules(plays = 5)))
        assertEquals("not in 90 days, or never", listOf("New", "Forgotten"), titles(SmartRules(restedDays = 90)))
        assertEquals(listOf("Forgotten"), titles(SmartRules(favourites = true, restedDays = 90)))
        assertEquals(listOf("New", "Worn"), titles(SmartRules(onPhone = true)))
        assertEquals("one artist of several", listOf("New", "Worn"), titles(SmartRules(artist = "ada ")))
        assertEquals("one genre of several, in any letters", listOf("New", "Forgotten"), titles(SmartRules(genre = "Pop")))
        assertEquals("a year that is not known is in none", listOf("Forgotten", "Worn"), titles(SmartRules(yearFrom = 1990, yearTo = 1999)))
    }

    @Test
    fun theOrderAndTheLimit() {
        assertEquals(listOf("Worn", "Forgotten"), titles(SmartRules(order = Order.MOST_PLAYED, limit = 2)))
        assertEquals(listOf("New", "Forgotten", "Unknown", "Worn"), titles(SmartRules(order = Order.LONGEST_RESTED)))
        assertEquals(listOf("Forgotten", "New", "Unknown", "Worn"), titles(SmartRules(order = Order.TITLE)))
        val mixed = SmartRules(order = Order.SHUFFLED)
        assertEquals("the same all day", mixed.pick(all, now), mixed.pick(all.reversed(), now + 60))
        assertNotEquals("another mix on some other day", mixed.pick(all, now), (1..10).map { mixed.pick(all, now + it * 86_400L) }.first { it != mixed.pick(all, now) })
        assertFalse(SmartRules(order = Order.TITLE, limit = 25).any)
        assertTrue(SmartRules(favourites = true).any)
    }

    @Test
    fun fillingAPlaylistKeepsItsPlaceItsTimeAndTheEntriesThatStay() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var clock = 1_000L
        val store = PlaylistStore(Files.createTempDirectory("lists").resolve("p.json").toFile(), scope, clock = { clock })
        val id = store.create("Mine", emptyList())!!
        val smart = store.createSmart("Fresh", SmartRules(addedDays = 30))!!
        clock = 9_000L
        val songs = all.map { it.song }
        assertTrue(store.fill(mapOf(smart to songs.take(2), id to songs)))
        assertEquals(listOf("New", "Worn"), store.get(smart)!!.entries.map { it.song.title })
        assertEquals("filling is no edit", 1_000L, store.get(smart)!!.modified)
        assertEquals("a list of the listener's own is never filled", 0, store.get(id)!!.entries.size)
        val kept = store.get(smart)!!.entries[1].entryId
        assertTrue(store.fill(mapOf(smart to listOf(songs[1], songs[2]))))
        assertEquals("a song that stays keeps its entry", kept, store.get(smart)!!.entries[0].entryId)
        assertFalse("nothing new", store.fill(mapOf(smart to listOf(songs[1], songs[2]))))
        assertTrue(store.setRules(smart, SmartRules(plays = 0)))
        assertEquals(0, store.get(smart)!!.rules?.plays)
        assertNull(store.get(id)!!.rules)
        scope.cancel()
    }
}
