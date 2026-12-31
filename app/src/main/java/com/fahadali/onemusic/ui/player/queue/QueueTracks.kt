package com.fahadali.onemusic.ui.player.queue

import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import java.util.IdentityHashMap

/** One row of the queue page, and where it sits in the player's timeline. */
data class QueueTrack(
    val timelineIndex: Int,
    val song: Song,
    /** Stable for as long as the row exists, unique in its [QueueTracks]: the list's stable id comes from it. */
    val key: String,
    /** The row's queue entry id when no other row shares it. */
    val uniqueEntryId: String? = null,
    /** No other row holds this very [Song] object. */
    val uniqueSongReference: Boolean = false,
)

/**
 * Whether [other] is the same queue entry as this row, after the queue was read again. Rows read again carry copied metadata, so the
 * entry id decides; without one (or when it is shared) only the very same object counts.
 */
fun QueueTrack.sameEntryAs(other: QueueTrack): Boolean =
    if (uniqueEntryId != null && other.uniqueEntryId != null) {
        uniqueEntryId == other.uniqueEntryId && song.videoId == other.song.videoId
    } else {
        uniqueSongReference && other.uniqueSongReference && song === other.song
    }

/** The groups a row can be dragged within: the player keeps them apart, in this order, so a drag never leaves its own. */
enum class QueueSection { USER, CONTEXT, AUTOPLAY }

/** The queue as the page shows it: recent history (when shown), the current song, then what comes next, by group. */
class QueueTracks(
    val nowPlaying: QueueTrack?,
    val user: List<QueueTrack>,
    val context: List<QueueTrack>,
    val autoplay: List<QueueTrack>,
    val history: List<QueueTrack> = emptyList(),
) {
    operator fun get(section: QueueSection): List<QueueTrack> = when (section) {
        QueueSection.USER -> user
        QueueSection.CONTEXT -> context
        QueueSection.AUTOPLAY -> autoplay
    }

    /** Every row but the current one, in running order (history first). */
    val rows: List<QueueTrack> get() = history + user + context + autoplay

    /** What comes after the current song. */
    val upcoming: List<QueueTrack> get() = user + context + autoplay

    companion object {
        val EMPTY = QueueTracks(null, emptyList(), emptyList(), emptyList())
    }
}

/**
 * Splits the player's [queue] around [currentIndex]: the rows after it by tier (the user's queue, the album or list being played, autoplay
 * suggestions), and, with [showHistory], the rows before it. Each row keeps its index in the timeline, so a tap or a move names the
 * right occurrence.
 */
fun splitQueue(queue: List<Song>, currentIndex: Int, showHistory: Boolean = false): QueueTracks {
    if (currentIndex !in queue.indices) return QueueTracks.EMPTY
    // Keyed by the entry's own id, so a row keeps its identity through a reorder. Entries without one (a queue restored from before ids
    // existed) fall back to the song plus how many times it has come up so far: never its position, which changes with every move.
    val seen = HashMap<String, Int>()
    val occurrence = IntArray(queue.size) { i ->
        val id = queue[i].videoId
        seen.getOrDefault(id, 0).also { seen[id] = it + 1 }
    }
    // Two rows can share an entry id (a queue restored twice, an add replayed); a list's ids must be unique, so a repeat gets a suffix.
    val usedKeys = HashSet<String>()
    val entryCounts = queue.mapNotNull { it.queueEntryId }.groupingBy { it }.eachCount()
    val referenceCounts = IdentityHashMap<Song, Int>()
    queue.forEach { referenceCounts[it] = (referenceCounts[it] ?: 0) + 1 }
    fun track(index: Int, prefix: String): QueueTrack {
        val song = queue[index]
        val base = prefix + "_" + (song.queueEntryId ?: "${song.videoId}#${occurrence[index]}")
        var key = base
        var repeat = 1
        while (!usedKeys.add(key)) key = base + "~" + repeat++
        return QueueTrack(
            index, song, key,
            uniqueEntryId = song.queueEntryId?.takeIf { entryCounts[it] == 1 },
            uniqueSongReference = referenceCounts[song] == 1,
        )
    }
    val user = ArrayList<QueueTrack>()
    val context = ArrayList<QueueTrack>()
    val autoplay = ArrayList<QueueTrack>()
    for (index in currentIndex + 1 until queue.size) {
        when (queue[index].queueTier) {
            QueueTier.USER_QUEUE -> user += track(index, "user")
            QueueTier.CONTEXT -> context += track(index, "context")
            QueueTier.AUTOPLAY -> autoplay += track(index, "autoplay")
        }
    }
    val history = if (showHistory) (0 until currentIndex).map { track(it, "history") } else emptyList()
    return QueueTracks(track(currentIndex, "np"), user, context, autoplay, history)
}

/**
 * How fast (px a second, signed: negative scrolls back towards the start) the list carries itself along under a dragged row whose
 * edges are at [top] and [bottom], when it reaches into a [zone] at either end of the viewport ([viewportStart]..[viewportEnd]); zero
 * while the row is clear of both.
 *
 * Ramped by how far into the zone the row has reached, from a fifth of [speed] at its edge to all of it at the viewport's, so a row just
 * inside the zone visibly moves the list instead of creeping. A viewport too short to hold the row clear of both zones at once scrolls
 * neither way, rather than running away in one of them.
 */
fun edgeScrollSpeed(
    top: Float,
    bottom: Float,
    viewportStart: Int,
    viewportEnd: Int,
    zone: Float,
    speed: Float,
): Float {
    if (zone <= 0f) return 0f
    val intoStart = (viewportStart + zone) - top
    val intoEnd = bottom - (viewportEnd - zone)
    val reach = when {
        intoStart > 0f && intoEnd <= 0f -> -intoStart
        intoEnd > 0f && intoStart <= 0f -> intoEnd
        else -> return 0f
    }
    val ramp = speed * (0.2f + 0.8f * (kotlin.math.abs(reach) / zone).coerceAtMost(1f))
    return if (reach < 0f) -ramp else ramp
}
