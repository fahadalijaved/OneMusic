package com.fahadali.onemusic.engine.youtube.stream

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlayerConfigStoreTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var file: File

    private val config = """{"schemaVersion":1,"players":{"0123abcd":{"sig":"Xy(1,2,INPUT)","nClass":"Ab","sts":20000}}}"""

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        file = File(folder.root, PlayerConfigStore.FILE_NAME)
    }

    @After
    fun tearDown() = scope.cancel()

    private suspend fun store() = PlayerConfigStore(file, scope).also { it.load() }

    @Test
    fun aFetchedConfigAndItsEtagAreKeptAcrossRuns() = runBlocking {
        val store = store()
        assertNull(store.getString(PlayerConfigStore.KEY_JSON))
        store.putString(PlayerConfigStore.KEY_JSON, config)
        store.putLong(PlayerConfigStore.KEY_CACHED_AT, 1234L)
        store.putString(PlayerConfigStore.KEY_SOURCE_URL, InnerTubeXResolver.PLAYER_CONFIG_URL)
        store.putString(PlayerConfigStore.KEY_ETAG, "\"etag-1\"")
        assertTrue(store.flush())

        val again = store()
        assertEquals(config, again.getString(PlayerConfigStore.KEY_JSON))
        assertEquals(1234L, again.getLong(PlayerConfigStore.KEY_CACHED_AT))
        assertEquals(InnerTubeXResolver.PLAYER_CONFIG_URL, again.getString(PlayerConfigStore.KEY_SOURCE_URL))
        assertEquals("\"etag-1\"", again.getString(PlayerConfigStore.KEY_ETAG))
        assertTrue(file.readText().contains("\"schemaVersion\":1"))
    }

    @Test
    fun aConfigOverTheCapIsNotKept() = runBlocking {
        val store = store()
        store.putString(PlayerConfigStore.KEY_JSON, config)
        val padding = "x".repeat(PlayerConfigStore.MAX_JSON_BYTES)
        store.putString(PlayerConfigStore.KEY_JSON, """{"schemaVersion":1,"players":{},"pad":"$padding"}""")
        assertEquals(config, store.getString(PlayerConfigStore.KEY_JSON))
    }

    @Test
    fun badJsonOrAnotherShapeIsIgnored() = runBlocking {
        val store = store()
        store.putString(PlayerConfigStore.KEY_JSON, "{ not json")
        store.putString(PlayerConfigStore.KEY_JSON, """["players"]""")
        store.putString(PlayerConfigStore.KEY_JSON, """{"schemaVersion":1,"players":"none"}""")
        assertNull(store.getString(PlayerConfigStore.KEY_JSON))
        assertFalse(PlayerConfigStore.acceptable("<html>rate limited</html>"))
        assertTrue(PlayerConfigStore.acceptable(config))
    }

    @Test
    fun aStoredConfigThatNoLongerPassesIsDroppedWithItsEtag() = runBlocking {
        file.writeText("""{"schemaVersion":1,"json":"{\"players\":1}","cachedAtMs":5,"etag":"\"old\""}""")
        val store = store()
        assertNull(store.getString(PlayerConfigStore.KEY_JSON))
        assertNull(store.getString(PlayerConfigStore.KEY_ETAG))
        assertNull(store.getLong(PlayerConfigStore.KEY_CACHED_AT))
    }

    @Test
    fun clearingTheConfigIsAllowed() = runBlocking {
        val store = store()
        store.putString(PlayerConfigStore.KEY_JSON, config)
        store.putString(PlayerConfigStore.KEY_JSON, "")
        assertNull(store.getString(PlayerConfigStore.KEY_JSON))
    }
}
