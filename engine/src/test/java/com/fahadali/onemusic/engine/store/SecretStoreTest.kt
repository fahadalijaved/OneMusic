package com.fahadali.onemusic.engine.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class SecretStoreTest {

    @get:Rule val folder = TemporaryFolder()

    @Serializable
    data class Secrets(val cookie: String = "", val names: List<String> = emptyList())

    /** Stands in for the keystore codec (Robolectric has no AndroidKeyStore): a mark, then every byte rotated. */
    private object FakeCodec : JsonFileStore.Codec {
        override fun encode(plain: ByteArray): ByteArray = byteArrayOf(MARK) + plain.map { (it + 13).toByte() }

        override fun decode(stored: ByteArray): ByteArray {
            if (stored.isEmpty() || stored[0] != MARK) throw IOException("not ours")
            return stored.drop(1).map { (it - 13).toByte() }.toByteArray()
        }

        const val MARK: Byte = 0x2A
    }

    private lateinit var scope: CoroutineScope
    private lateinit var noBackup: File

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        noBackup = folder.newFolder("no_backup")
    }

    @After
    fun tearDown() = scope.cancel()

    private fun store(codec: JsonFileStore.Codec = FakeCodec) =
        SecretStore(SecretStore.fileIn(noBackup), Secrets.serializer(), ::Secrets, scope, Dispatchers.IO, codec, clock = { 7L })

    @Test
    fun theFileLivesInTheNoBackupFolder() {
        val file = SecretStore.fileIn(noBackup)
        assertEquals(noBackup, file.parentFile)
        assertEquals("onemusic_secrets.bin", file.name)
        assertEquals(file, store().file)
    }

    @Test
    fun noCookieReachesTheFileInPlainText() = runTest {
        val store = store()
        store.update { Secrets(cookie = "SAPISID=very-secret-value; SID=other", names = listOf("someone@example.com")) }
        assertTrue(store.flush())
        val bytes = String(SecretStore.fileIn(noBackup).readBytes(), Charsets.ISO_8859_1)
        assertFalse(bytes.contains("very-secret-value"))
        assertFalse(bytes.contains("SAPISID"))
        assertFalse(bytes.contains("example.com"))
        assertEquals("SAPISID=very-secret-value; SID=other", store().load().cookie)
    }

    @Test
    fun clearingEmptiesTheStoreAndRemovesTheFile() = runTest {
        val store = store()
        store.update { Secrets(cookie = "SAPISID=x") }
        assertTrue(store.flush())
        assertTrue(store.clear())
        assertFalse(SecretStore.fileIn(noBackup).exists())
        assertEquals(Secrets(), store.load())
        assertEquals(Secrets(), store().load())
    }

    @Test
    fun aFileThatDoesNotDecodeReadsAsEmptyAndIsKeptAside() = runTest {
        SecretStore.fileIn(noBackup).writeBytes(byteArrayOf(1, 2, 3, 4))
        assertEquals(Secrets(), store().load())
        assertTrue(File(noBackup, SecretStore.FILE_NAME + JsonFileStore.BAD_SUFFIX + "7").isFile)
    }

    @Test
    fun aKeystoreNotReadyMovesNothingAndWritesNothing() = runTest {
        val good = store()
        good.update { Secrets(cookie = "SAPISID=kept") }
        assertTrue(good.flush())
        val file = SecretStore.fileIn(noBackup)
        val before = file.readBytes()
        val notReady = object : JsonFileStore.Codec {
            override fun encode(plain: ByteArray) = FakeCodec.encode(plain)
            override fun decode(stored: ByteArray): ByteArray = throw JsonFileStore.Codec.Unavailable("not ready")
        }
        val early = store(notReady)
        assertEquals("signed out for this run", Secrets(), early.load())
        assertEquals("edits refused", null, early.update { Secrets(cookie = "SAPISID=other") })
        assertTrue(early.flush())
        assertTrue(file.readBytes().contentEquals(before))
        assertFalse(noBackup.list()!!.any { it.contains(JsonFileStore.BAD_SUFFIX) })
        assertEquals("the next run reads it", "SAPISID=kept", store().load().cookie)
    }

    @Test
    fun clearingAlsoRemovesCopiesMovedAside() = runTest {
        SecretStore.fileIn(noBackup).writeBytes(byteArrayOf(1, 2, 3, 4))
        val store = store()
        assertEquals(Secrets(), store.load())
        File(noBackup, SecretStore.FILE_NAME + JsonFileStore.BAD_SUFFIX + "3").writeBytes(byteArrayOf(9))
        File(noBackup, "other.json").writeText("{}")
        assertTrue(store.clear())
        assertEquals(listOf("other.json"), noBackup.list()!!.toList())
    }
}
