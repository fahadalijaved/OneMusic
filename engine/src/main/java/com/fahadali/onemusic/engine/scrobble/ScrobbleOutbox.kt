package com.fahadali.onemusic.engine.scrobble

import com.fahadali.onemusic.engine.store.JsonFileStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The songs heard that a site has not taken yet: with no connection, or while it is down, they wait here (across restarts) and go with the
 * next that is sent. Each site has a line of its own, oldest first, so one that is down holds up no other.
 */
class ScrobbleOutbox(file: File, scope: CoroutineScope) {

    @Serializable
    internal data class Waiting(@SerialName("w") val bySite: Map<String, List<Scrobble>> = emptyMap())

    private val store = JsonFileStore(file, Waiting.serializer(), SCHEMA, ::Waiting, scope)
    private val sending = Mutex()

    suspend fun add(site: ScrobbleSiteId, song: Scrobble) {
        store.update { waiting -> waiting.with(site) { (it + song).takeLast(MAX) } }
    }

    suspend fun waiting(site: ScrobbleSiteId): Int = store.load().bySite[site.word].orEmpty().size

    suspend fun clear(site: ScrobbleSiteId) {
        store.update { waiting -> waiting.with(site) { emptyList() } }
    }

    /** Sends what waits for [id] through [site], a batch at a time, until it is all taken or the site says stop. The last answer. */
    suspend fun send(id: ScrobbleSiteId, site: ScrobbleSite): ScrobbleAnswer = sending.withLock {
        while (true) {
            val batch = store.load().bySite[id.word].orEmpty().take(site.batch)
            if (batch.isEmpty()) return ScrobbleAnswer.KEPT
            val answer = site.submit(batch)
            when {
                // Sent but still in the line (the file cannot be written): stop, or it goes again and again.
                answer == ScrobbleAnswer.KEPT -> if (!taken(id, batch)) return ScrobbleAnswer.LATER
                // Something in this batch it will not have: one by one, so only that one is dropped.
                answer == ScrobbleAnswer.REFUSED && batch.size > 1 -> for (song in batch) {
                    val alone = site.submit(listOf(song))
                    if (alone != ScrobbleAnswer.KEPT && alone != ScrobbleAnswer.REFUSED) return alone
                    if (!taken(id, listOf(song))) return ScrobbleAnswer.LATER
                }
                answer == ScrobbleAnswer.REFUSED -> if (!taken(id, batch)) return ScrobbleAnswer.LATER
                else -> return answer
            }
        }
        @Suppress("UNREACHABLE_CODE")
        ScrobbleAnswer.KEPT
    }

    private suspend fun taken(id: ScrobbleSiteId, songs: List<Scrobble>): Boolean {
        val gone = songs.toSet()
        return store.update { waiting -> waiting.with(id) { all -> all.filterNot { it in gone } } } != null
    }

    private fun Waiting.with(site: ScrobbleSiteId, change: (List<Scrobble>) -> List<Scrobble>) =
        Waiting(bySite + (site.word to change(bySite[site.word].orEmpty())))

    companion object {
        const val FILE_NAME = "scrobbles.json"
        private const val SCHEMA = 1

        /** About a month of heavy listening with no connection. */
        const val MAX = 2_000
    }
}
