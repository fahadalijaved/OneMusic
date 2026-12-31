package com.fahadali.onemusic.engine.party

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.JsonObjectBuilder

/** What [PartySync] needs of a session: what it says, its clock, and a way to tell it something. */
interface PartyLink {
    val state: StateFlow<PartyState>

    /** False when the line is down: nothing was sent. */
    fun send(message: JsonObjectBuilder.() -> Unit): Boolean

    /** When the server last said anything, on this phone's clock. Whatever it is told it answers in some way. */
    fun heardAt(): Long

    /** What the server's clock says now; null until it has been heard. */
    fun serverNow(): Long?

    /** Leaves the session; the others go on. */
    fun leave()

    /** The listener wants back into the session after standing aside. */
    val returns: Flow<Unit> get() = emptyFlow()

    /** Something the listener is to be told. */
    fun tell(notice: PartyNotice) = Unit

    /**
     * Where the session's music is now, also past the song's end: only the player knows for sure where that is. Null while it cannot be
     * known: it plays and the server's clock has not been heard.
     */
    fun positionMs(): Long? {
        val p = state.value.playback
        if (!p.playing || p.starting) return p.pos
        val now = serverNow() ?: return null
        return p.pos + (now - p.at).coerceAtLeast(0)
    }

    /** How long until the start everyone was given; 0 when it has been. */
    fun untilStartMs(): Long = serverNow()?.let { (state.value.playback.at - it).coerceIn(0, MAX_LEAD_MS) } ?: 0

    private companion object {
        /** No start is further ahead than this, whatever a clock says. */
        const val MAX_LEAD_MS = 2_000L
    }
}

/** What a listener hears about their session in passing. */
sealed interface PartyNotice {
    data class Joined(val name: String) : PartyNotice
    data class Left(val name: String) : PartyNotice

    /** The one who was the host left, and this phone is it now. */
    data object NowHost : PartyNotice

    /** They wanted to change what plays, and only the host can. */
    data class OnlyHost(val host: String) : PartyNotice

    /** They play a song only this phone has: the others go on without them. */
    data object OnlyHere : PartyNotice

    /** The session is over for this phone, without it leaving. */
    data class Ended(val why: PartyProblem) : PartyNotice
}
