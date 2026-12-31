package com.fahadali.onemusic.lyrics

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.lyrics.LyricsChoices
import com.fahadali.onemusic.engine.lyrics.LyricsRepository
import com.fahadali.onemusic.engine.lyrics.LyricsResult
import com.fahadali.onemusic.engine.lyrics.LyricsSync
import com.fahadali.onemusic.engine.lyrics.LyricsTrack
import com.fahadali.onemusic.engine.lyrics.letters.HindiLetters
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.playback.PlaybackEvent
import com.fahadali.onemusic.engine.playback.ServiceFeature
import com.fahadali.onemusic.engine.playback.ServiceHost
import com.fahadali.onemusic.engine.playback.toSong
import com.fahadali.onemusic.engine.settings.Keys
import com.fahadali.onemusic.ui.player.lyrics.adjustedLyricsPosition
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The words being sung, live outside the app: on the lock screen, in One UI's Now Bar and in the status bar ([Place]), while a song with
 * timed lyrics plays. They are the lyrics the player's own page shows, with its timing and its letters. Nothing runs while the music rests,
 * while the display is off, or when they are off (Settings > Lyrics).
 */
class LiveLyrics(
    private val lyrics: LyricsRepository,
    private val choices: LyricsChoices,
    private val unchosen: () -> Place?,
    private val sinks: (Place, ServiceHost) -> Sink,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val downloadedUri: (String) -> String?,
) : ServiceFeature {

    /** Where the words stand; [word] is the setting's. */
    enum class Place(val word: String) {
        /** Where the song's name does on the system's media controls, which let a long line scroll by: the whole line. */
        CONTROLS("controls"),

        /** On a card of their own, with room for a few words: the line in pieces. */
        CARD("card");

        companion object {
            const val OFF = "off"

            /** The setting's place; null: off. While nobody has chosen, [unchosen]. */
            fun of(word: String, unchosen: Place?): Place? = if (word.isEmpty()) unchosen else entries.firstOrNull { it.word == word }

            /** Where they stand while nobody has chosen: on One UI their card, or the controls where the card isn't allowed; else nowhere. */
            fun unchosen(oneUi: Boolean, cardAllowed: Boolean): Place? = if (oneUi) if (cardAllowed) CARD else CONTROLS else null
        }
    }

    /** Shows the words in one [Place] ([LiveLyricsTitle], [LiveLyricsNotification]), or keeps a test's record. */
    interface Sink {
        /** Whether this phone shows them at all, and is allowed to. */
        fun ready(): Boolean

        /** [step] of [song]; false when the person has put it away: not again for this song. */
        suspend fun show(song: Song, step: LiveLyricsSteps.Step): Boolean

        /** Another song has begun; its words may follow. */
        fun songChanged() = Unit
        fun clear()
    }

    private class Words(val song: Song, val track: LyricsTrack, val steps: List<LiveLyricsSteps.Step>)

    private var host: ServiceHost? = null
    private var place: Place? = null
    private var sink: Sink? = null
    private val jobs = mutableListOf<Job>()
    private var loading: Job? = null
    private var following: Job? = null
    private var words: Words? = null

    /** What stands there now, and since when. */
    private var shown: LiveLyricsSteps.Step? = null
    private var shownAt = 0L
    private var displays: DisplayManager? = null

    private val listener = object : Player.Listener {
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            // On to another song: these are not its words.
            if (new.mediaItem != null && new.mediaItem?.mediaId != words?.song?.videoId) following?.cancel() else follow()
        }

        override fun onPlaybackParametersChanged(parameters: PlaybackParameters) = follow()
    }

    private val display = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY && following?.isActive != true) follow()
        }

        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
    }

    override fun onAttach(host: ServiceHost) {
        this.host = host
        host.addDeckListener(listener)
        displays = host.context.getSystemService(DisplayManager::class.java)?.also { it.registerDisplayListener(display, Handler(Looper.getMainLooper())) }
        jobs += host.scope.launch {
            host.events.collect { event ->
                when (event) {
                    is PlaybackEvent.TrackChanged -> {
                        shown = null
                        sink?.songChanged()
                        load()
                    }
                    is PlaybackEvent.PlayingChanged -> if (words == null && event.playing) load() else follow()
                    else -> Unit
                }
            }
        }
        jobs += host.scope.launch {
            merge(
                host.settings.flow(Keys.LYRICS_LIVE).drop(1).map { },
                host.settings.flow(Keys.LYRICS_HINDI).drop(1).map { },
                choices.songs.map { songs -> words?.let { songs[it.track.key]?.source } }.drop(1).map { },
            ).collect { load() }
        }
    }

    override fun onDetach() {
        host?.removeDeckListener(listener)
        displays?.unregisterDisplayListener(display)
        displays = null
        loading?.cancel()
        following?.cancel()
        jobs.forEach(Job::cancel)
        jobs.clear()
        words = null
        hide()
        sink = null
        place = null
        host = null
    }

    private fun hide() {
        shown = null
        sink?.clear()
    }

    /** The lyrics of the song playing now, then along with it. */
    private fun load() {
        val host = host ?: return
        loading?.cancel()
        following?.cancel()
        words = null
        shown = null
        val place = Place.of(host.settings[Keys.LYRICS_LIVE], unchosen())
        if (place != this.place) {
            sink?.clear()
            this.place = place
            sink = place?.let { sinks(it, host) }
        }
        if (sink?.ready() != true) return hide()
        val item = host.player.currentMediaItem ?: return hide()
        loading = host.scope.launch {
            // Another song's words don't wait for this one's.
            val late = launch {
                delay(LATE_MS)
                hide()
            }
            // A run of skips asks for nothing.
            delay(SETTLE_MS)
            val song = item.toSong()
            val track = LyricsTrack.of(song, length(host), withContext(io) { runCatching { downloadedUri(song.videoId) }.getOrNull() })
            val found = lyrics.forTrack(track) as? LyricsResult.Found
            val steps = found?.takeIf { it.sync != LyricsSync.NONE }?.let {
                withContext(io) {
                    val lines = HindiLetters.write(it.lines, HindiLetters.Letters.of(host.settings[Keys.LYRICS_HINDI]))
                    if (place == Place.CONTROLS) LiveLyricsSteps.of(lines, whole = true) else LiveLyricsSteps.of(lines, ruler = LiveLyricsNotification.ruler(host.context))
                }
            }
            late.cancel()
            if (host.player.currentMediaItem?.mediaId != item.mediaId) return@launch
            if (steps.isNullOrEmpty()) return@launch hide()
            words = Words(song, track, steps)
            follow()
        }
    }

    /** The song's length: some sources tell two songs of one name apart by it. */
    private suspend fun length(host: ServiceHost): Long {
        repeat(LENGTH_TRIES) {
            host.player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { return it }
            delay(SETTLE_MS)
        }
        return 0L
    }

    private fun follow() {
        val host = host ?: return
        following?.cancel()
        val words = words ?: return
        val sink = sink ?: return
        following = host.scope.launch {
            while (true) {
                val player = host.player
                if (!player.isPlaying) {
                    // Not for a moment's buffering, or a jump in the song.
                    delay(REST_MS)
                    if (!host.player.isPlaying) return@launch hide()
                    continue
                }
                if (dark()) return@launch
                val offset = host.settings[Keys.LYRICS_OFFSET_MS] + (choices.songs.value[words.track.key]?.offsetMs ?: 0)
                val position = adjustedLyricsPosition(player.currentPosition, offset) + LEAD_MS
                val index = LiveLyricsSteps.at(words.steps, position)
                val step = words.steps[index]
                if (step !== shown) {
                    val early = shownAt + APART_MS - SystemClock.uptimeMillis()
                    if (early > 0) {
                        delay(early)
                        continue
                    }
                    if (!sink.show(words.song, step)) {
                        this@LiveLyrics.words = null
                        return@launch
                    }
                    shown = step
                    shownAt = SystemClock.uptimeMillis()
                }
                val next = words.steps.getOrNull(index + 1)?.atMs ?: (position + CHECK_MS)
                val speed = player.playbackParameters.speed.coerceAtLeast(0.1f)
                delay(((next - position) / speed).toLong().coerceIn(MOMENT_MS, CHECK_MS))
            }
        }
    }

    /** The display shows nothing at all. The always-on display does: the words go on there. */
    private fun dark(): Boolean = displays?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_OFF

    private companion object {
        const val SETTLE_MS = 400L
        const val LENGTH_TRIES = 12
        const val REST_MS = 1_500L
        const val LATE_MS = 1_200L
        const val CHECK_MS = 10_000L
        const val MOMENT_MS = 20L

        /** The words are handed over this much before they are sung: the system takes a moment to show them. */
        const val LEAD_MS = 200L

        /** No two updates closer than this, wherever the song jumps to. */
        const val APART_MS = 350L
    }
}
