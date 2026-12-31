package com.fahadali.onemusic.engine.scrobble

import com.fahadali.onemusic.engine.model.Song
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a song is a scrobble, how each site is told, and what waits while a site cannot be reached. */
class ScrobbleTest {

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient()

    @After
    fun close() {
        scope.cancel()
        runCatching { server.shutdown() }
    }

    private fun song(i: Int) = Scrobble("Artist $i", "Song $i", "Album", 200, 1_700_000_000L + i * 300)

    @Test
    fun halfASongOrFourMinutesIsAListenAndUnderHalfAMinuteNever() {
        fun ticks(length: Long): Int? {
            val rule = ScrobbleRule()
            return (1..200).firstOrNull { rule.heard("a", 5_000, length) }
        }
        assertEquals("half of three minutes", 18, ticks(180_000))
        assertEquals("four minutes of an hour", 48, ticks(3_600_000))
        assertNull(ticks(25_000))
        assertEquals("length not known", 48, ticks(0))
        val rule = ScrobbleRule()
        assertEquals(1, (1..100).count { rule.heard("a", 5_000, 60_000) })
        rule.restart("a")
        assertEquals("again on repeat", 1, (1..100).count { rule.heard("a", 5_000, 60_000) })
    }

    @Test
    fun aSongGoesUnderAllItsArtistsOrTheFirstAlone() {
        val song = Song("v", "Duet", "Ada, Milo", null, "3:20", albumName = " ")
        assertEquals("Ada, Milo", Scrobble.of(song, 0, 5, mainArtist = false)?.artist)
        assertEquals("Ada", Scrobble.of(song, 0, 5, mainArtist = true)?.artist)
        assertEquals(200, Scrobble.of(song, 0, 5, mainArtist = false)?.seconds)
        assertNull("no album is not an empty one", Scrobble.of(song, 0, 5, mainArtist = false)?.album)
        assertNull(Scrobble.of(song.copy(artist = ""), 0, 5, mainArtist = false))
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", Scrobble.of(song.copy(videoId = "dQw4w9WgXcQ"), 0, 5, mainArtist = false)?.link)
    }

    @Test
    fun listenBrainzGetsOneOrManyAndNoTimeForWhatPlaysNow() {
        val site = ListenBrainz(http, "token", "1.0")
        val now = site.body("playing_now", listOf(song(1)), dated = false)
        assertFalse("listened_at" in now["payload"]!!.jsonArray[0].jsonObject)
        val many = site.body("import", listOf(song(1), song(2)), dated = true)["payload"]!!.jsonArray
        assertEquals(listOf("1700000300", "1700000600"), many.map { it.jsonObject["listened_at"]!!.jsonPrimitive.content })
        val linked = site.body("single", listOf(song(1).copy(link = "https://music.youtube.com/watch?v=x")), dated = true)["payload"]!!.jsonArray[0].jsonObject
        assertEquals("https://music.youtube.com/watch?v=x", linked["track_metadata"]!!.jsonObject["additional_info"]!!.jsonObject["origin_url"]!!.jsonPrimitive.content)
        assertEquals("Artist 2", many[1].jsonObject["track_metadata"]!!.jsonObject["artist_name"]!!.jsonPrimitive.content)
    }

    @Test
    fun lastFmsCallsAreSigned() {
        // Made with the fields in any order: they are signed by name, then the secret.
        assertEquals(LastFm.signature(mapOf("b" to "2", "a" to "1"), "s"), LastFm.signature(mapOf("a" to "1", "b" to "2"), "s"))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", LastFm.signature(mapOf("a" to "b"), "c"))
        assertEquals(ScrobbleAnswer.SIGNED_OUT, LastFm.answerOf(9))
        assertEquals(ScrobbleAnswer.LATER, LastFm.answerOf(29))
        assertEquals(ScrobbleAnswer.REFUSED, LastFm.answerOf(6))
    }

    @Test
    fun lastFmSignsInOnItsOwnPageAndThenScrobbles() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"token":"tok"}"""))
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":14,"message":"not yet"}"""))
        server.enqueue(MockResponse().setBody("""{"session":{"name":"ada","key":"sess","subscriber":0}}"""))
        server.enqueue(MockResponse().setBody("""{"scrobbles":{}}"""))
        server.start()
        val site = server.url("/2.0/").toString()
        val keys = LastFm.Keys("key", "secret")
        val (token, page) = LastFm(http, keys, null, site).startSignIn()
        assertEquals("tok", token)
        assertTrue(page.endsWith("api_key=key&token=tok"))
        assertNull("not said yes yet", LastFm(http, keys, null, site).finishSignIn(token))
        assertEquals(ScrobbleLogins.Login("ada", "sess"), LastFm(http, keys, null, site).finishSignIn(token))
        assertEquals(ScrobbleAnswer.KEPT, LastFm(http, keys, "sess", site).submit(listOf(song(1), song(2))))
        repeat(3) { server.takeRequest() }
        val sent = server.takeRequest().body.readUtf8()
        assertTrue(sent, "artist%5B1%5D=Artist+2" in sent && "sk=sess" in sent && "api_sig=" in sent)
        assertFalse("the secret never leaves", "secret" in sent)
    }

    private class Site(val answers: MutableList<ScrobbleAnswer>, override val batch: Int = 2) : ScrobbleSite {
        val taken = ArrayList<Scrobble>()
        override suspend fun nowPlaying(song: Scrobble) = answers.firstOrNull() ?: ScrobbleAnswer.KEPT
        override suspend fun submit(songs: List<Scrobble>): ScrobbleAnswer =
            answers.removeFirst().also { if (it == ScrobbleAnswer.KEPT) taken += songs }
    }

    @Test
    fun whatASiteCannotTakeNowWaitsAndGoesInOrder() = runBlocking {
        val file = Files.createTempDirectory("scrobbles").resolve("s.json").toFile()
        val outbox = ScrobbleOutbox(file, scope)
        val id = ScrobbleSiteId.LISTENBRAINZ
        for (i in 1..3) outbox.add(id, song(i))
        assertEquals(ScrobbleAnswer.LATER, outbox.send(id, Site(mutableListOf(ScrobbleAnswer.LATER))))
        assertEquals(3, outbox.waiting(id))
        val site = Site(mutableListOf(ScrobbleAnswer.KEPT, ScrobbleAnswer.KEPT))
        assertEquals(ScrobbleAnswer.KEPT, outbox.send(id, site))
        assertEquals(listOf(1, 2, 3).map(::song), site.taken)
        assertEquals(0, outbox.waiting(id))
        assertEquals("the other site's line is its own", 0, outbox.waiting(ScrobbleSiteId.LASTFM))
    }

    @Test
    fun oneSongASiteWillNotHaveDoesNotTakeTheOthersWithIt() = runBlocking {
        val outbox = ScrobbleOutbox(Files.createTempDirectory("scrobbles").resolve("s.json").toFile(), scope)
        val id = ScrobbleSiteId.LASTFM
        for (i in 1..2) outbox.add(id, song(i))
        // Both together refused; alone, the first is refused and the second kept.
        val site = Site(mutableListOf(ScrobbleAnswer.REFUSED, ScrobbleAnswer.REFUSED, ScrobbleAnswer.KEPT))
        assertEquals(ScrobbleAnswer.KEPT, outbox.send(id, site))
        assertEquals(listOf(song(2)), site.taken)
        assertEquals(0, outbox.waiting(id))
    }

    @Test
    fun aLoginNeverPrintsItsKey() {
        assertFalse("abc123" in ScrobbleLogins(lastFm = ScrobbleLogins.Login("ada", "abc123")).toString())
        assertFalse("hidden" in LastFm.Keys("hidden", "hidden").toString())
    }

    @Test
    fun aRecordingWithNoArtistIsNobodysMusic() {
        val note = Song("v", "Voice 001", "Unknown artist", null, "5:00")
        assertNull(Scrobble.of(note, 0, 5, mainArtist = false, unknown = setOf("unknown artist", "<unknown>")))
    }

    @Test
    fun whatIsNoTokenIsNotEvenSent() = runBlocking {
        // An Arabic letter or a line break in a header would throw.
        for (pasted in listOf("", "abc", "\u0627\u0628", "12345678-1234-1234-1234-1234567890\nab")) assertNull(ListenBrainz.nameOf(http, pasted, "http://127.0.0.1:1"))
        server.enqueue(MockResponse().setBody("""{"code":200,"valid":true,"user_name":"ada"}"""))
        server.enqueue(MockResponse().setBody("<html>"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("<!DOCTYPE html><title>Verifying your browser</title>"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"code":401,"error":"Invalid authorization token."}"""))
        server.start()
        val site = server.url("/").toString().trimEnd('/')
        val token = "12345678-1234-1234-1234-1234567890ab"
        assertEquals("ada", ListenBrainz.nameOf(http, token, site))
        repeat(2) { assertTrue("an answer that is none", runCatching { ListenBrainz.nameOf(http, token, site) }.exceptionOrNull() is java.io.IOException) }
        assertNull(ListenBrainz.nameOf(http, token, site))
    }

    @Test
    fun listenBrainzAnswersAreReadByWhatTheySay() {
        assertEquals(ScrobbleAnswer.KEPT, ListenBrainz.answerOf(200, """{"status":"ok"}"""))
        assertEquals(ScrobbleAnswer.SIGNED_OUT, ListenBrainz.answerOf(401, """{"code":401,"error":"Invalid authorization token."}"""))
        val email = """{"code":401,"error":"The listens were rejected because your MetaBrainz account does not have a verified email address."}"""
        assertEquals("a good login", ScrobbleAnswer.EMAIL, ListenBrainz.answerOf(401, email))
        assertEquals(ScrobbleAnswer.ON_HOLD, ListenBrainz.answerOf(401, """{"code":401,"error":"User account is paused and is currently not accepting listens."}"""))
        assertEquals(ScrobbleAnswer.REFUSED, ListenBrainz.answerOf(400, """{"code":400,"error":"bad"}"""))
        for (status in listOf(200, 403, 503)) assertEquals("a page in front of it", ScrobbleAnswer.LATER, ListenBrainz.answerOf(status, "<!DOCTYPE html><title>Verifying your browser</title>"))
    }

    @Test
    fun songsWaitWhileTheEmailIsNotVerified() = runBlocking {
        val outbox = ScrobbleOutbox(Files.createTempDirectory("scrobbles").resolve("s.json").toFile(), scope)
        val id = ScrobbleSiteId.LISTENBRAINZ
        outbox.add(id, song(1))
        assertEquals(ScrobbleAnswer.EMAIL, outbox.send(id, Site(mutableListOf(ScrobbleAnswer.EMAIL))))
        assertEquals(1, outbox.waiting(id))
        assertEquals(ScrobbleAnswer.KEPT, outbox.send(id, Site(mutableListOf(ScrobbleAnswer.KEPT))))
        assertEquals(0, outbox.waiting(id))
    }
}
