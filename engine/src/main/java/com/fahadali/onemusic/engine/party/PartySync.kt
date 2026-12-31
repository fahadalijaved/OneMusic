package com.fahadali.onemusic.engine.party

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.playback.PartyGate
import com.fahadali.onemusic.engine.playback.fromAutoplay
import com.fahadali.onemusic.engine.playback.isOnline
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Keeps this phone's player and the [session] in step, in the playback service, so it goes on with the screen off.
 *
 * The two directions come through different doors, so neither is ever mistaken for the other. What the listener does comes through the
 * session player, which says so here ([onLocalIntent]); a moment later the player is compared with the session and the difference is
 * told to it ([publish]). What the session says goes straight to the deck underneath ([follow]), marked as this class's own doing.
 *
 * - **Starting.** A song that is picked, moved in or resumed starts on every phone at one instant: each loads it, says so, and is
 *   given the moment ([PartyPlayback.starting]). Meanwhile controllers see a player that loads, not one that is paused ([holdsPlay]).
 * - **Going on.** At the end of a song every phone moves on by itself, without a gap; the first to do so tells the session.
 * - **Staying in time.** Small differences are played away, never heard as a jump ([Drift]).
 * - **Standing aside.** A phone that goes quiet for a reason of its own (a call, headphones pulled out, a sleep timer, a pause while
 *   only the host controls, a song that is only on this phone) stays quiet until its listener comes back; the others play on.
 *
 * Main thread, where the player lives.
 */
class PartySync(
    private val scope: CoroutineScope,
    private val session: PartyLink,
    private val player: () -> Player?,
    private val elapsed: () -> Long,
    private val hooks: Hooks,
) : PartyGate, Player.Listener {

    /** What the service does around a session. */
    interface Hooks {
        /** Before the first change: the listener's own queue is saved. */
        fun beforeEnter()

        /** The phone is in: repeat, speed and skipping silence are put aside. */
        fun onEnter()

        /** After the last: their settings are back, and with [ownQueue] the queue they had before, without playing it. */
        fun onLeave(ownQueue: Boolean)

        /** The session's songs took the place of this phone's queue: a list it was fed from has no part in it any more. */
        fun onTaken()

        /** These rows were taken out or moved, or are only on this phone: a list this phone feeds goes on without them. */
        fun onLetGo(rows: List<MediaItem>)

        /** Somebody took everything that was still to come out of the queue. */
        fun onCleared()

        /** What controllers see changed although the deck did not. */
        fun onShownChanged()
    }

    private var active = false
    private val drift = Drift(elapsed)
    private var jobs = emptyList<Job>()
    private var publishing: Job? = null
    private var starting: Job? = null
    private var fallback: Job? = null
    private var ticking: Job? = null

    /** More than 0 while this class itself moves the deck. */
    private var own = 0

    /** When the listener last did something. */
    private var intentAt = Long.MIN_VALUE / 2
    private var refusedAt = Long.MIN_VALUE / 2

    /** Play was asked for; the session is about to start it. */
    private var wantsPlay = false

    /**
     * The listener pressed pause: [pausing] until the session is told, then [pausedOn] is the state of it that was so ended. Whenever
     * else the deck is quiet while the session plays, that is this class's doing (it loads, it waits for the start) and no wish of theirs.
     */
    private var pausing = false
    private var pausedOn = -1

    /** The listener went to another place in the song, which the session is still to be told. */
    private var sought = false

    /** What was told to the session and has not come back yet: until then, or [waitUntil], it still describes the time before. */
    private var waitUntil = 0L
    private var waitSince = 0L
    private var waitPlayback = -1
    private var waitQueue = -1

    /** Whether the session plays once it has answered. */
    private var toldPlaying = false

    /** The version of the queue the deck's rows were made from. */
    private var queueHere = -1
    private var readyFor = -1

    /**
     * The state of the session this phone has gone its own way from, because the server could not be told: it is told as soon as it
     * answers, unless the others have moved on by then. -1: none.
     */
    private var goneFrom = -1
    private var connected = false

    /** The first of the rows here that the session's queue has no room for: they stay, and follow as it plays. */
    private var tail: String? = null

    /** Rows that are only on this phone, taken out because the queue is everybody's, each with the row it stood behind. */
    private val setAside = mutableListOf<Pair<String, MediaItem>>()

    /** This phone stands aside, with this song in the deck. */
    private var away = false
    private var asideWith: String? = null

    /** The session's song that this phone cannot play. */
    private var blocked: String? = null
    private var failed: String? = null

    /** Leaving gives back the queue that was here before: this phone joined somebody else's session. */
    private var ownQueueBack = false
    private var shown = false

    fun attach() {
        jobs = listOf(
            scope.launch { session.returns.collect { comeBack() } },
            scope.launch { session.state.collect { onState(it) } },
        )
    }

    /** The service ends, and the session's place with it. */
    fun detach() {
        if (session.state.value.inParty) session.leave()
        if (active) leave()
        jobs.forEach(Job::cancel)
        cancelAll()
    }

    // PartyGate: what the session player asks.

    override val inParty: Boolean get() = active
    override val controlsLocked: Boolean get() = active && session.state.value.controlsLocked
    override val addsAutoplay: Boolean get() = !active || session.state.value.isHost

    override val holdsPlay: Boolean get() {
        if (!active || away || blocked != null) return false
        if (wantsPlay) return true
        val p = session.state.value.playback
        if (!p.playing || paused(p)) return false
        // The others play already, and this phone still loads the song or finds its place in it.
        return p.starting || p.seq != goneFrom && player()?.let { !it.playWhenReady && it.playerError == null && it.mediaItemCount > 0 } == true
    }

    private fun paused(p: PartyPlayback) = pausing || pausedOn == p.seq

    override fun onLocalIntent() {
        if (!active || controlsLocked) return
        intentAt = elapsed()
        publishSoon()
    }

    override fun onQueueChanged() {
        if (!active || own > 0 || publishing != null) return
        scope.launch {
            yield()
            val s = session.state.value
            val deck = player() ?: return@launch
            if (publishing == null && follows(s, deck)) tellQueue(s, deck)
        }
    }

    private fun publishSoon() {
        publishing?.cancel()
        publishing = scope.launch {
            // One tap is several calls (the queue, its start, play): all of them are told as one.
            delay(GATHER_MS)
            publishing = null
            publish()
        }
    }

    override fun shouldDeferPlay(): Boolean {
        if (!active || !session.state.value.connected) return false
        val deck = player() ?: return false
        if (away) {
            if (stillAside(deck)) {
                comeBack()
                if (session.state.value.playback.playing) return true
                // The others are paused: play is for everybody.
                publishSoon()
                return playSoon()
            }
            // A song that is only on this phone is theirs alone; any other they picked is for everybody.
            if (deck.currentMediaItem?.toSong()?.isOnline() != true) return false
        }
        if (deck.playWhenReady) return false
        val p = session.state.value.playback
        // It plays already, and this phone is on its way into it.
        if (p.playing && !p.starting && !paused(p) && p.seq != goneFrom && blocked == null && deck.currentMediaItem?.let(::entryOf) == p.track?.entry) return true
        return playSoon()
    }

    private fun playSoon(): Boolean {
        pausing = false
        pausedOn = -1
        wantsPlay = true
        startAnyway()
        tellShown()
        return true
    }

    override fun onLockedTransport(playing: Boolean): Boolean {
        if (!playing) wantsPlay = false
        pausing = active && !playing
        if (playing) pausedOn = -1
        if (!controlsLocked) return false
        if (playing) comeBack() else standAside()
        return true
    }

    override fun onStopped() {
        if (active) standAside()
    }

    override fun onRefused() {
        if (elapsed() - refusedAt < REFUSED_AGAIN_MS) return
        refusedAt = elapsed()
        session.tell(PartyNotice.OnlyHost(session.state.value.members.firstOrNull { it.host }?.name.orEmpty()))
    }

    /** Back into the session after standing aside: to its song, where it is by now. */
    fun comeBack() {
        if (!active) return
        publishing?.cancel()
        publishing = null
        waitUntil = 0
        pausing = false
        pausedOn = -1
        sought = false
        blocked = null
        setAway(false)
        follow()
        tellShown()
    }

    private fun standAside() {
        wantsPlay = false
        pausing = false
        pausedOn = -1
        setAway(true)
        mine { player()?.pause() }
        tellShown()
    }

    private fun setAway(on: Boolean) {
        if (away == on) return
        away = on
        asideWith = if (on) player()?.currentMediaItem?.let(::entryOf) else null
        session.send { put("t", "away"); put("on", on) }
    }

    // The deck, as it changes.

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!active || own > 0) return
        if (playWhenReady) {
            if (away && player()?.let(::stillAside) == true) later { comeBack() }
            return
        }
        // Not the listener's pause, which the session is told: this phone alone goes quiet.
        if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && !justActed()) standAside()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (active && own == 0 && reason == Player.DISCONTINUITY_REASON_SEEK) sought = true
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (!active || own > 0 || mediaItem == null) return
        val s = session.state.value
        val before = s.playback.track?.entry
        val entry = entryOf(mediaItem)
        if (entry == before) return
        if (away) {
            // A session started over a song that is only here begins with the first one everybody can play.
            if (before == null && mediaItem.toSong().isOnline()) onLocalIntent()
            return
        }
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            val told = before != null && session.serverNow().let { now ->
                session.send {
                    put("t", "advance")
                    put("from", before)
                    put("entry", entry)
                    put("pos", player()?.currentPosition ?: 0)
                    now?.let { put("at", it) }
                }
            }
            if (told) await(s, playback = true, playing = true) else goneFrom = s.playback.seq
            return
        }
        if (justActed() || publishing != null) return
        // The song would not play here and the player went on without it. The host's choice counts for all; anyone else sits it out.
        if (before != null && before == failed && !s.isHost) {
            blocked = before
            later { mine { player()?.pause() } }
        } else {
            onLocalIntent()
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        if (active) failed = player()?.currentMediaItem?.let(::entryOf)
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (active && own == 0 && playbackState == Player.STATE_READY) later { follow() }
    }

    /** After the player has told everyone what it is telling now: what is done to it then is answered at once, as this class's own. */
    private fun later(block: () -> Unit) {
        scope.launch {
            yield()
            if (active) block()
        }
    }

    private fun justActed() = elapsed() - intentAt < JUST_MS

    // From the session.

    private fun onState(s: PartyState) {
        if (s.inParty && !active) enter(s)
        if (!s.inParty && active) leave()
        if (!active) return
        // One's own session leaves its music here when it is over.
        ownQueueBack = !s.startedHere
        if (s.playback.track?.entry != blocked) blocked = null
        // They paused while the server could not be told, and the others have gone on since: it stays quiet here, and only here.
        val quiet = s.connected && goneFrom >= 0 && s.playback.seq != goneFrom && s.playback.playing && (pausing || pausedOn == goneFrom)
        if (s.playback.seq != goneFrom) goneFrom = -1
        val back = s.connected && !connected
        connected = s.connected
        // What it was told while the line was down did not reach it.
        if (back && s.me?.away != away) session.send { put("t", "away"); put("on", away) }
        if (quiet && !away) standAside()
        if (back && goneFrom >= 0) {
            goneFrom = -1
            publish(goesOn = true)
        }
        if (!s.connected && holdsPlay && fallback?.isActive != true) {
            wantsPlay = true
            startAnyway()
        }
        follow()
        tellShown()
    }

    private fun enter(s: PartyState) {
        hooks.beforeEnter()
        active = true
        mine { hooks.onEnter() }
        away = false
        tail = null
        setAside.clear()
        queueHere = -1
        readyFor = -1
        pausing = false
        pausedOn = -1
        sought = false
        ticking = scope.launch {
            while (true) {
                delay(TICK_MS)
                follow()
            }
        }
        // The music that is on here is what a new session begins with; one that has its own by now goes on with that.
        if (s.startedHere && s.playback.track == null) publish(goesOn = true)
    }

    private fun leave() {
        // A session that never played anything here has nothing to give back.
        val ownQueue = ownQueueBack && queueHere >= 0
        val playing = player()?.playWhenReady == true || holdsPlay
        cancelAll()
        active = false
        away = false
        tail = null
        wantsPlay = false
        blocked = null
        goneFrom = -1
        connected = false
        waitUntil = 0
        mine {
            if (ownQueue) player()?.pause()
            if (!ownQueue) putBack()
            setAside.clear()
            hooks.onLeave(ownQueue)
            if (!ownQueue && playing) player()?.play()
        }
        tellShown()
    }

    private fun cancelAll() {
        publishing?.cancel()
        publishing = null
        starting?.cancel()
        fallback?.cancel()
        ticking?.cancel()
    }

    /** The rows that were only on this phone are in its queue again, where they stood, unless another queue has taken its place. */
    private fun putBack() {
        val deck = player() ?: return
        var last = deck.currentMediaItemIndex
        // The first of them was taken out last, and one may stand behind another.
        for ((before, item) in setAside.asReversed()) {
            val behind = (0 until deck.mediaItemCount).firstOrNull { entryOf(deck.getMediaItemAt(it)) == before } ?: continue
            last = maxOf(behind, last) + 1
            deck.addMediaItems(last, listOf(item.toSong().toMediaItem()))
        }
    }

    private fun follow() {
        bringAlong()
        tellShown()
    }

    /** Brings the deck to where the session is, or leaves it be when it is there. */
    private fun bringAlong() {
        if (!active || away || own > 0) return
        val s = session.state.value
        if (!s.connected || publishing != null || waits(s) || s.playback.seq == goneFrom) return
        val p = s.playback
        val track = p.track ?: return
        val deck = player() ?: return
        // A chime holds the sound for a moment: the position stands still until it is given back.
        if (deck.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) return
        if (blocked == track.entry) return
        mine {
            if (deck.currentMediaItem?.let(::entryOf) != track.entry) {
                if (runsOutInto(deck, track, p)) return
                load(deck, s, track)
            } else {
                syncQueue(deck, s)
            }
            if (tail != null && s.queue.items.size < REFILL_ROWS && !s.controlsLocked) tellQueue(s, deck)
            transport(deck, p)
        }
    }

    /** This phone plays the session's song, and may change what follows. */
    private fun follows(s: PartyState, deck: Player) =
        active && !away && s.connected && !s.controlsLocked && deck.currentMediaItem?.let(::entryOf) == s.playback.track?.entry

    /** Another phone was a moment earlier at the end of this song: it is let to its end here, and goes on by itself. */
    private fun runsOutInto(deck: Player, track: PartyTrack, p: PartyPlayback): Boolean {
        val next = deck.currentMediaItemIndex + 1
        if (!p.playing || p.starting || !deck.isPlaying || next >= deck.mediaItemCount) return false
        return entryOf(deck.getMediaItemAt(next)) == track.entry && deck.duration > 0 && deck.duration - deck.currentPosition < TAIL_MS
    }

    private fun load(deck: Player, s: PartyState, track: PartyTrack) {
        drift.restart()
        readyFor = -1
        val current = deck.currentMediaItemIndex
        val waiting = (current + 1 until deck.mediaItemCount).firstOrNull { entryOf(deck.getMediaItemAt(it)) == track.entry }
        val at = (session.positionMs() ?: s.playback.pos).coerceAtMost(track.ms.takeIf { it > 0 } ?: Long.MAX_VALUE)
        sought = false
        // Not a sound before its time.
        deck.pause()
        if (waiting != null && queueHere >= 0) {
            deck.seekTo(waiting, at)
            syncQueue(deck, s)
        } else {
            tail = null
            hooks.onTaken()
            val rows = (listOf(track) + s.queue.items).map { it.toSong().toMediaItem() }
            if (deck.mediaItemCount == 0 || queueHere < 0) {
                deck.setMediaItems(rows, 0, at)
            } else {
                // What was played stays behind it, for Previous.
                deck.replaceMediaItems(current + 1, deck.mediaItemCount, rows)
                deck.seekTo(current + 1, at)
            }
            queueHere = s.queue.seq
        }
        deck.prepare()
    }

    /** The rows after the current one, as the session has them. Those that are right already are not touched. */
    private fun syncQueue(deck: Player, s: PartyState) {
        if (queueHere == s.queue.seq) return
        queueHere = s.queue.seq
        val from = deck.currentMediaItemIndex + 1
        val all = (from until deck.mediaItemCount).map(deck::getMediaItemAt)
        val waiting = tail?.let { first -> all.indexOfFirst { entryOf(it) == first } } ?: -1
        val here = if (waiting < 0) all else all.take(waiting)
        val wanted = s.queue.items
        if (here.isNotEmpty() && wanted.isEmpty()) hooks.onCleared()
        var same = 0
        while (same < here.size && same < wanted.size && signature(here[same]) == wanted[same].entry to wanted[same].auto) same++
        if (same == here.size && same == wanted.size) return
        // From the first difference on the rows are the session's: a list they came from goes on behind them.
        hooks.onLetGo(here.drop(same))
        val known = here.associateBy(::signature)
        val rest = wanted.drop(same).map { known[it.entry to it.auto] ?: it.toSong().toMediaItem() }
        when {
            rest.isEmpty() -> deck.removeMediaItems(from + same, from + here.size)
            same == here.size -> deck.addMediaItems(from + same, rest)
            else -> deck.replaceMediaItems(from + same, from + here.size, rest)
        }
    }

    private fun transport(deck: Player, p: PartyPlayback) {
        if (deck.playbackState == Player.STATE_IDLE && deck.playerError == null) deck.prepare()
        val ready = deck.playbackState == Player.STATE_READY
        when {
            !p.playing -> {
                stopWaiting()
                deck.pause()
                speed(deck, 1f)
                if (abs(deck.currentPosition - p.pos) > PAUSED_NEAR_MS) deck.seekTo(p.pos)
            }
            p.starting -> {
                deck.pause()
                speed(deck, 1f)
                if (abs(deck.currentPosition - p.pos) > START_NEAR_MS) deck.seekTo(p.pos)
                if (deck.playbackState == Player.STATE_READY && readyFor != p.seq && session.send { put("t", "ready"); put("seq", p.seq) }) readyFor = p.seq
            }
            else -> {
                val wait = session.untilStartMs()
                val want = session.positionMs() ?: return
                if (wait > 0) {
                    deck.pause()
                    followIn(wait)
                } else if (!deck.playWhenReady) {
                    if (ready) comeIn(deck, want)
                } else if (ready) {
                    stopWaiting()
                    keepTime(deck, want)
                }
            }
        }
    }

    /** Into a song under way: a little ahead of it, loaded and quiet, until it gets there. */
    private fun comeIn(deck: Player, want: Long) {
        val ahead = deck.currentPosition - want
        val length = deck.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        when {
            // Nobody was there to hear its end: it runs out here, and the next one starts for all.
            want >= length -> {
                stopWaiting()
                deck.seekTo(length - 1)
                deck.play()
            }
            abs(ahead) <= START_NEAR_MS -> {
                stopWaiting()
                drift.restart()
                deck.play()
            }
            ahead in 0..COME_IN_MS -> followIn(ahead)
            else -> {
                starting?.cancel()
                starting = null
                deck.seekTo((want + COME_IN_MS).coerceAtMost(length))
            }
        }
    }

    private fun followIn(ms: Long) {
        if (starting?.isActive == true) return
        starting = scope.launch {
            delay(ms)
            starting = null
            follow()
        }
    }

    private fun stopWaiting() {
        wantsPlay = false
        fallback?.cancel()
        starting?.cancel()
        starting = null
    }

    private fun keepTime(deck: Player, want: Long) {
        // Near its end a song is let run out: the next one starts everybody afresh.
        if (deck.duration > 0 && deck.duration - deck.currentPosition < TAIL_MS) return speed(deck, 1f)
        when (val step = drift.step(deck.currentPosition - want)) {
            null -> Unit
            is Drift.Step.Speed -> speed(deck, step.speed)
            Drift.Step.Jump -> {
                speed(deck, 1f)
                deck.seekTo(want + JUMP_COST_MS)
            }
        }
    }

    private fun speed(deck: Player, speed: Float) {
        if (abs(deck.playbackParameters.speed - speed) > 0.004f || speed == 1f && deck.playbackParameters.speed != 1f) {
            deck.playbackParameters = PlaybackParameters(speed)
        }
    }

    // To the session.

    /** Tells the session what the listener changed here. [goesOn]: they did not just do so, and what sounds is not to stop for it. */
    private fun publish(goesOn: Boolean = false) {
        val s = session.state.value
        if (!active || s.controlsLocked) return
        if (!s.connected) {
            goneFrom = s.playback.seq
            return
        }
        val deck = player() ?: return
        val item = deck.currentMediaItem ?: return
        val song = item.toSong()
        if (!song.isOnline()) {
            // Only on this phone: nobody else could play it.
            wantsPlay = false
            if (!away) {
                setAway(true)
                if (s.members.size > 1) session.tell(PartyNotice.OnlyHere)
            }
            tellShown()
            return
        }
        val p = s.playback
        val sounds = goesOn && deck.isPlaying
        val entry = entryOf(item)
        // Standing aside, the queue here is only theirs until they pick something to play.
        if (away && (entry == asideWith || !wantsPlay && !deck.playWhenReady)) return
        // What was told a moment ago counts, not what it was before.
        val plays = if (waits(s) && waitPlayback >= 0) toldPlaying else p.playing
        if (pausing) pausedOn = p.seq
        pausing = false
        val wants = pausedOn != p.seq && (wantsPlay || deck.playWhenReady || p.playing)
        val moved = sought
        sought = false
        val position = deck.currentPosition.coerceAtLeast(0)
        if (p.track?.entry != entry) {
            setAway(false)
            val told = session.send {
                put("t", "track")
                put("track", Json.encodeToJsonElement(PartyTrack.serializer(), song.toPartyTrack(entry, deck.duration)))
                put("pos", position)
                put("playing", wants)
                put("queue", Json.encodeToJsonElement(ROWS, upcoming(deck)))
                if (sounds) {
                    put("now", true)
                    session.serverNow()?.let { put("at", it) }
                }
            }
            if (!told) return
            await(s, playback = true, playing = wants)
            if (wants && !sounds) hold(deck)
            return
        }
        if (away) return
        tellQueue(s, deck)
        val where = session.positionMs() ?: p.pos
        when {
            plays != wants -> if (session.send { put("t", if (wants) "play" else "pause"); put("pos", position) }) {
                await(s, playback = true, playing = wants)
                if (wants) hold(deck)
            }
            moved && abs(position - where) > SEEK_MS -> if (session.send { put("t", "seek"); put("entry", entry); put("pos", position) }) {
                await(s, playback = true, playing = wants)
                if (wants) hold(deck)
            }
        }
    }

    /** The rows that follow, as many as the session takes; the rest wait here ([tail]). */
    private fun upcoming(deck: Player): List<PartyTrack> {
        // What only this phone has cannot wait in a queue that is everybody's.
        mine {
            for (index in deck.mediaItemCount - 1 downTo deck.currentMediaItemIndex + 1) {
                val item = deck.getMediaItemAt(index)
                if (item.toSong().isOnline()) continue
                setAside += entryOf(deck.getMediaItemAt(index - 1)) to item
                hooks.onLetGo(listOf(item))
                deck.removeMediaItem(index)
            }
        }
        val rows = (deck.currentMediaItemIndex + 1 until deck.mediaItemCount).map(deck::getMediaItemAt)
        tail = rows.getOrNull(MOST_ROWS)?.let(::entryOf)
        return rows.take(MOST_ROWS).map { it.toSong().toPartyTrack(entryOf(it)) }
    }

    /** Tells the session what follows, where that is not what it has. */
    private fun tellQueue(s: PartyState, deck: Player) {
        if (waitQueue >= 0 && waits(s)) return
        val rows = upcoming(deck)
        if (rows.map { it.entry to it.auto } == s.queue.items.map { it.entry to it.auto }) return
        if (session.send { put("t", "queue"); put("base", queueHere); put("items", Json.encodeToJsonElement(ROWS, rows)) }) await(s, queue = true)
    }

    /** Quiet until the start everyone gets; controllers go on seeing a player that is about to play. */
    private fun hold(deck: Player) {
        wantsPlay = true
        mine { deck.pause() }
        startAnyway()
        tellShown()
    }

    /** Plays by itself if the start does not come, until the session is heard again. */
    private fun startAnyway() {
        fallback?.cancel()
        val asked = session.state.value.playback.seq
        fallback = scope.launch {
            delay(ANSWER_MS)
            // Somebody's phone may take longer to load the song; the server does not wait for it for ever.
            if (session.state.value.playback.starting) delay(2 * ANSWER_MS)
            if (!wantsPlay) return@launch
            // It was answered, and only this phone still loads: it comes in where the others are by then.
            val s = session.state.value
            if (s.connected && s.playback.seq > asked && !s.playback.starting) return@launch
            // Nothing answers. A play button that does nothing would be worse than being out of step.
            wantsPlay = false
            goneFrom = s.playback.seq
            mine { player()?.play() }
            tellShown()
        }
    }

    private fun await(s: PartyState, playback: Boolean = false, queue: Boolean = false, playing: Boolean = false) {
        // Each thing told is answered by a state of its own: with one still to come, this one's is the state after that.
        val last = if (waits(s) && waitPlayback >= 0) waitPlayback + 1 else s.playback.seq
        if (playback) toldPlaying = playing
        waitSince = elapsed()
        waitUntil = waitSince + ANSWER_MS
        if (playback) waitPlayback = last
        if (queue) waitQueue = s.queue.seq
    }

    /** Whether the session has not yet answered what this phone told it. */
    private fun waits(s: PartyState): Boolean {
        if (elapsed() >= waitUntil) {
            // Not a word since then: the line is dead, though nobody has noticed yet. What was done here stands until it is back.
            if (waitPlayback >= s.playback.seq && session.heardAt() < waitSince) goneFrom = s.playback.seq
            waitPlayback = -1
            waitQueue = -1
            return false
        }
        if (s.playback.seq > waitPlayback) waitPlayback = -1
        if (s.queue.seq > waitQueue) waitQueue = -1
        return waitPlayback >= 0 || waitQueue >= 0
    }

    // Small things.

    private inline fun mine(block: () -> Unit) {
        own++
        try {
            block()
        } finally {
            own--
        }
    }

    private fun tellShown() {
        val now = holdsPlay
        if (now == shown) return
        shown = now
        hooks.onShownChanged()
    }

    /** Nothing was picked here since this phone stood aside: play means back to the session. */
    private fun stillAside(deck: Player): Boolean {
        val item = deck.currentMediaItem ?: return true
        val entry = entryOf(item)
        return item.toSong().isOnline() && (entry == asideWith || entry == session.state.value.playback.track?.entry)
    }

    private fun signature(item: MediaItem) = entryOf(item) to item.fromAutoplay

    private companion object {
        val ROWS = ListSerializer(PartyTrack.serializer())

        const val TICK_MS = 500L
        const val GATHER_MS = 80L
        const val JUST_MS = 400L

        /** One word about the host's session is enough for a row of taps. */
        const val REFUSED_AGAIN_MS = 4_000L

        /** How long the session's answer is waited for before this phone goes by itself. */
        const val ANSWER_MS = 3_000L
        const val MOST_ROWS = 50

        /** With fewer than this in the session's queue, more of what waits here follows. */
        const val REFILL_ROWS = 35
        const val PAUSED_NEAR_MS = 300L
        const val START_NEAR_MS = 15L

        /** How far ahead a song under way is loaded before this phone comes in. */
        const val COME_IN_MS = 400L

        /** Nearer than this to where the session is, a position is not a seek. */
        const val SEEK_MS = 800L

        /** The last stretch of a song, in which the next one is not hurried. */
        const val TAIL_MS = 1_500L

        /** What a jump inside the loaded part takes, about. */
        const val JUMP_COST_MS = 60L

        /** The queue row's name on every phone; a row without one goes by its song. */
        fun entryOf(item: MediaItem): String = item.queueEntryId ?: "song:${item.mediaId}"
    }
}
