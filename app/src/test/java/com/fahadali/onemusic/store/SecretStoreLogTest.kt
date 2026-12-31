package com.fahadali.onemusic.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fahadali.onemusic.engine.account.AccountsFile
import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.store.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * A secrets file that decodes but does not fit the accounts model (a downgrade after a field change) is logged by the kind of error
 * only: the decoder's message quotes the JSON it was given, cookie and all.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SecretStoreLogTest {

    @get:Rule val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private fun readBody(body: String): List<String> {
        val dir = folder.newFolder()
        val file = SecretStore.fileIn(dir)
        file.writeText(body)
        ShadowLog.clear()
        val store = SecretStore(file, AccountsFile.serializer(), ::AccountsFile, scope, Dispatchers.IO, JsonFileStore.Codec.Identity)
        assertEquals(AccountsFile(), runBlocking { store.load() })
        return ShadowLog.getLogs().map { "${it.tag} ${it.msg} ${it.throwable}" }
    }

    @Test
    fun aMismatchedFileIsLoggedWithoutItsContents() {
        val lines = readBody("""{"schemaVersion":1,"accounts":{"cookie":"SAPISID=SECRETVALUE123; SID=abc"}}""")
        assertTrue("the failure is still reported", lines.any { it.contains(SecretStore.FILE_NAME) })
        assertFalse(lines.joinToString("\n"), lines.any { it.contains("SECRETVALUE123") || it.contains("SAPISID") })
    }

    @Test
    fun aNewerFileIsLoggedWithoutItsContents() {
        val lines = readBody("""{"schemaVersion":9,"accounts":{"cookie":"SAPISID=SECRETVALUE123; SID=abc"}}""")
        assertTrue(lines.any { it.contains(SecretStore.FILE_NAME) })
        assertFalse(lines.joinToString("\n"), lines.any { it.contains("SECRETVALUE123") || it.contains("SAPISID") })
    }
}
