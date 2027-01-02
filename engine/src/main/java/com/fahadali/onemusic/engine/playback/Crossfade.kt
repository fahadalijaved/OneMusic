package com.fahadali.onemusic.engine.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.playback.queue.isAtQueueEnd
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.engine.settings.SettingsStore
import com.fahadali.onemusic.engine.sound.DeckSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Crossfade between tracks (Settings > Playback): as a song runs out the next one fades in under it.
 *
 * Two songs at once need two players. The spare one is given the next song [CrossfadePlan.ARM_LEAD_MS] before the fade, so it is
 * loaded in time. When the fade starts it plays from silence, is given the rest of the queue around its song, and becomes the
 * session's player ([handOver]): the title, the lock screen and the queue move to the new song there. The first player only plays its
 * song out ([tail]), fading, and is then emptied to be the spare for the next change. Neither player ever plays the other's song, so
 * there is no seam to hide, and no seek: nothing is loaded twice.
 *
 * It only happens when a song runs out by itself. Pressing next, seeking or choosing another song cuts the leaving song in a moment,
 * and a pause at once. When the next song isn't loaded in time (a slow connection, a song that can't be played) there is no fade and
 * the queue moves on as it always does. Repeat-one, "stop after this song" and a music video's picture have none either.
 *
 * Main thread, like the players.
 */
@OptIn(UnstableApi::class)
class Crossfade(
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val sleepTimer: SleepTimer?,
    /** The session's player. */
    private val deck: () -> ExoPlayer?,
    /** Builds the second player, once, when a crossfade first needs it. */
    private val buildSpare: () -> ExoPlayer,
    /** Whether [MediaItem] may be blended (no music video's picture, which only one player can show). */
    private val blends: (MediaItem) -> Boolean,
    /** Moves the session, its listeners and audio focus from the first player to the second. */
    private val handOver: (outgoing: ExoPlayer, incoming: ExoPlayer) -> Unit,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val sound: DeckSound? = null,
    /** The listener has paused, and the music is only going quiet ([PauseFade]): no other song starts then. */
    private val pausing: () -> Boolean = { false },
) : TransitionState {

    private var spare: ExoPlayer? = null

    /** The song [spare] holds, ready to fade in, or null. */
    private var armed: MediaItem? = null

    /** A next song that couldn't be loaded: not tried again while it is the next one. */
    private var refused: MediaItem? = null

    /** The player still playing the song that is leaving, or null. */
    private var tail: ExoPlayer? = null

    /** While the session moves: what its listeners are told then is this fade's own doing. */
    private var handingOver = false
    private var watch: Job? = null
    private var blend: Job? = null

    /** The queue moves to the new song in one step, so no edit ever has to wait for a transition to end. */
    override fun isTransitioning(): Boolean = false

    override fun onSkipRequested() = cut()

    /** Edits to the queue leave a fade alone. A pause and a seek are seen on the player itself ([onDeckEvents], [onSeek]). */
    override fun cancelVisual() = Unit

    fun start() {
        scope.launch {
            combine(settings.flow(Keys.CROSSFADE_SECONDS), settings.flow(Keys.AUTO_MIX)) { _, auto -> auto }.collect { auto ->
                if (armed != null) sound?.measureMix(auto)
                look()
            }
        }
        sleepTimer?.let { timer -> scope.launch { combine(timer.deadline, timer.afterTrack, timer.afterQueue) { _, _, _ -> }.collect { look() } } }
    }

    fun release() {
        sound?.measureMix(false)
        watch?.cancel()
        blend?.cancel()
        tail?.release()
        spare?.takeIf { it !== tail }?.release()
        tail = null
        spare = null
        armed = null
    }

    /** The session's player changed in some way ([events]): the fade ahead is worked out again. */
    fun onDeckEvents(player: ExoPlayer, events: Player.Events) {
        if (handingOver) return
        if (tail != null) {
            when {
                !sounds(player) -> endNow(player)
                events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) -> cut()
            }
        }
        if (events.containsAny(*RELEVANT)) look()
    }

    /** The listener moved within the song, or to another. */
    fun onSeek() = cut()

    // ---- The song playing: when does its fade start? ----

    private fun look() {
        watch?.cancel()
        watch = scope.launch { follow() }
    }

    private suspend fun follow() {
        while (true) {
            val player = deck() ?: return
            val auto = settings[Keys.AUTO_MIX]
            val next = nextOf(player, auto)
            val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            val nextMs = spare?.takeIf { next != null && same(armed, next) }?.duration?.takeIf { it > 0 }
            val speed = player.playbackParameters.speed
            // Use a stable window for loading. Recalculating the lead from a changing level would unload the spare again.
            val window = if (auto) AutoMix.windowMs(CrossfadePlan.leftMs(duration, 0, speed))
            else CrossfadePlan.fadeMs(settings[Keys.CROSSFADE_SECONDS], duration, nextMs)
            if (next == null || window == 0L || !roomBeforeSleep(window)) {
                disarm()
                return
            }
            if (!same(refused, next)) refused = null
            // Paused or loading: whatever ends that comes back here.
            if (!player.isPlaying) return
            val left = CrossfadePlan.leftMs(duration, player.currentPosition, speed)
            val lead = left - window - CrossfadePlan.ARM_LEAD_MS
            if (lead > 0) {
                disarm()
                delay(lead)
                continue
            }
            if (left < CrossfadePlan.MIN_LEFT_MS || refused != null) {
                disarm()
                return
            }
            // The last fade still has the second player.
            if (tail != null) {
                delay(WAIT_MS)
                continue
            }
            if (!same(armed, next)) {
                arm(player, next, auto)
                continue
            }
            val into = spare ?: return
            val endingDb = if (auto) sound?.mixDb(player) else null
            val overlap = if (auto) {
                val limit = AutoMix.windowMs(CrossfadePlan.leftMs(duration, 0, speed), nextMs?.let { CrossfadePlan.leftMs(it, 0, speed) })
                AutoMix.overlapMs(limit, endingDb, sound?.mixDb(into))
            } else window
            when {
                into.playerError != null -> {
                    refused = next
                    disarm()
                    return
                }
                pausing() -> delay(WAIT_MS)
                overlap == 0L -> {
                    disarm()
                    return
                }
                left > window -> delay((left - window).coerceAtMost(CHECK_MS))
                left > overlap -> delay((left - overlap).coerceAtMost(WAIT_MS))
                into.playbackState == Player.STATE_READY -> {
                    val fade = if (auto) AutoMix.fadeMs(overlap, endingDb) else overlap
                    begin(player, into, minOf(fade, left))
                    return
                }
                else -> delay(WAIT_MS)
            }
        }
    }

    /** The song that follows by itself, if the two may be blended. */
    private fun nextOf(player: ExoPlayer, auto: Boolean): MediaItem? {
        if (!auto && settings[Keys.CROSSFADE_SECONDS] <= 0) return null
        if (player.repeatMode == Player.REPEAT_MODE_ONE || sleepTimer?.afterTrack?.value == true) return null
        if (sleepTimer?.afterQueue?.value == true && player.isAtQueueEnd()) return null
        val index = player.nextMediaItemIndex
        if (index == C.INDEX_UNSET || index == player.currentMediaItemIndex || index !in 0 until player.mediaItemCount) return null
        val current = player.currentMediaItem ?: return null
        val next = player.getMediaItemAt(index)
        if (auto && (current.mediaId == next.mediaId || current.isVideoOrigin || next.isVideoOrigin || current.sharesAlbumWith(next))) return null
        return next.takeIf { blends(current) && blends(next) }
    }

    /** The sleep timer has the volume in its last half minute: no fade then. */
    private fun roomBeforeSleep(fadeMs: Long): Boolean {
        val deadline = sleepTimer?.deadline?.value ?: return true
        return deadline - clock() > SleepTimer.FADE_OUT_DURATION_MS + CrossfadePlan.ARM_LEAD_MS + fadeMs
    }

    /** The same row of the queue, not only the same song (the row's place and list travel with its item). */
    private fun same(a: MediaItem?, b: MediaItem): Boolean = a === b || (a == b && a.queueEntryId == b.queueEntryId)

    // ---- The second player ----

    private fun arm(player: ExoPlayer, next: MediaItem, auto: Boolean) {
        val into = spare ?: buildSpare().also { spare = it }
        sound?.measureMix(auto)
        // One audio session for both, so the phone's sound effects hold through the change.
        if (into.audioSessionId != player.audioSessionId) into.audioSessionId = player.audioSessionId
        takeSettings(player, into)
        into.volume = 0f
        into.playWhenReady = false
        into.setMediaItem(next)
        into.prepare()
        armed = next
    }

    /** What is set on the session's player goes with the session: speed, skip silence, and the picture track being off. */
    private fun takeSettings(from: ExoPlayer, to: ExoPlayer) {
        to.playbackParameters = from.playbackParameters
        to.skipSilenceEnabled = from.skipSilenceEnabled
        to.trackSelectionParameters = from.trackSelectionParameters
    }

    private fun disarm() {
        if (armed == null) return
        sound?.measureMix(false)
        armed = null
        spare?.let(::empty)
    }

    private fun empty(player: ExoPlayer) {
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        player.volume = 1f
    }

    // ---- The fade ----

    private fun begin(out: ExoPlayer, into: ExoPlayer, fadeMs: Long) {
        sound?.measureMix(false)
        val at = out.nextMediaItemIndex
        takeSettings(out, into)
        into.play()
        val before = (0 until at).map(out::getMediaItemAt)
        val after = (at + 1 until out.mediaItemCount).map(out::getMediaItemAt)
        if (after.isNotEmpty()) into.addMediaItems(after)
        if (before.isNotEmpty()) into.addMediaItems(0, before)
        into.repeatMode = out.repeatMode
        armed = null
        spare = out
        tail = out
        val leaving = out.currentMediaItemIndex
        out.addListener(tailEnds)
        handingOver = true
        handOver(out, into)
        handingOver = false
        // Something that heard of the new song stopped it there and then (it doesn't play offline, say): the old one stops too.
        if (!sounds(into)) {
            endNow(into)
            return
        }
        blend = scope.launch {
            val started = clock()
            while (tail === out) {
                // Its song ended before the fade did: its player is on the next one of its old queue, or stopped.
                val over = out.currentMediaItemIndex != leaving || out.playerError != null
                val left = if (over || out.duration == C.TIME_UNSET) {
                    null
                } else {
                    CrossfadePlan.leftMs(out.duration, out.currentPosition, out.playbackParameters.speed)
                }
                val progress = CrossfadePlan.progress(clock() - started, fadeMs, left)
                into.volume = CrossfadePlan.coming(progress)
                out.volume = if (over) 0f else CrossfadePlan.leaving(progress)
                if (progress >= 1f) break
                delay(STEP_MS)
            }
            endTail()
            into.volume = 1f
            // The song now playing may be nearly over itself.
            look()
        }
    }

    /** The leaving song's player: it goes quiet the moment its song is over, before the next one in its old queue can start. */
    private val tailEnds = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            tail?.volume = 0f
        }

        override fun onPlayerError(error: PlaybackException) {
            tail?.volume = 0f
        }
    }

    /** Whether the session's player is playing, or loading to play. */
    private fun sounds(player: ExoPlayer): Boolean =
        player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)

    /** The leaving song goes in a moment, and the one playing comes up to full: quick, but without a click. */
    private fun cut() {
        val out = tail ?: return
        val player = deck() ?: return
        blend?.cancel()
        blend = scope.launch {
            val fromOut = out.volume
            val from = player.volume
            for (step in 1..CUT_STEPS) {
                delay(CUT_STEP_MS)
                val done = step.toFloat() / CUT_STEPS
                out.volume = fromOut * (1f - done)
                player.volume = from + (1f - from) * done
            }
            endTail()
            look()
        }
    }

    /** The music stopped: so does the leaving song. */
    private fun endNow(player: ExoPlayer) {
        if (tail == null) return
        blend?.cancel()
        endTail()
        player.volume = 1f
    }

    private fun endTail() {
        val out = tail ?: return
        tail = null
        out.removeListener(tailEnds)
        empty(out)
    }

    private companion object {
        /** How often the fade sets the volumes. */
        const val STEP_MS = 40L

        /** How often to see whether the next song is loaded, once its fade is due. */
        const val WAIT_MS = 150L

        /** The longest wait before the fade without looking at the position again. */
        const val CHECK_MS = 2_000L
        const val CUT_STEPS = 6
        const val CUT_STEP_MS = 20L

        val RELEVANT = intArrayOf(
            Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED,
            Player.EVENT_MEDIA_ITEM_TRANSITION,
            Player.EVENT_POSITION_DISCONTINUITY,
            Player.EVENT_TIMELINE_CHANGED,
            Player.EVENT_REPEAT_MODE_CHANGED,
            Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
        )
    }
}
