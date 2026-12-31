package com.fahadali.onemusic.engine.download

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.isOnline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * Which songs play with no connection: songs on the phone, downloads, and YouTube Music songs held whole in the song cache. The last
 * one is what other players leave out: after a week of listening, most of what is played is already on the phone, and it plays on
 * a plane like a download does (it is listed apart from downloads, as "ready offline").
 *
 * Reads two in-memory sets ([downloads], [fullyCached]); [isReady] is a set lookup, safe on any thread.
 */
open class OfflineReady(
    private val downloads: StateFlow<DownloadSnapshot>,
    private val fullyCached: StateFlow<Set<String>>,
    scope: CoroutineScope,
) {

    /** How many YouTube Music songs are ready: downloaded, and (apart from those) whole in the song cache. */
    data class Counts(val downloaded: Int = 0, val cached: Int = 0) {
        val total: Int get() = downloaded + cached
    }

    /** The YouTube Music songs that play offline, by video id. */
    val readyIds: StateFlow<Set<String>> = combine(downloads, fullyCached) { snapshot, cached ->
        readyOf(snapshot, cached)
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptySet())

    val counts: StateFlow<Counts> = combine(downloads, fullyCached) { snapshot, cached ->
        val downloaded = snapshot.songs.values.count { !it.missing }
        Counts(downloaded, cached.count { !snapshot.isDownloaded(it) })
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, Counts())

    /** Whether [song] plays offline: a song on the phone always; a YouTube Music song when downloaded or whole in the song cache. */
    fun isReady(song: Song): Boolean = !song.isOnline() || isReady(song.videoId)

    /** Whether the YouTube Music song [videoId] plays offline. */
    open fun isReady(videoId: String): Boolean = downloads.value.isDownloaded(videoId) || videoId in fullyCached.value

    companion object {
        fun readyOf(snapshot: DownloadSnapshot, cached: Set<String>): Set<String> {
            val downloaded = snapshot.songs.values.filter { !it.missing }.mapTo(HashSet()) { it.videoId }
            return if (cached.isEmpty()) downloaded else downloaded + cached
        }
    }
}
