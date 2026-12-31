package com.fahadali.onemusic.engine.playback.client

import android.os.Bundle
import androidx.core.os.bundleOf
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.session.SessionResult
import com.fahadali.onemusic.engine.model.PlaybackSourceType
import com.fahadali.onemusic.engine.model.QueueEntryIdentity
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.RadioResult
import com.fahadali.onemusic.engine.playback.SessionCommands
import com.fahadali.onemusic.engine.playback.queue.BoundedContextRequests
import com.fahadali.onemusic.engine.playback.queue.QueueCoordinator
import com.fahadali.onemusic.engine.playback.queue.QueueShuffle
import com.fahadali.onemusic.engine.playback.queue.QueueSource
import com.fahadali.onemusic.engine.playback.queue.QueueTimeline
import com.fahadali.onemusic.engine.playback.queueStartIndex
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.playback.toSongBundle
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.QueueOnTap
import com.fahadali.onemusic.engine.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Everything the screens ask of playback, as typed calls: no screen sends a raw session command or edits the controller's queue
 * itself. Each call holds the [PlaybackClient]'s connection while it runs and quietly does nothing (false, [QueueAddResult.FAILED])
 * when the service cannot be reached.
 *
 * Main thread only.
 */
class PlaybackActions(
    private val client: PlaybackClient,
    private val settings: SettingsStore,
) {

    /**
     * A song tapped in a list of [songs] at [index], as Settings say ([Keys.QUEUE_ON_TAP]): the whole list from that song, only that
     * song, or the song added to the queue (played at once when nothing is queued).
     */
    suspend fun playFromList(songs: List<Song>, index: Int, source: QueueSource): QueueAddResult {
        if (songs.isEmpty()) return QueueAddResult.FAILED
        val tapped = songs[index.coerceIn(songs.indices)]
        return when (settings[Keys.QUEUE_ON_TAP]) {
            QueueOnTap.PLAY_ONE -> if (playOne(tapped, source)) QueueAddResult.PLAYING else QueueAddResult.FAILED
            QueueOnTap.ADD_TO_QUEUE -> addToQueue(tapped, next = false, source = source)
            else -> if (playContext(songs, index, source)) QueueAddResult.PLAYING else QueueAddResult.FAILED
        }
    }

    /**
     * Plays [songs] from [startIndex] as a bounded context (any length: the player holds a window of it), shuffled when [shuffle].
     * The user's own queued songs stay queued after the first one.
     */
    suspend fun playContext(
        songs: List<Song>,
        startIndex: Int,
        source: QueueSource,
        continuationToken: String? = null,
        shuffle: Boolean = QueueShuffle.enabled.value,
    ): Boolean {
        if (songs.isEmpty()) return false
        val token = BoundedContextRequests.put(
            BoundedContextRequests.Request(
                songs = songs,
                startIndex = startIndex,
                source = source,
                continuationToken = continuationToken,
                shuffle = shuffle,
            ),
        )
        val sent = client.withLink { link ->
            val args = Bundle().apply { putString(SessionCommands.EXTRA_BOUNDED_CONTEXT_TOKEN, token) }
            link.sendAndWait(SessionCommands.START_BOUNDED_CONTEXT, args)
        } == true
        if (!sent) BoundedContextRequests.discard(token)
        return sent
    }

    /** Only [song] plays; the user's own queued songs stay queued after it. */
    suspend fun playOne(song: Song, source: QueueSource): Boolean {
        val queue = client.withLink { link ->
            val player = link.player
            QueueTimeline.buildOneOffQueue(rowsOf(player), player.currentMediaItemIndex, song, source)
        } ?: return false
        return playSongs(queue, 0)
    }

    /**
     * Replaces the queue with [songs], starting at [startIndex] (shuffled first when shuffle is on, the chosen song leading). For
     * short lists the app builds itself; a list from a page goes through [playContext].
     */
    suspend fun playSongs(songs: List<Song>, startIndex: Int): Boolean {
        if (songs.isEmpty()) return false
        return client.withLink { link ->
            link.sendAndWait(SessionCommands.CLEAR_BOUNDED_CONTEXT)
            val shuffled = QueueShuffle.enabled.value
            // Built off the main thread: a long list takes long enough to freeze the frame that handled the tap.
            val items = withContext(Dispatchers.Default) {
                val withIds = songs.map { if (it.queueEntryId == null) it.copy(queueEntryId = UUID.randomUUID().toString()) else it }
                val context = withIds.filter { it.queueTier == QueueTier.CONTEXT }
                val canonicalIndex = context.mapIndexed { index, song -> song.queueEntryId!! to index }.toMap()
                val ordered = if (shuffled) QueueShuffle.startingOrder(withIds, startIndex.coerceIn(withIds.indices)) else withIds
                QueueShuffle.setCanonicalContext(
                    context.mapIndexed { index, song -> QueueShuffle.withQueueMetadata(song.toMediaItem(), newCanonicalIndex = index) },
                )
                ordered.map { song ->
                    val item = song.toMediaItem()
                    val index = if (song.queueTier == QueueTier.CONTEXT) canonicalIndex[song.queueEntryId] else null
                    if (index != null) QueueShuffle.withQueueMetadata(item, newCanonicalIndex = index) else item
                }
            }
            val player = link.player
            player.setMediaItems(items, queueStartIndex(startIndex, items.size, shuffled), 0L)
            player.prepare()
            player.play()
            true
        } == true
    }

    /**
     * Adds [song] to the user's queue: next ([next]) or after the songs already queued. With "No duplicates in queue" on, a song
     * already coming up moves there instead ([QueueAddResult.MOVED]). With nothing queued at all it simply plays.
     */
    suspend fun addToQueue(song: Song, next: Boolean, source: QueueSource? = null): QueueAddResult = client.withLink { link ->
        val player = link.player
        val rows = rowsOf(player)
        val current = player.currentMediaItemIndex
        if (rows.isEmpty()) {
            return@withLink null
        }
        if (settings[Keys.NO_DUPLICATES_IN_QUEUE]) {
            upcomingOccurrence(rows, current, song.videoId)?.let { index ->
                val row = rows[index]
                val moved = link.sendAndWait(SessionCommands.QUEUE_MOVE_TO_USER, rowArgs(index, row).apply {
                    putBoolean(SessionCommands.EXTRA_QUEUE_MOVE_NEXT, next)
                })
                return@withLink if (moved) QueueAddResult.MOVED else QueueAddResult.ALREADY_QUEUED
            }
        }
        val at = QueueCoordinator.findUserQueueInsertionIndex(rows, current, isNext = next)
        val playing = player.currentMediaItem?.toSong()
        val queued = with(QueueTimeline) {
            song.copy(
                radioName = playing?.radioName,
                playbackSource = playing?.playbackSource ?: source?.title,
                playbackSourceType = playing?.playbackSourceType ?: source?.type ?: PlaybackSourceType.QUEUE,
                playbackSourceId = playing?.playbackSourceId ?: source?.id,
            ).asQueueEntry(QueueTier.USER_QUEUE)
        }
        player.addMediaItem(at, queued.toMediaItem())
        if (next) QueueAddResult.PLAYS_NEXT else QueueAddResult.ADDED
    }.let { result ->
        when {
            result != null -> result
            // Nothing queued: the song plays (or the service could not be reached).
            client.snapshot.value.connected || client.withLink { true } == true ->
                if (playSongs(listOf(song.copy(queueTier = QueueTier.CONTEXT)), 0)) QueueAddResult.PLAYING else QueueAddResult.FAILED
            else -> QueueAddResult.FAILED
        }
    }

    /**
     * Adds [songs] to the user's queue in one edit: next ([next]) or after the songs already queued, in the order given. With "No
     * duplicates in queue" on, a song already coming up, or listed twice in [songs], is left where it is and counted as already
     * queued. With nothing queued at all they simply play.
     */
    suspend fun addAllToQueue(songs: List<Song>, next: Boolean, source: QueueSource? = null): BulkQueueResult {
        if (songs.isEmpty()) return BulkQueueResult(added = 0, alreadyQueued = 0)
        val noDuplicates = settings[Keys.NO_DUPLICATES_IN_QUEUE]
        val result = client.withLink { link ->
            val player = link.player
            val rows = rowsOf(player)
            if (rows.isEmpty()) return@withLink null
            val current = player.currentMediaItemIndex
            val upcoming = if (noDuplicates) ((current + 1).coerceAtLeast(0) until rows.size).mapTo(HashSet()) { rows[it].videoId } else emptySet()
            val seen = HashSet<String>()
            val adding = ArrayList<Song>(songs.size)
            var already = 0
            for (song in songs) {
                if (noDuplicates && (song.videoId in upcoming || !seen.add(song.videoId))) already++ else adding += song
            }
            if (adding.isEmpty()) return@withLink BulkQueueResult(added = 0, alreadyQueued = already)
            val at = QueueCoordinator.findUserQueueInsertionIndex(rows, current, isNext = next)
            val playing = player.currentMediaItem?.toSong()
            val items = withContext(Dispatchers.Default) {
                adding.map { song ->
                    with(QueueTimeline) {
                        song.copy(
                            radioName = playing?.radioName,
                            playbackSource = playing?.playbackSource ?: source?.title,
                            playbackSourceType = playing?.playbackSourceType ?: source?.type ?: PlaybackSourceType.QUEUE,
                            playbackSourceId = playing?.playbackSourceId ?: source?.id,
                        ).asQueueEntry(QueueTier.USER_QUEUE)
                    }.toMediaItem()
                }
            }
            player.addMediaItems(at, items)
            BulkQueueResult(added = adding.size, alreadyQueued = already)
        }
        if (result != null) return result
        // Nothing queued: they play (or the service could not be reached).
        val distinct = if (noDuplicates) songs.distinctBy { it.videoId } else songs
        val played = playSongs(distinct.map { it.copy(queueTier = QueueTier.CONTEXT) }, 0)
        return BulkQueueResult(added = if (played) distinct.size else 0, alreadyQueued = 0, playing = played, failed = !played)
    }

    // Transport.

    /** Play or pause, as the play button does (starting again from the top when the queue has ended). */
    @OptIn(UnstableApi::class)
    suspend fun playPause() {
        client.withLink { Util.handlePlayPauseButtonAction(it.player) }
    }

    suspend fun play() {
        client.withLink { Util.handlePlayButtonAction(it.player) }
    }

    suspend fun pause() {
        client.withLink { it.player.pause() }
    }

    suspend fun skipNext() {
        client.withLink { it.player.seekToNextMediaItem() }
    }

    /** Back: restarts the track once it has played a while, else the previous track. */
    suspend fun skipPrevious() {
        client.withLink { it.player.seekToPrevious() }
    }

    /** Seeks the current track to [positionMs], never closer than [SEEK_END_GUARD_MS] to its end (see [guardedSeekTarget]). */
    suspend fun seekTo(positionMs: Long) {
        client.withLink { link ->
            val player = link.player
            player.seekTo(guardedSeekTarget(positionMs, player.duration))
        }
    }

    /**
     * Seeks to [fraction] (0..1) of the current track. The length is read now, not from the last snapshot: just after a track
     * change the snapshot can still hold the previous track's length.
     */
    suspend fun seekToFraction(fraction: Float) {
        client.withLink { link ->
            val player = link.player
            val duration = player.duration
            if (duration > 0) player.seekTo(guardedSeekTarget((fraction.coerceIn(0f, 1f) * duration).toLong(), duration))
        }
    }

    /**
     * Goes to the queue row at [index]: a later row is a jump (rows between are passed over), an earlier one a plain seek back. [start]:
     * paused, it starts to play as well.
     */
    suspend fun playQueueRow(index: Int, start: Boolean) {
        client.withLink { link ->
            link.player.seekTo(index, 0L)
            if (start) startIfPaused(link.player)
        }
    }

    private fun startIfPaused(player: Player) {
        if (!player.playWhenReady) player.play()
    }

    /**
     * A radio from [seed] ([com.fahadali.onemusic.engine.playback.RadioFeature]): what it did. A song on the phone is matched to its
     * YouTube Music track first ([RadioResult.NO_MATCH] when nothing is it); offline nothing is asked.
     */
    suspend fun startRadio(seed: Song): RadioResult = client.withLink { link ->
        val args = Bundle().apply { putBundle(SessionCommands.EXTRA_RADIO_SEED, seed.toSongBundle()) }
        try {
            val result = link.send(SessionCommands.START_RADIO, args).await()
            if (result.resultCode != SessionResult.RESULT_SUCCESS) return@withLink RadioResult.FAILED
            result.extras.getString(SessionCommands.EXTRA_RADIO_RESULT)
                ?.let { name -> RadioResult.entries.firstOrNull { it.name == name } } ?: RadioResult.FAILED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            RadioResult.FAILED
        }
    } ?: RadioResult.FAILED

    /** [song]'s info has changed, and with [fileMoved] the bytes of its file ([SessionCommands.SONG_CHANGED]). */
    suspend fun songChanged(song: Song, fileMoved: Boolean): Boolean {
        val args = bundleOf(SessionCommands.EXTRA_SONG to song.toSongBundle(), SessionCommands.EXTRA_FILE_MOVED to fileMoved)
        return client.withLink { it.sendAndWait(SessionCommands.SONG_CHANGED, args) } == true
    }

    suspend fun toggleShuffle(): Boolean = client.withLink { it.sendAndWait(SessionCommands.TOGGLE_SHUFFLE) } == true

    /** Repeat off, all, this song, off again. The service stores the choice. */
    suspend fun cycleRepeat(): Boolean = client.withLink { it.sendAndWait(SessionCommands.CYCLE_REPEAT) } == true

    /** Play speed, stored; the service puts it on the player (now if it is running, else when it starts). */
    fun setSpeed(speed: Float) {
        settings[Keys.PLAY_SPEED] = speed
    }

    // The queue page.

    /** Moves a row by drag. */
    suspend fun moveQueueRow(from: Int, to: Int) {
        client.withLink { it.player.moveMediaItem(from, to) }
    }

    /**
     * A row put into the user's queue: that occurrence moves, no copy is made. It goes to the front ([next]) or the end of it; null, as
     * the swipe setting says.
     */
    suspend fun moveToUserQueue(index: Int, song: Song, next: Boolean? = null): Boolean = client.withLink { link ->
        val args = rowArgs(index, song).apply { if (next != null) putBoolean(SessionCommands.EXTRA_QUEUE_MOVE_NEXT, next) }
        link.sendAndWait(SessionCommands.QUEUE_MOVE_TO_USER, args)
    } == true

    /**
     * A history row tapped: it plays again at the playhead, later history staying history. False when the service left the queue as
     * it was (the row is part of an album or playlist being played, or it moved): seek to it instead ([playQueueRow]).
     */
    suspend fun replayFromHistory(index: Int, song: Song): Boolean =
        client.withLink { link ->
            link.sendAndWait(SessionCommands.QUEUE_REPLAY_HISTORY, rowArgs(index, song)).also { if (it == true) startIfPaused(link.player) }
        } == true

    /** Removes one row; the queue page then offers an undo (PlaybackRuntime.QUEUE_UNDO_NOTICE). */
    suspend fun removeWithUndo(index: Int, song: Song): Boolean =
        client.withLink { it.sendAndWait(SessionCommands.QUEUE_REMOVE_WITH_UNDO, rowArgs(index, song)) } == true

    /** Removes the selected rows, with an undo. */
    suspend fun removeEntriesWithUndo(entries: List<QueueEntryIdentity>): Boolean {
        if (entries.isEmpty()) return false
        val args = Bundle().apply {
            putStringArrayList(SessionCommands.EXTRA_QUEUE_BULK_MEDIA_IDS, ArrayList(entries.map { it.mediaId }))
            putStringArrayList(SessionCommands.EXTRA_QUEUE_BULK_ENTRY_IDS, ArrayList(entries.map { it.queueEntryId.orEmpty() }))
            putBooleanArray(SessionCommands.EXTRA_QUEUE_BULK_ENTRY_ID_PRESENT, entries.map { it.queueEntryId != null }.toBooleanArray())
            putIntArray(SessionCommands.EXTRA_QUEUE_BULK_OCCURRENCES, entries.map { it.occurrence }.toIntArray())
        }
        return client.withLink { it.sendAndWait(SessionCommands.QUEUE_REMOVE_ENTRIES_WITH_UNDO, args) } == true
    }

    /** Clears the user's queue (the current song keeps playing), with an undo. */
    suspend fun clearUserQueueWithUndo(): Boolean =
        client.withLink { it.sendAndWait(SessionCommands.QUEUE_CLEAR_WITH_UNDO) } == true

    /** Clears everything after the current song, with an undo; a long list's songs that the player does not hold yet go too. */
    suspend fun clearUpcomingWithUndo(): Boolean =
        client.withLink { it.sendAndWait(SessionCommands.QUEUE_CLEAR_UPCOMING_WITH_UNDO) } == true

    /** Undoes the removal [token] names, while the service still offers it. */
    suspend fun undo(token: String): Boolean {
        val args = Bundle().apply { putString(SessionCommands.EXTRA_QUEUE_UNDO_TOKEN, token) }
        return client.withLink { it.sendAndWait(SessionCommands.QUEUE_UNDO, args) } == true
    }

    private fun rowArgs(index: Int, song: Song) = Bundle().apply {
        putInt(SessionCommands.EXTRA_QUEUE_MOVE_INDEX, index)
        putString(SessionCommands.EXTRA_QUEUE_MOVE_ENTRY, song.queueEntryId)
        putString(SessionCommands.EXTRA_QUEUE_MOVE_MEDIA, song.videoId)
    }

    companion object {
        /** A seek lands at least this far before the end, so dragging to the end never skips the track. */
        const val SEEK_END_GUARD_MS = 1_000L

        /**
         * Where a seek to [targetMs] lands in a track of [durationMs]: inside the track and at least [SEEK_END_GUARD_MS] before its
         * end. A lyric line timed against a slightly longer recording can ask for a point past the end, which would end the track.
         */
        fun guardedSeekTarget(targetMs: Long, durationMs: Long): Long =
            if (durationMs > 0) targetMs.coerceIn(0L, (durationMs - SEEK_END_GUARD_MS).coerceAtLeast(0L)) else targetMs.coerceAtLeast(0L)

        /**
         * The row where [mediaId] is already coming up after the current row [currentIndex] (the first such), or null. The current
         * track and history do not count: adding the song playing now queues it again.
         */
        fun upcomingOccurrence(rows: List<Song>, currentIndex: Int, mediaId: String): Int? =
            ((currentIndex + 1).coerceAtLeast(0) until rows.size).firstOrNull { rows[it].videoId == mediaId }

        private fun rowsOf(player: Player): List<Song> = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toSong() }

        private suspend fun SessionLink.sendAndWait(action: String, args: Bundle = Bundle.EMPTY): Boolean = try {
            send(action, args).await().resultCode == SessionResult.RESULT_SUCCESS
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
}

/** What adding several songs to the queue did, for the snackbar ("3 songs added · 1 already in the queue"). */
data class BulkQueueResult(
    val added: Int,
    val alreadyQueued: Int,
    /** Nothing was queued, so they started playing. */
    val playing: Boolean = false,
    /** The service could not be reached. */
    val failed: Boolean = false,
)

/** What adding a song to the queue did, for the snackbar. */
enum class QueueAddResult {
    /** Added after the songs already queued. */
    ADDED,

    /** Added to play next. */
    PLAYS_NEXT,

    /** It was already coming up and moved to where it was asked for ("Moved up in the queue"). */
    MOVED,

    /** It was already coming up, at that very place. */
    ALREADY_QUEUED,

    /** Nothing was queued, so it plays now (or the queue was replaced, for a tap). */
    PLAYING,

    /** The service could not be reached or refused. */
    FAILED,
}
