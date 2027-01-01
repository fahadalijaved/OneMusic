package com.fahadali.onemusic.engine.update

import com.fahadali.onemusic.engine.update.AppUpdates.Answer
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the app makes of GitHub's answer about its releases, and that only a whole, right file is kept. */
class AppUpdatesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @Before
    fun up() = server.start()

    @After
    fun down() = server.shutdown()

    private val base get() = server.url("/").toString().trimEnd('/')

    private fun updates(current: String, tests: Boolean = false) = AppUpdates(OkHttpClient(), current, site = base, files = "$base/files/", tests = { tests })

    private fun release(tag: String, file: String = "$base/files/OneMusic.apk", digest: String? = "sha256:$sum", extra: String = "") = MockResponse().setBody(
        """{"tag_name":"$tag","name":"x","body":" Fixes ","draft":false,"prerelease":false$extra,
           "assets":[{"name":"notes.txt","browser_download_url":"$base/files/notes.txt","size":3},
                     {"name":"OneMusic.apk","browser_download_url":"$file","size":${apk.size},"digest":${digest?.let { "\"$it\"" }}}]}""",
    )

    private fun look(current: String, answer: MockResponse): Answer {
        server.enqueue(answer)
        return runBlocking { updates(current).look() }
    }

    @Test
    fun `versions are compared by their numbers`() {
        assertTrue(AppUpdates.isNewer("1.0.0", "0.1.124"))
        assertTrue(AppUpdates.isNewer("1.10", "1.9.3"))
        assertTrue(AppUpdates.isNewer("v1.0.1", "1.0"))
        assertFalse(AppUpdates.isNewer("1.0.0", "1.0"))
        assertFalse(AppUpdates.isNewer("1.0.0", "1.0.0-debug"))
        assertFalse(AppUpdates.isNewer("0.9", "1.0.0"))
        assertFalse(AppUpdates.isNewer("", "1.0.0"))
    }

    @Test
    fun `from the last tests of one version to the next version, each step is newer`() {
        val way = listOf("1.0.0-beta", "1.0.0-alpha2.9", "1.1.0-alpha1.1", "1.1.0-alpha1.2", "1.1.0-alpha1.9", "1.1.0-beta", "1.1.0")
        for ((before, after) in way.zipWithNext()) {
            assertTrue("$before to $after", AppUpdates.isNewer(after, before))
            assertFalse("$after to $before", AppUpdates.isNewer(before, after))
        }
        assertTrue("past the alphas", AppUpdates.isNewer("1.1.0-beta", "1.0.0-beta"))
    }

    @Test
    fun `a beta comes before its version and after the one before`() {
        assertTrue(AppUpdates.isNewer("1.0.0", "1.0.0-beta"))
        assertTrue(AppUpdates.isNewer("v1.0.0", "1.0.0-beta3"))
        assertTrue(AppUpdates.isNewer("1.0.0-beta2", "1.0.0-beta"))
        assertTrue(AppUpdates.isNewer("1.0.0-beta10", "1.0.0-beta9"))
        assertTrue(AppUpdates.isNewer("1.0.0-beta", "0.1.135"))
        assertTrue(AppUpdates.isNewer("1.0.1-beta", "1.0.0"))
        assertFalse(AppUpdates.isNewer("1.0.0-beta", "1.0.0"))
        assertFalse(AppUpdates.isNewer("1.0.0-beta", "1.0.0-beta"))
        assertFalse(AppUpdates.isNewer("1.0.0-beta", "1.0.0-beta2"))
    }

    @Test
    fun `an alpha comes between the beta before it and the one it leads to`() {
        val order = listOf("0.1.136", "1.0.0-alpha1.1", "1.0.0-beta", "1.0.0-alpha2.1", "1.0.0-alpha2.9", "1.0.0-beta2", "1.0.0-alpha3.1", "1.0.0-beta3", "1.0.0", "1.0.1-alpha1.1")
        for ((i, one) in order.withIndex()) for ((j, other) in order.withIndex()) assertEquals("$one after $other", i > j, AppUpdates.isNewer(one, other))
    }

    @Test
    fun `whoever has the beta is offered the version`() {
        val answer = look("1.0.0-beta", release("v1.0.0")) as Answer.Newer
        assertEquals("1.0.0", answer.update.version)
        assertEquals(Answer.Newest, look("1.0.0-beta", release("v1.0.0-beta")))
    }

    @Test
    fun `a newer release is offered with its file`() {
        val answer = look("0.1.124", release("v1.0.0")) as Answer.Newer
        assertEquals(AppUpdate("1.0.0", "Fixes", "$base/files/OneMusic.apk", apk.size.toLong(), sum), answer.update)
        assertEquals("/repos/fahadalijaved/OneMusic/releases/latest", server.takeRequest().path)
    }

    @Test
    fun `the same one, none yet, one without a file or with a stranger's is no update`() {
        assertEquals(Answer.Newest, look("1.0.0", release("v1.0.0")))
        assertEquals(Answer.Newest, look("1.0.0", MockResponse().setResponseCode(404)))
        assertEquals(Answer.Newest, look("0.9", release("v1.0.0", file = "https://example.com/OneMusic.apk")))
        assertEquals(Answer.Newest, look("0.9", MockResponse().setBody("""{"tag_name":"v1.0.0"}""")))
    }

    private fun releases(vararg each: Pair<String, Boolean>) = MockResponse().setBody(
        each.joinToString(",", "[", "]") { (tag, test) ->
            """{"tag_name":"$tag","body":"$tag","prerelease":$test,"assets":[{"name":"OneMusic.apk","browser_download_url":"$base/files/$tag/OneMusic.apk","size":1}]}"""
        },
    )

    private fun tester(current: String, answer: MockResponse): String? {
        server.enqueue(answer)
        return (runBlocking { updates(current, tests = true).look() } as? Answer.Newer)?.update?.version
    }

    @Test
    fun `a tester is offered the newest of all, whatever the order`() {
        assertEquals("1.0.0-alpha2.5", tester("1.0.0-alpha2.4", releases("v1.0.0-alpha2.4" to true, "v1.0.0-alpha2.5" to true, "v1.0.0-beta" to false)))
        assertEquals("/repos/fahadalijaved/OneMusic/releases?per_page=10", server.takeRequest().path)
        assertEquals("the beta it led to", "1.0.0-beta2", tester("1.0.0-alpha2.5", releases("v1.0.0-beta2" to false, "v1.0.0-alpha2.6" to true)))
        assertEquals("the alpha after it", "1.0.0-alpha3.1", tester("1.0.0-beta2", releases("v1.0.0-alpha3.1" to true, "v1.0.0-beta2" to false)))
        assertNull(tester("1.0.0-alpha2.5", releases("v1.0.0-alpha2.5" to true, "v1.0.0-beta" to false)))
        assertNull(tester("1.0.0-alpha2.5", MockResponse().setBody("[]")))
    }

    @Test
    fun `nobody else is offered an alpha`() {
        val alpha = MockResponse().setBody(
            """{"tag_name":"v1.0.0-alpha2.5","prerelease":true,"assets":[{"name":"OneMusic.apk","browser_download_url":"$base/files/OneMusic.apk","size":1}]}""",
        )
        assertEquals(Answer.Newest, look("1.0.0-beta", alpha))
        assertEquals("/repos/fahadalijaved/OneMusic/releases/latest", server.takeRequest().path)
    }

    @Test
    fun `an answer that is not GitHub's says nothing`() {
        assertEquals(Answer.Unknown, look("1.0.0", MockResponse().setResponseCode(403)))
        assertEquals(Answer.Unknown, look("1.0.0", MockResponse().setBody("<html>sign in</html>")))
    }

    @Test
    fun `the whole file is kept, with how far it is said on the way`() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val to = File(folder.root, "update.apk")
        val said = ArrayList<Float>()
        assertTrue(runBlocking { updates("0.9").fetch(AppUpdate("1.0.0", "", "$base/files/OneMusic.apk", apk.size.toLong(), sum), to) { said += it } })
        assertTrue(apk.contentEquals(to.readBytes()))
        assertEquals(1f, said.last(), 0f)
        assertEquals(said.sorted(), said)
    }

    @Test
    fun `a file that is not the one named is thrown away`() {
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val to = File(folder.root, "update.apk")
        assertFalse(runBlocking { updates("0.9").fetch(AppUpdate("1.0.0", "", "$base/files/OneMusic.apk", apk.size.toLong(), "0".repeat(64)), to) {} })
        server.enqueue(MockResponse().setBody(Buffer().write(apk, 0, 1000)))
        assertFalse(runBlocking { updates("0.9").fetch(AppUpdate("1.0.0", "", "$base/files/OneMusic.apk", apk.size.toLong(), null), to) {} })
        assertEquals(emptyList<String>(), folder.root.list()!!.toList())
    }

    @Test
    fun `what is new in a version is read from its own release`() {
        server.enqueue(release("v1.0.0-beta2"))
        assertEquals("Fixes", runBlocking { updates("1.0.0-beta2").notesOf("1.0.0-beta2") })
        assertTrue(server.takeRequest().path!!.endsWith("/releases/tags/v1.0.0-beta2"))
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals("not released", "", runBlocking { updates("1.0.0").notesOf("1.0.0") })
        server.enqueue(MockResponse().setResponseCode(503))
        assertNull(runBlocking { updates("1.0.0").notesOf("1.0.0") })
        server.enqueue(MockResponse().setBody("<html>sign in</html>"))
        assertNull(runBlocking { updates("1.0.0").notesOf("1.0.0") })
    }
}
