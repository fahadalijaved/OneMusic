package com.fahadali.onemusic.engine.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The music goes quiet before it pauses and comes back gently when it resumes (Settings > Audio). Only for what the listener asks for:
 * a call, another app's sound or an unplugged headset stops the deck itself, at once.
 *
 * While it goes quiet ([pausing]) the deck still plays, but the session already says it is paused, so a button never waits for the
 * sound. Whoever else has the deck's volume, a crossfade or the sleep timer, keeps it: then a pause is a plain one.
 *
 * Main thread, like the players.
 */
class PauseFade(
    private val scope: CoroutineScope,
    /** Whether it is switched on, and the sound comes from a deck whose volume can be set. */
    private val allowed: () -> Boolean,
    /** How long a fade takes, in milliseconds. */
    private val length: () -> Long = { SHORT_MS },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /** The listener has paused, and the music is going quiet. */
    var pausing = false
        private set

    private var deck: Player? = null
    private var job: Job? = null

    /** The deck's volume is this one's to set. */
    private val holds get() = job?.isActive == true

    /** Pauses [player], after the fade if there is to be one. */
    fun pause(player: Player, pause: () -> Unit) {
        if (pausing && deck === player) return
        val mine = holds && deck === player
        if (!allowed() || !player.isPlaying || !mine && player.volume < 1f) {
            pause()
            if (mine) rest(player)
            return
        }
        val room = min(length(), left(player))
        if (room < STEP_MS) return pause()
        pausing = true
        ramp(player, room, { from, done -> from * cos(done * PI / 2).toFloat() }) { stopNow(player, pause) }
    }

    /** Starts [player], or keeps it going if it was only going quiet. */
    fun play(player: Player, play: () -> Unit) {
        val mine = holds && deck === player
        val resumes = !player.playWhenReady && player.playbackState == Player.STATE_READY
        when {
            pausing && mine -> pausing = false
            resumes && allowed() && (mine || player.volume >= 1f) -> player.volume = 0f
            else -> {
                if (mine && !player.playWhenReady) full(player)
                return play()
            }
        }
        play()
        ramp(player, length(), { from, done -> from + (1f - from) * sin(done * PI / 2).toFloat() }) { full(player) }
    }

    /** Something else is about to happen to the song: a pause under way is done now. */
    fun settle() {
        val player = deck ?: return
        if (pausing) stopNow(player, player::pause)
    }

    private fun stopNow(player: Player, pause: () -> Unit) {
        pause()
        pausing = false
        rest(player)
    }

    /** The volume goes back up only when the last of the sound is out: nothing of it is heard. */
    private fun rest(player: Player) {
        job?.cancel()
        deck = player
        job = scope.launch {
            delay(REST_MS)
            full(player)
        }
    }

    private fun full(player: Player) {
        job?.cancel()
        job = null
        deck = null
        player.volume = 1f
    }

    /** What is left of the song, as the clock on the wall counts it: the next one must not start in the middle of a fade. */
    private fun left(player: Player): Long {
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration <= 0) return Long.MAX_VALUE
        val speed = player.playbackParameters.speed
        return ((duration - player.currentPosition) / speed).toLong() - END_MS
    }

    private fun ramp(player: Player, length: Long, volume: (from: Float, done: Float) -> Float, end: () -> Unit) {
        job?.cancel()
        deck = player
        val from = player.volume
        val started = clock()
        job = scope.launch {
            // Stopped by something else meanwhile, a call say: nothing is left to fade.
            while (player.playWhenReady) {
                val done = ((clock() - started).toFloat() / length).coerceIn(0f, 1f)
                player.volume = volume(from, done).coerceIn(0f, 1f)
                if (done >= 1f) break
                delay(STEP_MS)
            }
            end()
        }
    }

    companion object {
        const val SHORT_MS = 400L

        /** What Settings offers. */
        val LENGTHS = listOf(SHORT_MS, 1_000L, 2_000L)
        const val REST_MS = 150L
        private const val STEP_MS = 16L
        private const val END_MS = 100L
    }
}
