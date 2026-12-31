package com.fahadali.onemusic.engine.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * `jobs.json`: the downloads asked for and not finished. It is what survives a kill, so the order, the partials and the attempts in
 * it are what the next process carries on with.
 */
class DownloadJournalTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var file: File

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        file = File(folder.root, DownloadPaths.JOURNAL)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun journal() = DownloadJournal(file, scope, clock = { 42L })

    private fun meta(id: String) = SongMeta(id, "Title $id", "Artist")

    @Test
    fun `jobs are kept in the order they were asked for, across a restart`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("b"), meta("a")), null, DownloadOrigin.USER, now = 1)
        journal.add(listOf(meta("c")), "MPREb1", DownloadOrigin.USER, now = 2)
        assertTrue(journal.flush())
        val again = journal().jobs()
        assertEquals(listOf("b", "a", "c"), again.map { it.videoId })
        assertEquals("MPREb1", again.last().collectionId)
        assertTrue(file.readText().contains("\"schemaVersion\":1"))
    }

    @Test
    fun `asking again for a queued song adds nothing`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("a")), null, DownloadOrigin.USER, now = 1)
        val again = journal.add(listOf(meta("a")), null, DownloadOrigin.USER, now = 2)
        assertTrue(again.isEmpty())
        assertEquals(1, journal.jobs().size)
    }

    @Test
    fun `asking again for a failed or paused song queues it afresh, in its old place`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("a"), meta("b")), null, DownloadOrigin.USER, now = 1)
        journal.update("a") { it.copy(state = DownloadJob.STATE_FAILED, failure = DownloadFailure.NETWORK.name, attempts = 3) }
        journal.update("b") { it.copy(state = DownloadJob.STATE_PAUSED) }
        val requeued = journal.add(listOf(meta("a"), meta("b")), null, DownloadOrigin.USER, now = 2)
        assertEquals(listOf("a", "b"), requeued.map { it.videoId })
        val a = journal.jobs().first()
        assertEquals(DownloadJob.STATE_QUEUED, a.state)
        assertNull(a.failure)
        assertEquals(0, a.attempts)
        assertEquals(1L, a.sequence)
    }

    @Test
    fun `a partial checkpoint survives a restart`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("a")), null, DownloadOrigin.USER, now = 1)
        val partial = PartialInfo(DownloadPaths.partialName("a", 140), bytes = 4_194_304, length = 9_000_000, itag = 140, mime = "audio/mp4")
        journal.update("a") { it.copy(partial = partial) }
        journal.flush()
        assertEquals(partial, journal().jobs().single().partial)
    }

    @Test
    fun `an update returning null removes the job`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("a"), meta("b")), null, DownloadOrigin.USER, now = 1)
        journal.update("a") { null }
        assertEquals(listOf("b"), journal.jobs().map { it.videoId })
    }

    @Test
    fun `removing returns the jobs that were there`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("a"), meta("b")), null, DownloadOrigin.USER, now = 1)
        assertEquals(listOf("b"), journal.remove(setOf("b", "zzz")).map { it.videoId })
    }

    @Test
    fun `pausing everything touches only what was queued`() = runBlocking {
        val journal = journal()
        journal.add(listOf(meta("a"), meta("b")), null, DownloadOrigin.USER, now = 1)
        journal.update("b") { it.copy(state = DownloadJob.STATE_FAILED) }
        journal.updateAll({ it.state == DownloadJob.STATE_QUEUED }) { it.copy(state = DownloadJob.STATE_PAUSED) }
        assertEquals(listOf(DownloadJob.STATE_PAUSED, DownloadJob.STATE_FAILED), journal.jobs().map { it.state })
    }

    @Test
    fun `a corrupt journal is kept aside and the queue starts empty`() = runBlocking {
        file.writeText("[[[")
        assertTrue(journal().jobs().isEmpty())
        assertTrue(folder.root.listFiles()!!.any { it.name.startsWith(DownloadPaths.JOURNAL + ".bad-") })
    }

    @Test
    fun `recoverable jobs are the ones asked for, oldest first`() {
        val jobs = listOf(
            DownloadJob(meta("c"), sequence = 3),
            DownloadJob(meta("a"), sequence = 1),
            DownloadJob(meta("b"), sequence = 2),
        )
        assertEquals(listOf("a", "c"), DownloadJournal.recoverable(listOf("c", "a"), jobs).map { it.videoId })
    }
}
