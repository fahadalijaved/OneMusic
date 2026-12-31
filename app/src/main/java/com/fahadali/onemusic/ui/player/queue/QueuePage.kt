package com.fahadali.onemusic.ui.player.queue

import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import com.fahadali.onemusic.engine.playback.client.PlayerSnapshot

/** Where a row of the queue page sits: the group it is in, which also says what can be done with it. */
enum class RowPlace {
    /** Played before the current song (shown when "Show played songs" is on). A tap plays it again. */
    HISTORY,

    /** The current song. */
    NOW,

    /** Added with Play next or Add to queue. */
    USER,

    /** The album or list being played. */
    CONTEXT,

    /** Suggested to follow (autoplay; none for local files yet). */
    AUTOPLAY;

    /** Rows here can be dragged within their group. */
    val draggable: Boolean get() = this == USER || this == CONTEXT || this == AUTOPLAY

    /** Rows here can be swiped away. */
    val removable: Boolean get() = this != NOW

    /** Rows here can be swiped into the user's queue (they are not in it already). */
    val queueable: Boolean get() = this == CONTEXT || this == AUTOPLAY

    /** The drag group of this place, or null where rows do not move. */
    val section: QueueSection?
        get() = when (this) {
            USER -> QueueSection.USER
            CONTEXT -> QueueSection.CONTEXT
            AUTOPLAY -> QueueSection.AUTOPLAY
            else -> null
        }
}

/** One item of the queue page's list, in order. */
sealed interface QueueItem {
    /** The line over the songs: the order they play in, and which of how many plays now ([position] from 1). */
    data class Top(val position: Int, val count: Int, val shuffled: Boolean) : QueueItem

    /**
     * A song. [playing] marks the current one while it plays (its mark moves); [unavailable]: offline, a YouTube Music song not on the
     * phone (dimmed, "Not available offline"; the player passes over it).
     */
    data class Row(val track: QueueTrack, val place: RowPlace, val playing: Boolean = false, val unavailable: Boolean = false) : QueueItem

    /** Only the current song is queued: what to do to add more. */
    data object NothingNext : QueueItem
}

/** What the queue page shows. */
data class QueuePage(
    val tracks: QueueTracks = QueueTracks.EMPTY,
    val items: List<QueueItem> = emptyList(),
    /** Songs from the current one to the end. */
    val songCount: Int = 0,
    /** The current track's length, for the time left. */
    val currentDurationMs: Long = 0,
    /** The rest of the queue after the current song, summed (rows with no known length count as nothing). */
    val upcomingMs: Long = 0,
    /** The queue's revision ([PlayerSnapshot.queueRevision]) these rows were read from. */
    val revision: Long = 0,
    val connected: Boolean = false,
) {
    /** Nothing queued. */
    val empty: Boolean get() = tracks.nowPlaying == null

    /** Time left in the queue with the playhead at [positionMs] of the current song. */
    fun timeLeftMs(positionMs: Long): Long {
        val current = if (currentDurationMs > 0) (currentDurationMs - positionMs).coerceAtLeast(0) else 0
        return current + upcomingMs
    }

    companion object {
        fun from(snapshot: PlayerSnapshot, showHistory: Boolean, unavailable: (Song) -> Boolean = { false }): QueuePage {
            val index = if (snapshot.current == null) -1 else snapshot.currentIndex
            val tracks = splitQueue(snapshot.queue, index, showHistory)
            val now = tracks.nowPlaying
            val current = now?.song
            val currentDuration = if (snapshot.durationMs > 0) snapshot.durationMs else current?.durationMillis() ?: 0
            return QueuePage(
                tracks = tracks,
                items = queueItems(tracks, QueueItem.Top(index + 1, snapshot.queue.size, snapshot.shuffle), snapshot.playWhenReady, unavailable),
                songCount = if (now == null) 0 else 1 + tracks.upcoming.size,
                currentDurationMs = currentDuration,
                upcomingMs = tracks.upcoming.sumOf { it.song.durationMillis() },
                revision = snapshot.queueRevision,
                connected = snapshot.connected,
            )
        }
    }
}

/**
 * The list of the queue page, as One UI 9.5 has it: one line ([top]) and the songs under it in the order they play, with no headings
 * between them: the songs played before (when shown), the one playing now, the user's own, the album's or list's, autoplay's. With
 * nothing after the current song a note says how to add some.
 */
fun queueItems(tracks: QueueTracks, top: QueueItem.Top? = null, playing: Boolean = false, unavailable: (Song) -> Boolean = { false }): List<QueueItem> {
    val now = tracks.nowPlaying ?: return emptyList()
    val items = ArrayList<QueueItem>()
    fun add(rows: List<QueueTrack>, place: RowPlace) = rows.mapTo(items) { QueueItem.Row(it, place, unavailable = unavailable(it.song)) }
    top?.let(items::add)
    add(tracks.history, RowPlace.HISTORY)
    items += QueueItem.Row(now, RowPlace.NOW, playing)
    add(tracks.user, RowPlace.USER)
    add(tracks.context, RowPlace.CONTEXT)
    add(tracks.autoplay, RowPlace.AUTOPLAY)
    if (tracks.upcoming.isEmpty()) items += QueueItem.NothingNext
    return items
}

/**
 * The rows of one drag group as the page shows them after a drag moved [key] there: the timeline move that gives the player the same
 * order. Rows of a group are consecutive in the timeline, so one move from the row's old index to the index of the row whose place it
 * took is enough. Null when the row did not end up anywhere else.
 */
fun dropMove(before: List<QueueTrack>, after: List<QueueTrack>, key: String): Pair<Int, Int>? {
    val from = before.indexOfFirst { it.key == key }
    val to = after.indexOfFirst { it.key == key }
    if (from < 0 || to < 0 || from == to || before.size != after.size) return null
    return before[from].timelineIndex to before[to].timelineIndex
}
