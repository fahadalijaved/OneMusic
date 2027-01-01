package com.fahadali.onemusic.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.runtime.NetworkState
import com.fahadali.onemusic.engine.settings.DeviceKeys
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.update.AppUpdates
import com.fahadali.onemusic.graph
import com.fahadali.onemusic.screens.Screens
import com.fahadali.onemusic.update.UpdateCenter.State
import com.fahadali.onemusic.update.UpdateCenter.Why
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The app's newer versions, from the look to the file handed to Android, against a stand-in for GitHub. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = Screens.PHONE)
class UpdateCenterTest {

    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val graph get() = Screens.app().graph
    private val apk = ByteArray(50_000) { (it % 97).toByte() }
    private val handed = ArrayList<ByteArray>()
    private val told = ArrayList<String>()
    private var network = NetworkState.UNMETERED
    private var now = 1_000_000_000_000L
    private var installs: (File) -> Unit = { handed += it.readBytes() }

    @Before
    fun up() {
        server.start()
        // Fetched only when asked to, but for the test that is about it.
        graph.settings[Keys.UPDATE_ON_WIFI] = false
        UpdateCenter.folder(Screens.app()).deleteRecursively()
        UpdateCenter.notesFolder(Screens.app()).deleteRecursively()
    }

    @After
    fun down() {
        scope.cancel()
        server.shutdown()
    }

    private val base get() = server.url("/").toString().trimEnd('/')

    private fun center(installed: String = "0.1.125") = UpdateCenter(
        Screens.app(), scope, graph.settings, graph.device,
        AppUpdates(OkHttpClient(), "0.1.125", site = base, files = "$base/files/"),
        network = { network }, clock = { now }, hand = { _, file, _ -> installs(file) }, tellReady = { _, update -> told += update.version }, installed = installed,
    )

    private fun release(tag: String) = MockResponse().setBody(
        """{"tag_name":"$tag","body":"New things","assets":[{"name":"OneMusic.apk","browser_download_url":"$base/files/OneMusic.apk","size":${apk.size}}]}""",
    )

    private inline fun <reified T : State> UpdateCenter.becomes(): T {
        Screens.settleUntil(20_000) { state.value is T }
        assertTrue("${state.value}", state.value is T)
        // The work behind it is over too.
        Screens.settle(100)
        return state.value as T
    }

    @Test
    fun `a newer version is found, fetched and handed to Android`() {
        val updates = center()
        server.enqueue(release("v1.0.0"))
        updates.look()
        assertEquals("1.0.0", updates.becomes<State.Available>().update.version)
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        updates.download()
        updates.becomes<State.Ready>()
        assertEquals(listOf("1.0.0"), told)
        assertTrue("nothing is installed unasked", handed.isEmpty())
        updates.install()
        updates.becomes<State.Installing>()
        Screens.settleUntil(5_000) { handed.isNotEmpty() }
        assertArrayEquals(apk, handed.single())
        assertEquals("1.0.0", graph.device[DeviceKeys.UPDATE_STARTED])

        // Android's question was answered with no: it can be tapped again, and the file is there already.
        updates.installEnded(null)
        updates.becomes<State.Ready>()
        assertEquals("", graph.device[DeviceKeys.UPDATE_STARTED])
        updates.install()
        Screens.settleUntil(5_000) { handed.size == 2 }
        assertEquals(2, handed.size)
        assertEquals("asked once, fetched once", 2, server.requestCount)
    }

    @Test
    fun `on Wi-Fi it is fetched by itself, and is still there when the app is opened again`() {
        graph.settings[Keys.UPDATE_ON_WIFI] = true
        network = NetworkState.METERED
        server.enqueue(release("v1.0.0"))
        center().run { look(); becomes<State.Available>() }
        network = NetworkState.UNMETERED
        // Nobody asked for it: what goes wrong is not said.
        server.enqueue(release("v1.0.0"))
        server.enqueue(MockResponse().setResponseCode(500))
        center().run { look(); becomes<State.Available>() }
        server.enqueue(release("v1.0.0"))
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        center().run { look(); becomes<State.Ready>() }
        val asked = server.requestCount
        server.enqueue(release("v1.0.0"))
        center().run { look(); becomes<State.Ready>() }
        assertEquals("not fetched again", asked + 1, server.requestCount)
        assertTrue(handed.isEmpty())
    }

    @Test
    fun `cancelled, it can be fetched anew`() {
        val updates = center()
        server.enqueue(release("v1.0.0"))
        updates.look()
        updates.becomes<State.Available>()
        server.enqueue(MockResponse().setBody(Buffer().write(apk)).throttleBody(10_000, 300, TimeUnit.MILLISECONDS))
        updates.download()
        Screens.settleUntil(10_000) { ((updates.state.value as? State.Fetching)?.part ?: 0f) > 0.1f }
        updates.cancel()
        updates.becomes<State.Available>()
        assertTrue(UpdateCenter.folder(Screens.app()).listFiles().orEmpty().isEmpty())
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        updates.download()
        updates.becomes<State.Ready>()
        assertEquals(listOf("1.0.0"), told)
    }

    @Test
    fun `what goes wrong is said, and can be tried again`() {
        val updates = center()
        server.enqueue(release("v1.0.0"))
        updates.look()
        updates.becomes<State.Available>()
        server.enqueue(MockResponse().setResponseCode(500))
        updates.download()
        assertEquals(Why.DOWNLOAD, updates.becomes<State.Failed>().why)
        installs = { throw IOException("no room") }
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        updates.download()
        updates.becomes<State.Ready>()
        updates.install()
        Screens.settleUntil(20_000) { (updates.state.value as? State.Failed)?.why == Why.INSTALL }
        assertEquals(Why.INSTALL, (updates.state.value as State.Failed).why)
        // The file may be what was wrong: it comes anew.
        installs = { handed += it.readBytes() }
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        updates.install()
        Screens.settleUntil(20_000) { handed.isNotEmpty() }
        assertArrayEquals(apk, handed.single())
        updates.installEnded(Why.OTHER_KEY)
        assertEquals("1.0.0", (updates.state.value as State.Newer).update.version)
    }

    @Test
    fun `it looks once a day, while it is on and there is a network`() {
        val updates = center()
        graph.device[DeviceKeys.UPDATE_LOOKED] = 0L
        network = NetworkState.OFFLINE
        updates.lookIfDue()
        network = NetworkState.METERED
        graph.settings[Keys.UPDATE_CHECK] = false
        updates.lookIfDue()
        assertEquals(State.Idle, updates.state.value)
        graph.settings[Keys.UPDATE_CHECK] = true
        server.enqueue(release("v0.1.125"))
        updates.lookIfDue()
        updates.becomes<State.Newest>()
        now += 60 * 60 * 1000
        updates.lookIfDue()
        Screens.settle(200)
        assertEquals("not again after an hour", 1, server.requestCount)
        now += 24L * 60 * 60 * 1000
        server.enqueue(release("v0.2"))
        updates.lookIfDue()
        updates.becomes<State.Available>()
    }

    @Test
    fun `without an answer it is not known, and what was known stays`() {
        val updates = center()
        server.enqueue(MockResponse().setResponseCode(503))
        updates.look()
        updates.becomes<State.Unknown>()
        server.enqueue(release("v1.0.0"))
        updates.look()
        updates.becomes<State.Available>()
        server.enqueue(MockResponse().setResponseCode(503))
        updates.look()
        updates.becomes<State.Available>()
    }

    @Test
    fun `the new version still knows what was new in it, without asking again`() {
        val updates = center()
        server.enqueue(release("v1.0.0"))
        updates.look()
        updates.becomes<State.Available>()
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        updates.download()
        updates.becomes<State.Ready>()
        updates.install()
        Screens.settleUntil(5_000) { handed.isNotEmpty() }
        val asked = server.requestCount
        assertEquals("New things", runBlocking { center(installed = "1.0.0").installedNotes() })
        assertEquals(asked, server.requestCount)
    }

    @Test
    fun `one installed by hand gets it from its release, once`() {
        server.enqueue(MockResponse().setResponseCode(500))
        assertNull(runBlocking { center().installedNotes() })
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals("a test version, asked about again", "", runBlocking { center().installedNotes() })
        server.enqueue(release("v0.1.125"))
        assertEquals("New things", runBlocking { center().installedNotes() })
        assertEquals("kept from now on", "New things", runBlocking { center().installedNotes() })
        assertEquals(3, server.requestCount)
    }
}
