package com.fahadali.onemusic.engine.cast

import java.util.ArrayDeque

/**
 * The time of a song that sounds on a TV, for the player on this phone, which goes through the song along with it without a sound
 * ([CastSink]). The TV's word moves it ([run], [stand]); it never passes the end of a song before the TV has ([songEnded]).
 *
 * The phone's player and the TV's follower ask and tell from their own threads.
 */
class CastClock(private val nowUs: () -> Long) {

    /** Whether songs sound on a TV now: read by the sink as it starts afresh. */
    @Volatile var active = false

    /** One song on the player's own time line, which goes on from song to song: where it starts, and what its own zero is there. */
    private class Song(val fromUs: Long, val zeroUs: Long)

    private val songs = ArrayDeque<Song>()

    /** How far the player has handed over sound. */
    private var writtenUs = 0L
    private var atUs = UNSET

    /** The TV's place in the song at an instant of [nowUs]; null while it stands. */
    private var said: Pair<Long, Long>? = null
    private var playing = false
    private var lastSong = false
    private var over = false

    /** The TV loads, looks for a place or is paused: the time stands. */
    @Synchronized fun stand() {
        positionUs()
        said = null
    }

    /** The TV sounds, [positionMs] into the song. */
    @Synchronized fun run(positionMs: Long) {
        said = positionMs * 1000 to nowUs()
    }

    /** The TV has come to the end of the song: the player may go on to the next, or end. */
    @Synchronized fun songEnded() {
        said = null
        if (songs.size > 1) {
            songs.removeFirst()
            atUs = songs.peekFirst()!!.fromUs
        } else {
            // The next one has not been handed over yet, or there is none.
            over = true
        }
    }

    // The sink's side.

    /** The player starts anew, at another place perhaps. What the TV said of its place in the song still holds. */
    @Synchronized internal fun restart() {
        songs.clear()
        atUs = UNSET
        lastSong = false
        over = false
    }

    @Synchronized internal fun setPlaying(on: Boolean) {
        // What the TV said still holds: paused here only while the next sound is fetched, the player catches up with it afterwards.
        positionUs()
        playing = on
    }

    /** The next piece of sound, from [timeUs] on the player's time line. False: not yet, there is enough. */
    @Synchronized internal fun take(timeUs: Long, zeroUs: Long, newSong: Boolean): Boolean {
        if (atUs == UNSET) {
            atUs = timeUs
            writtenUs = timeUs
            songs.addLast(Song(timeUs, zeroUs))
        } else if (newSong) {
            // The song before ends where this one's zero is; its first sound may come a moment later.
            songs.addLast(Song(if (zeroUs in atUs..timeUs) zeroUs else timeUs, zeroUs))
            if (over) {
                over = false
                songs.removeFirst()
                atUs = songs.peekFirst()!!.fromUs
            }
        }
        lastSong = false
        if (!over && timeUs > positionUs() + AHEAD_US) return false
        writtenUs = maxOf(writtenUs, timeUs)
        return true
    }

    @Synchronized internal fun noMore() {
        lastSong = true
    }

    @Synchronized internal fun ended() = lastSong && over
    @Synchronized internal fun pending() = atUs != UNSET && !(lastSong && over)

    /** Where the player is on its time line; [UNSET] before there is any sound. */
    @Synchronized internal fun positionUs(): Long {
        if (atUs == UNSET) return UNSET
        // The TV is through with it, sooner than its length said perhaps: so is the player, as fast as it can.
        if (over) {
            atUs = maxOf(atUs, writtenUs)
            return atUs
        }
        val s = said
        val song = songs.peekFirst()
        if (s != null && song != null && playing) {
            val there = song.zeroUs + s.first + (nowUs() - s.second)
            val next = songs.elementAtOrNull(1)
            val end = if (next != null) next.fromUs - 1 else writtenUs
            atUs = maxOf(atUs, minOf(there, end))
        }
        return atUs
    }

    companion object {
        const val UNSET = Long.MIN_VALUE

        /** How much sound is taken ahead of where the TV is. */
        private const val AHEAD_US = 3_000_000L
    }
}
