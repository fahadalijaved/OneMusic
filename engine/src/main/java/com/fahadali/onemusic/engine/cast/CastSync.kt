package com.fahadali.onemusic.engine.cast

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.stream.YouTubeUris
import com.fahadali.onemusic.engine.playback.toSong
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/**
 * Keeps a TV and the player on this phone together, for as long as the listener wants the music there.
 *
 * The phone's player goes on playing, without a sound and at the TV's pace ([CastSink], [CastClock]): it has the queue, and everything
 * that follows the music follows it. From it the TV is told what to play, from where, and whether; what is done on the TV itself, with its
 * remote or another phone, is done here too. Songs reach the TV from this phone ([CastServer]), the next one a while before it is due, so
 * that the TV goes on to it by itself.
 *
 * Main thread only, but for the reading of files.
 */
@OptIn(UnstableApi::class)
class CastSync(
    private val scope: CoroutineScope,
    private val session: CastSession,
    private val deck: () -> ExoPlayer?,
    private val clock: CastClock,
    private val server: CastServer,
    /** What is inside a file on the phone. */
    private val inspect: (Uri) -> Inside,
    private val nowMs: () -> Long,
    private val hooks: Hooks,
    /** Whether the music stops with this song, so that nothing may follow it by itself. */
    private val stopsAfterSong: () -> Boolean = { false },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : Player.Listener {

    /** What the service puts aside while the music is away, and takes up again. */
    interface Hooks {
        /** Whether the music can go to a TV now. */
        val mayLeave: Boolean

        fun onAway()
        fun onBack()

        /** The TV's volume moved, or ([cameOrWent]) is the one to turn now or no longer. */
        fun onVolume(cameOrWent: Boolean)

        /** Whether the TV is fetching the song has changed. */
        fun onShownChanged()
    }

    /** The coding of a file's sound, as a media type, and its samples a second; null and 0 where that is not known. */
    data class Inside(val codec: String?, val rateHz: Int)

    /** One playing of one song on the phone's player: the same song again is another. */
    private class Turn(val place: Any, val item: MediaItem)

    private sealed interface Found
    private class Ready(val song: CastSong) : Found
    private data object NoWay : Found
    private data object NotNow : Found

    /** What the TV has. [turn] is null between the TV going on to it and the player here following. */
    private class There(var turn: Turn?, val place: Any, val song: CastSong, var plays: Boolean, var loaded: Boolean) {
        var finished = false

        /** Until when it should be heard of, for a song the TV goes on to by itself. */
        var dueBy: Long? = null
    }

    /** What the TV goes on to by itself. */
    private class Ahead(val place: Any, val song: CastSong)

    private enum class Over { LOST, TAKEN, NOTHING_PLAYS }

    private val turns = MutableStateFlow<Turn?>(null)
    private var on: There? = null
    private var ahead: Ahead? = null
    private var numbers: Map<String, Int> = emptyMap()

    /** Songs it was to go on to and then not any more, in case it does all the same. */
    private val takenBack = HashSet<String>()

    /** The place the listener has moved to, until the TV has. */
    private var moved: Long? = null
    private var moving = false

    /** The seek under way is this one's own: the TV need not hear of it. */
    private var ownSeek = false

    /** Stopped on the TV: it is loaded again when somebody presses play. */
    private var parked = false
    private var away = false
    private var busy = false
    private var failures = 0
    private var notAhead: Any? = null
    private var giveUp = CompletableDeferred<Over>()
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val jobs = mutableListOf<Job>()
    private var remote: CastRemote? = null

    fun attach() {
        jobs += scope.launch(Dispatchers.Main) {
            var now: Job? = null
            session.wish.collect { wish ->
                now?.let {
                    it.cancel()
                    it.join()
                }
                now = wish?.let { launch { cast(it) } }
            }
        }
    }

    fun detach() {
        jobs.forEach(Job::cancel)
        jobs.clear()
        session.wish.value = null
        comeBack(plays = false)
        server.close()
    }

    /** Back to the phone at once: something else needs its player. */
    fun comeHome() {
        session.playHere()
        comeBack(plays = deck()?.playWhenReady == true)
    }

    // One stay on one TV.

    private suspend fun cast(wish: CastSession.Wish) {
        val device = wish.device
        if (!hooks.mayLeave) return done(wish)
        session.show(CastState.Connecting(device))
        try {
            var line = reach(device, null)
            if (line == null) {
                session.tell(CastNotice.NotReached(device))
                return
            }
            goAway(device)
            while (true) {
                when (follow(line!!, device)) {
                    Over.LOST -> {
                        session.show(CastState.There(device, waiting = true))
                        hooks.onShownChanged()
                        line = again(device, line.player)
                        if (line == null) {
                            comeBack(plays = false)
                            session.tell(CastNotice.Lost(device))
                            return
                        }
                    }
                    Over.TAKEN -> {
                        remote?.close()
                        remote = null
                        comeBack(plays = false)
                        session.tell(CastNotice.Taken(device))
                        return
                    }
                    Over.NOTHING_PLAYS -> {
                        comeBack(plays = false)
                        session.tell(CastNotice.PlaysNone(device))
                        return
                    }
                }
            }
        } finally {
            comeBack(plays = deck()?.playWhenReady == true)
            done(wish)
        }
    }

    private fun done(wish: CastSession.Wish) {
        if (session.wish.value === wish) session.wish.value = null
        session.show(CastState.Phone)
    }

    /** The TV with its player started, or with [player] still running; null when it is not to be had. */
    private suspend fun reach(device: CastDevice, player: CastRemote.App?): CastRemote? {
        val line = CastLine.open(device.address, device.port) ?: return null
        val remote = CastRemote(scope, line, nowMs)
        var ready = false
        try {
            ready = (if (player == null) remote.launch() else remote.rejoin(player)) && server.open(remote.here, remote.there)
        } finally {
            if (!ready) if (player == null) remote.leave() else remote.close()
        }
        if (ready) this.remote = remote
        return remote.takeIf { ready }
    }

    /** The network dropped out: the TV plays on with what it has, so it is looked for a while before the music comes back. */
    private suspend fun again(device: CastDevice, player: CastRemote.App?): CastRemote? {
        if (player == null) return null
        val until = nowMs() + LOOK_AGAIN_FOR_MS
        while (nowMs() < until) {
            reach(device, player)?.let { return it }
            delay(LOOK_AGAIN_MS)
        }
        return null
    }

    private fun goAway(device: CastDevice) {
        val player = deck() ?: return
        away = true
        on = null
        ahead = null
        numbers = emptyMap()
        moved = null
        moving = false
        parked = false
        failures = 0
        notAhead = null
        clock.active = true
        clock.stand()
        session.show(CastState.There(device, waiting = true))
        hooks.onAway()
        startAnew(player)
        turns.value = turnOf(player)
    }

    /** The player here sounds again, from where the TV was. */
    private fun comeBack(plays: Boolean) {
        remote?.leave()
        remote = null
        if (!away) return
        away = false
        clock.active = false
        on = null
        ahead = null
        turns.value = null
        session.onVolume = null
        session.showVolume(null)
        session.show(CastState.Phone)
        server.close()
        deck()?.let { player ->
            if (!plays) player.pause()
            startAnew(player)
        }
        hooks.onBack()
        hooks.onVolume(cameOrWent = true)
    }

    /**
     * The player goes over to the other way out where it starts its sound anew. A seek does that without a pause to be seen, but not one
     * to the very place it is at. At rest it starts anew anyway, once it plays again.
     */
    private fun startAnew(player: ExoPlayer) {
        if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) return
        val at = player.currentPosition
        seekHere(player, if (at > 0) at - 1 else 1)
    }

    private fun seekHere(player: ExoPlayer, positionMs: Long) {
        ownSeek = true
        try {
            player.seekTo(positionMs)
        } finally {
            ownSeek = false
        }
    }

    /** Until [remote] is no more, or there is nothing it can play. */
    private suspend fun follow(remote: CastRemote, device: CastDevice): Over = coroutineScope {
        giveUp = CompletableDeferred()
        // This phone has another address by now: the TV fetches nothing more from the old one.
        if (on?.let { server.isOurs(it.song.url) } == false) {
            on = null
            ahead = null
        }
        session.onVolume = { level ->
            if (remote.muted.value) remote.setMuted(false)
            remote.setVolume(level)
        }
        launch(Dispatchers.Main) {
            combine(remote.volume, remote.muted) { level, muted -> if (muted && level != null) 0f else level }.collect { level ->
                val before = session.volume.value
                session.showVolume(level)
                hooks.onVolume(cameOrWent = (before == null) != (level == null))
            }
        }
        launch(Dispatchers.Main) { remote.status.collect { hear(it, device) } }
        launch(Dispatchers.Main) {
            for (ask in signal) {
                busy = true
                try {
                    step(remote, device)
                } finally {
                    busy = false
                }
            }
        }
        launch(Dispatchers.Main) {
            var round = 0
            if (on?.loaded == true) remote.look()
            while (true) {
                delay(ROUND_MS)
                // It was to go on by itself and has not.
                if (on?.dueBy?.let { nowMs() > it } == true) on = null
                signal.trySend(Unit)
                // The TV speaks up when something changes; its place in the song is asked after, or the two would drift apart.
                if (++round % 2 == 0 && on?.loaded == true) remote.look()
            }
        }
        signal.trySend(Unit)
        val over = select {
            remote.ended.onAwait { if (it == CastEnd.TAKEN) Over.TAKEN else Over.LOST }
            giveUp.onAwait { it }
        }
        coroutineContext.cancelChildren()
        over
    }

    // What happens here, for the TV.

    private fun turnOf(player: Player): Turn? {
        val item = player.currentMediaItem ?: return null
        return Turn(placeOf(player, player.currentMediaItemIndex) ?: return null, item)
    }

    private fun placeOf(player: Player, index: Int): Any? =
        player.currentTimeline.takeIf { index in 0 until it.windowCount }?.getWindow(index, Timeline.Window())?.uid

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (!away) return
        moved = null
        turns.value = deck()?.let(::turnOf)
        signal.trySend(Unit)
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (!away || ownSeek || reason != Player.DISCONTINUITY_REASON_SEEK || oldPosition.windowUid != newPosition.windowUid) return
        clock.stand()
        moved = newPosition.positionMs
        signal.trySend(Unit)
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (away && events.containsAny(*TOLD)) signal.trySend(Unit)
    }

    private fun wantsSound(player: Player): Boolean =
        player.playWhenReady && player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED && player.playerError == null

    /** Brings the TV to where the player here is: the song, the place, playing or not, and what follows. */
    private suspend fun step(remote: CastRemote, device: CastDevice) {
        val player = deck() ?: return
        val turn = turns.value
        if (turn == null) {
            if (on != null) remote.stop()
            on = null
            return
        }
        on?.let { if (it.turn == null && it.place == turn.place) it.turn = turn }
        var there = on
        if (there == null || there.turn !== turn || there.finished && moved != null) {
            if (parked && !player.playWhenReady && there == null) return
            if (player.playbackState == Player.STATE_ENDED) return
            load(remote, device, player, turn)
            there = on?.takeIf { it.turn === turn && it.loaded } ?: return
        }
        moved?.let { to ->
            moving = true
            moved = null
            val answer = remote.seek(to)
            moving = false
            if (answer is CastRemote.Answer.Done && moved == null) answer.status?.let { place(it) }
        }
        val plays = wantsSound(player)
        if (plays != there.plays && !there.finished) {
            val answer = if (plays) remote.play() else remote.pause()
            if (answer is CastRemote.Answer.Done) there.plays = plays
        }
        if (turns.value === turn) prepareNext(remote, player, turn)
    }

    private suspend fun load(remote: CastRemote, device: CastDevice, player: ExoPlayer, turn: Turn) {
        parked = false
        clock.stand()
        wait(device, true)
        val found = whileOn(turn) { find(turn.item) } ?: return
        if (found !is Ready) {
            if (found == NoWay) return passOver(player, turn, device)
            // Not to be read at the moment. The player here runs into the same, and passes the song over when it is for good.
            delay(READ_AGAIN_MS)
            signal.trySend(Unit)
            return
        }
        moved = null
        val plays = wantsSound(player)
        val there = There(turn, turn.place, found.song, plays, loaded = false)
        on = there
        ahead = null
        notAhead = null
        takenBack.clear()
        server.keep(setOfNotNull(found.song.url, found.song.picture))
        val at = player.currentPosition.takeIf { it > ALMOST_START_MS } ?: 0
        when (whileOn(turn) { remote.load(found.song, at, plays) }) {
            is CastRemote.Answer.Done -> there.loaded = true
            is CastRemote.Answer.Refused -> passOver(player, turn, device)
            CastRemote.Answer.Silent -> if (!remote.ended.isCompleted) passOver(player, turn, device)
            null -> Unit
        }
    }

    /** [work], given up when the player here goes on to something else meanwhile: null then. */
    private suspend fun <T : Any> whileOn(turn: Turn, work: suspend () -> T): T? = coroutineScope {
        val result = async { work() }
        val left = async { turns.first { it !== turn } }
        select<T?> {
            result.onAwait { it }
            left.onAwait { null }
        }.also { coroutineContext.cancelChildren() }
    }

    /** The song after this one, once this one is nearly over: handed to the TV, and taken back when something else follows by now. */
    private suspend fun prepareNext(remote: CastRemote, player: ExoPlayer, turn: Turn) {
        val index = if (player.repeatMode == Player.REPEAT_MODE_ONE || stopsAfterSong()) C.INDEX_UNSET else player.nextMediaItemIndex
        val next = placeOf(player, index)
        ahead?.let {
            if (it.place == next) return
            takenBack += it.song.url
            numbers[it.song.url]?.let { number -> remote.drop(number) }
            ahead = null
        }
        val there = on
        if (next == null || next == notAhead || there?.turn !== turn || !there.loaded || there.finished) return
        val length = player.duration
        if (length == C.TIME_UNSET || length - player.currentPosition > AHEAD_MS) return
        val item = player.getMediaItemAt(index)
        val found = whileOn(turn) { find(item) } ?: return
        if (found !is Ready) {
            // Its own turn will tell.
            notAhead = next
            return
        }
        server.keep(setOfNotNull(there.song.url, there.song.picture, found.song.url, found.song.picture))
        val answer = remote.follow(found.song)
        if (answer is CastRemote.Answer.Done && on === there && !there.finished) ahead = Ahead(next, found.song) else notAhead = next
    }

    private suspend fun find(item: MediaItem): Found = withContext(io) {
        val song = item.toSong()
        val uri = (if (song.isOnline()) Uri.parse(YouTubeUris.watchString(song.videoId)) else item.localConfiguration?.uri) ?: return@withContext NotNow
        val look = server.look(uri) ?: return@withContext NotNow
        val inside = if (song.isOnline()) Inside(null, 0) else inspect(uri)
        val type = CastFormats.typeOf(look.head, inside.codec, inside.rateHz) ?: return@withContext NoWay
        val about = item.mediaMetadata
        val picture = about.artworkUri?.let { if (it.scheme == "https" || it.scheme == "http") it.toString() else server.picture(it) }
        Ready(
            CastSong(
                url = server.song(uri, type),
                contentType = type,
                title = about.title?.toString().orEmpty(),
                artist = about.artist?.toString()?.ifBlank { null },
                album = about.albumTitle?.toString()?.ifBlank { null },
                picture = picture,
                durationMs = null,
            ),
        )
    }

    /** The TV cannot play it: on to the next, but not through the whole queue. */
    private fun passOver(player: ExoPlayer, turn: Turn, device: CastDevice) {
        if (turns.value !== turn) return
        on = null
        if (++failures >= MAX_FAILURES) {
            giveUp.complete(Over.NOTHING_PLAYS)
            return
        }
        session.tell(CastNotice.CannotPlay(turn.item.mediaMetadata.title?.toString().orEmpty(), device))
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
        } else {
            parked = true
            player.pause()
            wait(device, false)
        }
    }

    private fun wait(device: CastDevice, waiting: Boolean) {
        val now = CastState.There(device, waiting)
        if (session.state.value == now) return
        session.show(now)
        hooks.onShownChanged()
    }

    // What the TV says, for the player here.

    private fun place(status: CastStatus) {
        if (status.state == CastStatus.State.PLAYING) clock.run(status.positionMs + (nowMs() - status.at)) else clock.stand()
    }

    private fun hear(status: CastStatus, device: CastDevice) {
        val player = deck() ?: return
        if (status.items.isNotEmpty()) numbers = status.items
        var there = on ?: return
        val next = ahead
        if (next != null && status.url == next.song.url && there.loaded) {
            if (status.state != CastStatus.State.PLAYING && status.state != CastStatus.State.LOADING) return
            there = goOn(next)
        } else if (status.url != there.song.url) {
            if (!there.loaded) return
            if (status.url in takenBack && status.state == CastStatus.State.PLAYING && !there.finished) {
                there.finished = true
                clock.songEnded()
            }
            if (status.url != null && server.isOurs(status.url)) return
            if (status.url != null) {
                if (status.state == CastStatus.State.PLAYING) giveUp.complete(Over.TAKEN)
                return
            }
        }
        if (status.url == there.song.url) there.dueBy = null
        when (status.state) {
            CastStatus.State.PLAYING, CastStatus.State.PAUSED, CastStatus.State.LOADING -> {
                if (moved != null || moving) return
                if (status.state == CastStatus.State.PLAYING) failures = 0
                wait(device, status.state == CastStatus.State.LOADING)
                if (!busy) followTv(player, there, status)
                place(status)
            }
            CastStatus.State.FINISHED -> if (there.loaded && !there.finished) {
                if (next != null) {
                    goOn(next)
                } else {
                    there.finished = true
                    clock.songEnded()
                }
            }
            CastStatus.State.FAILED -> there.turn?.let { passOver(player, it, device) }
            CastStatus.State.STOPPED -> if (there.loaded) {
                on = null
                ahead = null
                parked = true
                clock.stand()
                player.pause()
                wait(device, false)
            }
            CastStatus.State.INTERRUPTED -> Unit
            // The TV has forgotten the song (the line was down for long): once more.
            CastStatus.State.EMPTY -> if (there.loaded && !there.finished && there.dueBy == null && !busy) {
                on = null
                signal.trySend(Unit)
            }
        }
    }

    /** The TV is through with a song and goes on to [next] by itself: so does the player here. */
    private fun goOn(next: Ahead): There {
        val there = There(null, next.place, next.song, plays = true, loaded = true).apply { dueBy = nowMs() + BEGINS_WITHIN_MS }
        on = there
        ahead = null
        clock.songEnded()
        return there
    }

    /** Somebody used the TV's own remote, or another phone. */
    private fun followTv(player: ExoPlayer, there: There, status: CastStatus) {
        if (!there.loaded || there.turn == null || there.turn !== turns.value) return
        if (status.state != CastStatus.State.LOADING) {
            val sounds = status.state == CastStatus.State.PLAYING
            if (sounds != there.plays) {
                there.plays = sounds
                if (wantsSound(player) != sounds && player.playbackState != Player.STATE_ENDED) player.playWhenReady = sounds
            } else if (wantsSound(player) != sounds) {
                // It was told otherwise, and has not heard.
                signal.trySend(Unit)
            }
        }
        val at = status.positionMs + if (status.state == CastStatus.State.PLAYING) nowMs() - status.at else 0
        if (status.state != CastStatus.State.LOADING && player.playbackState == Player.STATE_READY && abs(player.currentPosition - at) > APART_MS) {
            seekHere(player, at)
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (away) signal.trySend(Unit)
    }

    private companion object {
        /** The next song goes to the TV when this much of the one playing is left. */
        const val AHEAD_MS = 45_000L

        const val ROUND_MS = 5_000L
        const val LOOK_AGAIN_FOR_MS = 25_000L
        const val LOOK_AGAIN_MS = 1_500L
        const val READ_AGAIN_MS = 3_000L

        /** A song the TV goes on to by itself is heard of within this, or it is loaded. */
        const val BEGINS_WITHIN_MS = 4_000L

        /** As near the start as this it is the start. */
        const val ALMOST_START_MS = 400L

        /** Further apart than this, somebody has moved within the song on the TV. */
        const val APART_MS = 1_500L

        /** This many songs in a row that the TV cannot play, and it is left. */
        const val MAX_FAILURES = 5

        val TOLD = intArrayOf(
            Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TIMELINE_CHANGED,
            Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
        )
    }
}
