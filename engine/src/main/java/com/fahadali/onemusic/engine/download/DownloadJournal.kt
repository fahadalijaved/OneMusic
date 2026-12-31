package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.store.JsonFileStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The downloads not yet finished: `filesDir/downloads/jobs.json` (schema 1), one [JsonFileStore].
 *
 * Written before the host is asked to start, on every change of state and at checkpoints during a transfer (the partial's bytes,
 * every few megabytes), so a process killed at any moment comes back knowing what was asked for, in what order, and how far each
 * partial got. Only the song's own details are kept: no account, no stream address.
 */
class DownloadJournal(
    file: File,
    scope: CoroutineScope,
    io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
) {

    private val store = JsonFileStore(
        file, DownloadJournalFile.serializer(), SCHEMA_VERSION, ::DownloadJournalFile, scope, io, clock = clock,
    )

    /** The journal; null until read. */
    val value: StateFlow<DownloadJournalFile?> get() = store.value

    suspend fun load(): DownloadJournalFile = store.load()

    /** Every job, in ask order. */
    suspend fun jobs(): List<DownloadJob> = load().jobs.sortedBy { it.sequence }

    /**
     * Adds a job for each of [songs] not already journaled, in their order; one journaled but failed is queued again (a second ask is
     * a retry, not a second job). Returns the jobs added or requeued.
     */
    suspend fun add(
        songs: List<SongMeta>,
        collectionId: String?,
        origin: String,
        now: Long,
        allowMetered: Boolean = false,
    ): List<DownloadJob> = store.edit { journal ->
        var sequence = journal.nextSequence
        val byId = journal.jobs.associateByTo(LinkedHashMap()) { it.videoId }
        val touched = ArrayList<DownloadJob>()
        for (song in songs) {
            val old = byId[song.videoId]
            when {
                old == null -> {
                    val job = DownloadJob(
                        song = song, collectionId = collectionId, origin = origin, sequence = sequence++, enqueuedAt = now,
                        allowMetered = allowMetered,
                    )
                    byId[song.videoId] = job
                    touched += job
                }
                old.state != DownloadJob.STATE_QUEUED -> {
                    val job = old.copy(
                        state = DownloadJob.STATE_QUEUED, failure = null, attempts = 0, allowMetered = allowMetered || old.allowMetered,
                        origin = if (origin == DownloadOrigin.USER) origin else old.origin,
                    )
                    byId[song.videoId] = job
                    touched += job
                }
                // The listener asked for a song Smart downloads or the queue had queued: it is theirs now.
                origin == DownloadOrigin.USER && old.origin != DownloadOrigin.USER -> byId[song.videoId] = old.copy(origin = origin)
            }
        }
        val jobs = byId.values.toList()
        if (touched.isEmpty() && jobs == journal.jobs) journal to touched
        else journal.copy(jobs = jobs, nextSequence = sequence) to touched
    } ?: emptyList()

    /** Applies [transform] to [videoId]'s job (null removes it). */
    suspend fun update(videoId: String, transform: (DownloadJob) -> DownloadJob?) {
        store.update { journal ->
            val index = journal.jobs.indexOfFirst { it.videoId == videoId }
            if (index < 0) return@update journal
            val old = journal.jobs[index]
            val next = transform(old)
            when {
                next == null -> journal.copy(jobs = journal.jobs.filterIndexed { i, _ -> i != index })
                next == old -> journal
                else -> journal.copy(jobs = journal.jobs.toMutableList().also { it[index] = next })
            }
        }
    }

    /** Applies [transform] to every job [which] picks. */
    suspend fun updateAll(which: (DownloadJob) -> Boolean, transform: (DownloadJob) -> DownloadJob) {
        store.update { journal ->
            var changed = false
            val jobs = journal.jobs.map { job ->
                if (!which(job)) job else transform(job).also { if (it != job) changed = true }
            }
            if (changed) journal.copy(jobs = jobs) else journal
        }
    }

    /** Removes the jobs of [ids]; returns those that were there. */
    suspend fun remove(ids: Set<String>): List<DownloadJob> = store.edit { journal ->
        val gone = journal.jobs.filter { it.videoId in ids }
        if (gone.isEmpty()) journal to gone else journal.copy(jobs = journal.jobs.filter { it.videoId !in ids }) to gone
    } ?: emptyList()

    /** Waits until every edit is on disk. */
    suspend fun flush(): Boolean = store.flush()

    companion object {
        const val SCHEMA_VERSION = 1

        /** The jobs among [ids] the journal still holds, in the journal's own order: what a stopped drain hands back. */
        fun recoverable(ids: Collection<String>, jobs: List<DownloadJob>): List<DownloadJob> {
            val wanted = ids.toHashSet()
            return jobs.sortedBy { it.sequence }.filter { it.videoId in wanted }
        }
    }
}
