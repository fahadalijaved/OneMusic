package com.fahadali.onemusic.engine.soundtrack

import com.fahadali.onemusic.engine.library.StoredSong
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.stats.NameEntry
import com.fahadali.onemusic.engine.stats.StoredBucket
import com.fahadali.onemusic.engine.stats.TrackEntry
import com.fahadali.onemusic.engine.youtube.model.ArtistPage
import com.fahadali.onemusic.engine.youtube.model.HomeShelf
import com.fahadali.onemusic.engine.youtube.model.LikeStatus
import com.fahadali.onemusic.engine.youtube.model.ShelfItem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each soundtrack is made of, and that it stays the same for a day. */
class SoundtracksTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file: File = Files.createTempDirectory("soundtracks").resolve("s.json").toFile()

    /** A Tuesday. */
    private var today = LocalDate.of(2026, 6, 9)
    private var months = listOf<StoredBucket>()
    private var hearts = listOf<StoredSong>()
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    private var disliked = emptySet<String>()
    private var online = true

    /** An id as YouTube's are: eleven letters. */
    private fun id(name: String) = name.replace(' ', '-').padEnd(11, '_').take(11)

    private fun song(name: String, artist: String = "Ada") = Song(videoId = id(name), title = name, artist = artist, thumbnailUrl = null)

    private fun track(name: String, artist: String = "Ada", plays: Int = 5, id: String = id(name)) = TrackEntry(id, name, artist, ms = plays * 200_000L, plays = plays)

    private fun item(id: String, line: String = "") = ShelfItem("Card $id", line, "https://art/$id", null, id)

    private val pages = HashMap<String, ArtistPage>()
    private val lists = HashMap<String, List<Song>>()
    private val radios = HashMap<String, List<Song>>()
    private var shelf = emptyList<ShelfItem>()

    private fun <T> answer(name: String, what: () -> T?): Result<T> {
        asked += name
        if (!online) return Result.failure(IOException("offline"))
        return what()?.let { Result.success(it) } ?: Result.failure(IOException("nothing there"))
    }

    private fun soundtracks() = Soundtracks(
        file, scope, Dispatchers.IO, { months }, { hearts },
        SoundtrackFetchers(
            radio = { seed -> answer("radio:$seed") { radios[seed] } },
            seedFor = { local -> answer("match:${local.title}") { song(local.title, local.artist) } },
            artistNamed = { name -> answer("name:$name") { "UC$name" } },
            artist = { page -> answer("artist:$page") { pages[page] } },
            moodShelves = { mood -> answer("mood:$mood") { listOf(HomeShelf("Lists", shelf)) } },
            songsOf = { list -> answer("songs:$list") { lists[list] } },
        ),
        likeOf = { if (it in disliked) LikeStatus.DISLIKE else null }, today = { today },
    )

    private fun of(kind: Soundtrack, mood: Mood = Mood.RELAX, from: Soundtracks = soundtracks()) = runBlocking { from.of(kind, mood).songs.map { it.title } }

    @Test
    fun whatIsNewToYouHasNothingYouPlayedOrMarkedHoweverItIsWritten() {
        months = listOf(StoredBucket(month = "2026-06", tracks = listOf(track("Halo"))), StoredBucket(month = "2024-01", tracks = listOf(track("Old one", "Ben"))))
        hearts = listOf(StoredSong(id("Heart"), title = "Heart", artist = "Cleo"))
        radios[id("Halo")] = listOf(song("Halo"), song("Halo (Live)", "Ada, Ben"), song("Old one", "Ben"), song("First", "Dan"), song("No", "Eva"), song("Second", "Dan"))
        radios[id("Heart")] = listOf(song("Heart", "Cleo"), song("Third", "Finn"), song("First", "Dan"))
        disliked = setOf(id("No"))
        assertEquals(setOf("First", "Second", "Third"), of(Soundtrack.NEW_TO_YOU).toSet())
        assertEquals("each once", 3, of(Soundtrack.NEW_TO_YOU).size)
    }

    @Test
    fun noArtistFillsWhatIsNewToYou() {
        months = listOf(StoredBucket(month = "2026-06", tracks = listOf(track("Halo"))))
        radios[id("Halo")] = (1..9).map { song("By Dan $it", "Dan") } + song("By Eva", "Eva")
        assertEquals(listOf("By Dan 1", "By Dan 2", "By Dan 3", "By Eva"), of(Soundtrack.NEW_TO_YOU))
    }

    @Test
    fun aLongMixTakesTurnsBetweenYourSongsAndHasThemInIt() {
        months = listOf(StoredBucket(month = "2026-06", tracks = listOf(track("Halo"), track("Bye", "Ben"))))
        radios[id("Halo")] = listOf(song("Halo"), song("Like Halo"))
        radios[id("Bye")] = listOf(song("Bye", "Ben"), song("Like Bye"))
        val mix = of(Soundtrack.LONG_MIX)
        assertEquals(setOf("Halo", "Bye"), mix.take(2).toSet())
        assertEquals(setOf("Like Halo", "Like Bye"), mix.drop(2).toSet())
    }

    @Test
    fun aSongOnThePhoneLeadsToTheOneOnYouTubeMusic() {
        months = listOf(StoredBucket(month = "2026-06", tracks = listOf(track("Halo", id = "content://media/external/audio/media/7"))))
        radios[id("Halo")] = listOf(song("Like Halo"))
        assertEquals(listOf("Halo", "Like Halo"), of(Soundtrack.LONG_MIX))
        assertTrue("match:Halo" in asked)
    }

    @Test
    fun yourArtistsNewestOfThisYear() {
        months = listOf(StoredBucket(month = "2026-06", artists = listOf(NameEntry("a", "Ada", ms = 9), NameEntry("b", "Ben", ms = 5))))
        hearts = listOf(StoredSong(id("Heart"), title = "Heart", artist = "Ada", artistId = "UCada"))
        pages["UCada"] = ArtistPage(emptyList(), null, listOf(HomeShelf("Albums", listOf(item("MPREb_1", "Album • 2026"), item("MPREb_2", "Single • 2019"), item("VLx", "2026")))))
        pages["UCBen"] = ArtistPage(emptyList(), null, listOf(HomeShelf("Singles", listOf(item("MPREb_3", "Single • 2026")))))
        lists["MPREb_1"] = (1..9).map { song("Ada $it") }
        lists["MPREb_3"] = listOf(song("Ben 1", "Ben"))
        val made = runBlocking { soundtracks().of(Soundtrack.YOUR_ARTISTS, Mood.RELAX).songs }
        assertEquals("by turns, and not a whole album", listOf("Ada 1", "Ben 1", "Ada 2", "Ada 3", "Ada 4"), made.map { it.title })
        assertEquals("songs of an album come without its cover", "https://art/MPREb_1", made.first().thumbnailUrl)
        assertTrue("a known page is not looked for by name", "name:Ada" !in asked && "name:Ben" in asked)
    }

    @Test
    fun aMoodIsOneOfItsPlaylistsAndAnotherIsTakenForOneThatIsGone() {
        shelf = listOf(item("VLgone"), item("VLhere"), item("UCartist"))
        lists["VLhere"] = (1..8).map { song("Calm $it") }
        assertEquals((1..8).map { "Calm $it" }.toSet(), of(Soundtrack.MOOD).toSet())
        assertTrue("songs:UCartist" !in asked)
    }

    @Test
    fun itStaysTheSameForADayAndTheNextDaysIsAnother() {
        shelf = listOf(item("VLhere"))
        lists["VLhere"] = (1..40).map { song("Calm $it") }
        val first = soundtracks()
        val monday = of(Soundtrack.MOOD, from = first)
        runBlocking { first.flush() }
        online = false
        assertEquals("after a restart and without the network", monday, of(Soundtrack.MOOD))
        assertEquals("another mood is not made yet", emptyList<String>(), of(Soundtrack.MOOD, Mood.SLEEP))
        online = true
        today = today.plusDays(1)
        assertNotEquals(monday, of(Soundtrack.MOOD))
    }

    @Test
    fun whatCouldNotBeMadeIsTriedAgain() {
        shelf = listOf(item("VLhere"))
        lists["VLhere"] = (1..8).map { song("Calm $it") }
        online = false
        val one = soundtracks()
        assertEquals(emptyList<String>(), of(Soundtrack.MOOD, from = one))
        online = true
        assertEquals(8, of(Soundtrack.MOOD, from = one).size)
    }

    @Test
    fun aSongDislikedSinceIsNotInItAnyMore() {
        shelf = listOf(item("VLhere"))
        lists["VLhere"] = (1..8).map { song("Calm $it") }
        val one = soundtracks()
        val first = of(Soundtrack.MOOD, from = one)
        disliked = setOf(id("Calm 3"))
        assertEquals(first - "Calm 3", of(Soundtrack.MOOD, from = one))
    }

    @Test
    fun withOnlySongsOnThePhoneNoNetworkIsSaidToo() {
        months = listOf(StoredBucket(month = "2026-06", tracks = listOf(track("Halo", id = "content://media/external/audio/media/7"))))
        online = false
        assertTrue(runBlocking { soundtracks().of(Soundtrack.LONG_MIX, Mood.RELAX) }.missed)
    }

    @Test
    fun nothingNewIsNotTheSameAsNoNetwork() = runBlocking {
        months = listOf(StoredBucket(month = "2026-06", artists = listOf(NameEntry("a", "Ada", ms = 9))))
        pages["UCAda"] = ArtistPage(emptyList(), null, listOf(HomeShelf("Albums", listOf(item("MPREb_1", "Album • 2019")))))
        val quiet = soundtracks().of(Soundtrack.YOUR_ARTISTS, Mood.RELAX)
        assertTrue("no release this year", quiet.songs.isEmpty() && !quiet.missed)
        online = false
        assertTrue(soundtracks().of(Soundtrack.YOUR_ARTISTS, Mood.RELAX).missed)
        months = emptyList()
        assertTrue("nothing played yet", !soundtracks().of(Soundtrack.NEW_TO_YOU, Mood.RELAX).missed)
    }

    @Test
    fun theDayBeginsWithWhatIsNewToYouFridaysWithReleasesAndElseWithWhatThereIs() = runBlocking {
        months = listOf(StoredBucket(month = "2026-06", tracks = listOf(track("Halo")), artists = listOf(NameEntry("a", "Ada", ms = 9))))
        radios[id("Halo")] = (1..6).map { song("New $it", "Artist $it") }
        pages["UCAda"] = ArtistPage(emptyList(), null, listOf(HomeShelf("Albums", listOf(item("MPREb_1", "Album • 2026"), item("MPREb_2", "Album • 2026")))))
        lists["MPREb_1"] = (1..4).map { song("Out $it") }
        lists["MPREb_2"] = (5..8).map { song("Out $it") }
        val one = soundtracks()
        assertEquals(Soundtrack.NEW_TO_YOU, one.ofTheDay(Mood.WAKE)?.first)
        today = LocalDate.of(2026, 6, 12)
        assertEquals("a Friday", Soundtrack.YOUR_ARTISTS, one.ofTheDay(Mood.WAKE)?.first)
        months = emptyList()
        today = today.plusDays(1)
        shelf = listOf(item("VLhere"))
        lists["VLhere"] = (1..8).map { song("Calm $it") }
        assertEquals("nothing played yet", Soundtrack.MOOD, one.ofTheDay(Mood.WAKE)?.first)
        today = today.plusDays(1)
        online = false
        assertNull(one.ofTheDay(Mood.WAKE))
    }

    @Test
    fun theTimeOfDayHasItsMood() {
        assertEquals(listOf(Mood.SLEEP, Mood.WAKE, Mood.FOCUS, Mood.RELAX, Mood.SLEEP), listOf(4, 5, 11, 17, 22).map(Mood::at))
    }
}
