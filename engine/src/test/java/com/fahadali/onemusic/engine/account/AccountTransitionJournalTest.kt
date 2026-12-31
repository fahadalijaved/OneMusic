package com.fahadali.onemusic.engine.account

import com.fahadali.onemusic.engine.store.JsonFileStore
import com.fahadali.onemusic.engine.store.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AccountTransitionJournalTest {

    @get:Rule val folder = TemporaryFolder()

    /** What a process keeps between runs; each [journal] is a new process reading it. */
    private class Disk {
        var record: AccountTransition? = null
        var writes = 0

        fun journal(now: Long = 42L) = AccountTransitionJournal(
            read = { record },
            write = { record = it; writes++ },
            now = { now },
        )
    }

    @Test
    fun aSwitchIsFoundByTheNextProcess() = runTest {
        val disk = Disk()
        assertTrue(disk.journal().begin("account-a", "account-b"))
        val found = disk.journal().pending()!!
        assertEquals(AccountTransition("account-a", "account-b", 42L), found)
        assertTrue(disk.journal().hasPending())
    }

    @Test
    fun clearingIsSeenByTheNextProcess() = runTest {
        val disk = Disk()
        disk.journal().begin("a", "b")
        disk.journal().clear()
        assertNull(disk.journal().pending())
        assertFalse(disk.journal().hasPending())
        assertNull(disk.record)
    }

    @Test
    fun clearingNothingWritesNothing() = runTest {
        val disk = Disk()
        disk.journal().clear()
        assertEquals(0, disk.writes)
    }

    @Test
    fun aBlankTargetIsNotRecorded() = runTest {
        val disk = Disk()
        assertFalse(disk.journal().begin("a", " "))
        assertNull(disk.journal().pending())
        assertEquals(0, disk.writes)
    }

    @Test
    fun aNewSwitchReplacesTheOneRecorded() = runTest {
        val disk = Disk()
        disk.journal(now = 1L).begin("a", "b")
        disk.journal(now = 2L).begin("b", "c")
        assertEquals(AccountTransition("b", "c", 2L), disk.journal().pending())
    }

    @Test
    fun aSwitchStartedWithNoAccountHasNoSource() = runTest {
        val disk = Disk()
        disk.journal().begin("", "b")
        assertNull(disk.journal().pending()!!.from)
    }

    @Test
    fun theRecordSurvivesInTheSecretStoreFile() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = SecretStore.fileIn(folder.root)
            fun store() = SecretStore(file, AccountsFile.serializer(), ::AccountsFile, scope, Dispatchers.IO, JsonFileStore.Codec.Identity)
            fun journalOf(store: SecretStore<AccountsFile>) = AccountTransitionJournal(
                read = { store.load().transition },
                write = { value -> store.update { it.copy(transition = value) }; store.flush() },
                now = { 9L },
            )
            journalOf(store()).begin("a", "b")
            assertEquals(AccountTransition("a", "b", 9L), journalOf(store()).pending())
            journalOf(store()).clear()
            assertNull(journalOf(store()).pending())
        } finally {
            scope.cancel()
        }
    }
}
