package com.fahadali.onemusic.engine.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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

class JsonFileStoreTest {

    @get:Rule val folder = TemporaryFolder()

    @Serializable
    data class Notes(val items: List<String> = emptyList())

    private lateinit var scope: CoroutineScope
    private lateinit var file: File

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        file = File(folder.root, "notes.json")
    }

    @After
    fun tearDown() = scope.cancel()

    private fun store(version: Int = 2, migrate: (Int, JsonObject) -> JsonObject = { _, body -> body }) =
        JsonFileStore(file, Notes.serializer(), version, ::Notes, scope, migrate = migrate, clock = { 42L })

    @Test
    fun aMissingFileIsEmptyAndAnEditIsWrittenWithItsSchema() = runBlocking {
        val store = store()
        assertNull(store.value.value)
        assertEquals(Notes(), store.load())
        store.update { it.copy(items = it.items + "a") }
        assertTrue(store.flush())
        val text = file.readText()
        assertTrue(text, text.contains("\"schemaVersion\":2"))
        assertEquals(Notes(listOf("a")), store().load())
    }

    @Test
    fun aLeftoverTemporaryFileIsIgnoredAndRemoved() = runBlocking {
        file.writeText("""{"schemaVersion":2,"items":["kept"]}""")
        val temporary = File(file.path + JsonFileStore.TEMP_SUFFIX)
        temporary.writeText("""{"schemaVersion":2,"items":["half writ""")
        assertEquals(listOf("kept"), store().load().items)
        assertFalse(temporary.exists())
    }

    @Test
    fun anUnreadableFileIsKeptAsideAndTheStoreStartsEmpty() = runBlocking {
        file.writeText("{ not json")
        val store = store()
        assertEquals(Notes(), store.load())
        val aside = File(file.path + JsonFileStore.BAD_SUFFIX + "42")
        assertTrue(aside.exists())
        assertEquals("{ not json", aside.readText())
        // Writing again makes a new file; the bad one stays.
        store.update { Notes(listOf("new")) }
        store.flush()
        assertEquals("{ not json", aside.readText())
        assertEquals(listOf("new"), store().load().items)
    }

    @Test
    fun aFileFromANewerVersionIsShownButNeverWritten() = runBlocking {
        val newer = """{"schemaVersion":3,"items":["x"],"somethingNew":true}"""
        file.writeText(newer)
        val store = store()
        assertEquals(listOf("x"), store.load().items)
        assertTrue(store.readOnly.value)
        assertNull(store.update { Notes(listOf("y")) })
        store.flush()
        assertEquals(newer, file.readText())
    }

    @Test
    fun anOlderFileIsMigrated() = runBlocking {
        file.writeText("""{"schemaVersion":1,"lines":["old"]}""")
        val store = store(version = 2) { from, body ->
            assertEquals(1, from)
            JsonObject(mapOf("items" to (body["lines"] ?: JsonArray(emptyList()))))
        }
        assertEquals(listOf("old"), store.load().items)
        assertFalse(store.readOnly.value)
    }

    @Test
    fun aBurstOfEditsEndsWithTheLastValueOnDisk() = runBlocking {
        val store = store()
        repeat(200) { n -> store.update { Notes(listOf("v$n")) } }
        assertTrue(store.flush())
        assertEquals(listOf("v199"), store().load().items)
    }

    @Test
    fun replaceWritesBeforeReturningAndLiftsReadOnly() = runBlocking {
        file.writeText("""{"schemaVersion":9,"items":["future"]}""")
        val store = store()
        store.load()
        assertTrue(store.readOnly.value)
        assertTrue(store.replace(Notes(listOf("restored"))))
        assertFalse(store.readOnly.value)
        assertEquals(listOf("restored"), store().load().items)
    }

    @Test
    fun anEditThatChangesNothingWritesNothing() = runBlocking {
        val store = store()
        store.update { it }
        store.flush()
        assertFalse(file.exists())
    }
}
