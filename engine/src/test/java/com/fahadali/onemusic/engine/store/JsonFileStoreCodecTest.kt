package com.fahadali.onemusic.engine.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class JsonFileStoreCodecTest {

    @get:Rule val folder = TemporaryFolder()

    @Serializable
    data class Secret(val cookie: String = "")

    /** Stands in for the Keystore codec: a one-byte prefix and every byte flipped. */
    private object XorCodec : JsonFileStore.Codec {
        override fun encode(plain: ByteArray): ByteArray = byteArrayOf(MARK) + plain.map { (it.toInt() xor 0x5A).toByte() }

        override fun decode(stored: ByteArray): ByteArray {
            if (stored.isEmpty() || stored[0] != MARK) throw IOException("not ours")
            return stored.drop(1).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }

        const val MARK: Byte = 7
    }

    private lateinit var scope: CoroutineScope
    private lateinit var file: File

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        file = File(folder.root, "secret.bin")
    }

    @After
    fun tearDown() = scope.cancel()

    private fun store(codec: JsonFileStore.Codec = JsonFileStore.Codec.Identity) =
        JsonFileStore(file, Secret.serializer(), 1, ::Secret, scope, clock = { 42L }, codec = codec)

    @Test
    fun theIdentityCodecWritesExactlyWhatAStoreWithoutOneWrites() = runBlocking {
        val plain = File(folder.root, "plain.json")
        val without = JsonFileStore(plain, Secret.serializer(), 1, ::Secret, scope)
        without.update { Secret("abc") }
        assertTrue(without.flush())
        val with = store()
        with.update { Secret("abc") }
        assertTrue(with.flush())
        assertArrayEquals(plain.readBytes(), file.readBytes())
        assertEquals("""{"schemaVersion":1,"cookie":"abc"}""", file.readText())
    }

    @Test
    fun aCodecRoundTripsAndNoPlainTextReachesTheFile() = runBlocking {
        val store = store(XorCodec)
        store.update { Secret("SAPISID=plain-value") }
        assertTrue(store.flush())
        val bytes = file.readBytes()
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("plain-value"))
        assertEquals(Secret("SAPISID=plain-value"), store(XorCodec).load())
    }

    @Test
    fun bytesTheCodecCannotDecodeAreKeptAsideAndTheStoreStartsEmpty() = runBlocking {
        file.writeText("""{"schemaVersion":1,"cookie":"written without the codec"}""")
        val store = store(XorCodec)
        assertEquals(Secret(), store.load())
        assertFalse(file.exists())
        assertTrue(File(file.path + JsonFileStore.BAD_SUFFIX + "42").isFile)
        store.update { Secret("new") }
        assertTrue(store.flush())
        assertEquals(Secret("new"), store(XorCodec).load())
    }
}
