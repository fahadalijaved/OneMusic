package com.fahadali.onemusic.engine.party

import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.model.durationMillis
import kotlinx.serialization.Serializable
import java.util.Locale

/*
 * Listening together: what a session is, as the server tells it (server/README.md has the messages). The names here are the server's.
 */

/** Someone in the session. [away]: their phone stands aside (paused by a call, or for themselves) while the session goes on. */
@Serializable
data class PartyMember(
    val id: String,
    val name: String = "",
    val host: Boolean = false,
    val connected: Boolean = false,
    val away: Boolean = false,
)

/**
 * A song as the session knows it: which one, and what to show. How each phone gets its sound (the network, its song cache, a download)
 * is that phone's own business. [entry] names this one place in the queue, the same on every phone, so a song queued twice is two.
 */
@Serializable
data class PartyTrack(
    val entry: String,
    val id: String,
    val title: String = "",
    val artist: String = "",
    val art: String? = null,
    val ms: Long = 0,
    val auto: Boolean = false,
)

/**
 * What plays. [pos] is not where the music is now but where it was, or will be, at [at] on the server's clock: a message that comes
 * late still says exactly where to be. While [starting], the phones load the song and are about to be given one instant to start at.
 */
@Serializable
data class PartyPlayback(
    val seq: Int = 0,
    val track: PartyTrack? = null,
    val playing: Boolean = false,
    val starting: Boolean = false,
    val pos: Long = 0,
    val at: Long = 0,
    /** Who chose it. */
    val by: String? = null,
)

/** What comes after the song playing. */
@Serializable
data class PartyQueue(val seq: Int = 0, val items: List<PartyTrack> = emptyList())

/** The session this phone is in, or none ([code] null). */
data class PartyState(
    val code: String? = null,
    val you: String? = null,
    /** Whether this phone started the session, rather than joined it. */
    val startedHere: Boolean = false,
    val members: List<PartyMember> = emptyList(),
    /** Only the host changes what plays. */
    val locked: Boolean = false,
    val playback: PartyPlayback = PartyPlayback(),
    val queue: PartyQueue = PartyQueue(),
    /** Whether the server hears this phone now; a session outlives a lost connection for a few minutes. */
    val connected: Boolean = false,
) {
    val inParty: Boolean get() = code != null
    val me: PartyMember? get() = members.firstOrNull { it.id == you }
    val isHost: Boolean get() = me?.host == true
    val controlsLocked: Boolean get() = inParty && locked && !isHost
}

/** Why a session could not be started or joined, or why it is over. */
enum class PartyProblem {
    /** No session has that code (any more). */
    NO_SESSION,
    FULL,

    /** Too many tries, or the server has no room. */
    BUSY,

    /** The server speaks a newer or older language than this app. */
    VERSION,
    UNREACHABLE,

    /** The host took this phone out. */
    REMOVED,
    ;

    companion object {
        fun of(error: String?): PartyProblem = when (error) {
            "no_session" -> NO_SESSION
            "full" -> FULL
            "busy", "too_fast" -> BUSY
            "version", "hello" -> VERSION
            else -> UNREACHABLE
        }
    }
}

internal fun Song.toPartyTrack(entry: String, playerMs: Long = 0): PartyTrack = PartyTrack(
    entry = entry,
    id = videoId,
    title = title,
    artist = artist,
    art = thumbnailUrl?.takeIf { it.startsWith("https://") },
    ms = playerMs.takeIf { it > 0 } ?: durationMillis(),
    auto = fromAutoplay,
)

internal fun PartyTrack.toSong(): Song = Song(
    videoId = id,
    title = title,
    artist = artist,
    thumbnailUrl = art,
    durationText = ms.takeIf { it > 0 }?.let { val s = it / 1000; String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60) },
    queueTier = if (auto) QueueTier.AUTOPLAY else QueueTier.CONTEXT,
    queueEntryId = entry,
)
