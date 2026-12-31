package com.fahadali.onemusic.party

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import com.fahadali.onemusic.engine.model.QueueTier
import com.fahadali.onemusic.engine.model.Song
import com.fahadali.onemusic.engine.party.PartyLink
import com.fahadali.onemusic.engine.party.PartyMember
import com.fahadali.onemusic.engine.party.PartyNotice
import com.fahadali.onemusic.engine.party.PartyPlayback
import com.fahadali.onemusic.engine.party.PartyQueue
import com.fahadali.onemusic.engine.party.PartyState
import com.fahadali.onemusic.engine.party.PartySync
import com.fahadali.onemusic.engine.party.PartyTrack
import com.fahadali.onemusic.engine.playback.SessionPlayer
import com.fahadali.onemusic.engine.playback.queueEntryId
import com.fahadali.onemusic.engine.playback.toMediaItem
import com.fahadali.onemusic.engine.playback.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.lang.reflect.Proxy
import kotlin.math.roundToLong

/*
 * Phones listening together in simulated time: each a player that takes a while to load, a line that takes a while to cross, and the
 * real PartySync and SessionPlayer in between. The session itself is the server's rules in short (server/session.mjs has them all).
 */

internal fun song(n: Int, seconds: Int = 200, entry: String = "e$n") = Song(
    videoId = "video-id-%02d".format(n), title = "Song $n", artist = "Someone", thumbnailUrl = null,
    durationText = "%d:%02d".format(seconds / 60, seconds % 60), queueTier = QueueTier.CONTEXT, queueEntryId = entry,
)

/** A player as ExoPlayer behaves towards [PartySync]: calls answer at once, sound comes when it is loaded. */
internal class SimPlayer(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val loadMs: Long,
    /** How fast its sound card really runs. */
    private val rate: Double = 1.0,
    /** Whether a change of speed does anything. */
    private val takesSpeed: Boolean = true,
) {
    var listener: Player.Listener? = null
    val items = mutableListOf<MediaItem>()
    var index = 0
    var wanted = false
    var state = Player.STATE_IDLE
    var speed = 1f

    /** What was heard: "start e1 at 0", "stop e1 at 1200", "jump …" while sounding, "next e2". */
    val heard = mutableListOf<String>()
    private var from = 0.0
    private var at = 0L
    private var loading: Job? = null
    private var ending: Job? = null
    private var sounded = false

    private val pace: Double get() = rate * if (takesSpeed) speed.toDouble() else 1.0
    val sounds: Boolean get() = wanted && state == Player.STATE_READY
    val entry: String? get() = items.getOrNull(index)?.queueEntryId
    fun exact(): Double = if (sounds) from + (now() - at) * pace else from
    private fun lengthOf(i: Int): Long = items.getOrNull(i)?.toSong()?.durationText?.split(":")?.let { (m, s) -> (m.toLong() * 60 + s.toLong()) * 1000 } ?: 0

    private fun settle(position: Double = exact()) {
        from = position
        at = now()
    }

    /** After any change: what is heard now, and when this song ends. */
    private fun changed() {
        if (sounds != sounded) {
            sounded = sounds
            heard += (if (sounds) "start " else "stop ") + "$entry at ${from.roundToLong()}"
        }
        ending?.cancel()
        if (!sounds) return
        val left = ((lengthOf(index) - from) / pace).roundToLong().coerceAtLeast(0)
        ending = scope.launch {
            delay(left)
            if (index + 1 < items.size) {
                index++
                settle(0.0)
                heard += "next $entry"
                changed()
                listener?.onMediaItemTransition(items[index], Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            } else {
                settle(lengthOf(index).toDouble())
                become(Player.STATE_ENDED)
            }
        }
    }

    /** The song sounding makes way for another. */
    private fun silence() {
        if (!sounded) return
        heard += "stop $entry at ${exact().roundToLong()}"
        sounded = false
    }

    private fun become(next: Int) {
        if (state == next) return
        settle()
        state = next
        changed()
        listener?.onPlaybackStateChanged(next)
    }

    private fun load(ms: Long) {
        loading?.cancel()
        if (state == Player.STATE_IDLE || items.isEmpty()) return
        become(Player.STATE_BUFFERING)
        loading = scope.launch { delay(ms); become(Player.STATE_READY) }
    }

    fun prepare() { if (state == Player.STATE_IDLE) { state = Player.STATE_BUFFERING; load(loadMs) } }

    fun want(play: Boolean, reason: Int = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
        if (wanted == play) return
        settle()
        wanted = play
        changed()
        listener?.onPlayWhenReadyChanged(play, reason)
    }

    private fun moved(before: MediaItem?, reason: Int) { val item = items.getOrNull(index); if (item !== before) listener?.onMediaItemTransition(item, reason) }

    fun seek(to: Int, position: Long) {
        val before = items.getOrNull(index)
        if (sounds) heard += "jump $entry ${exact().roundToLong()} to $position"
        val same = to == index
        if (!same) silence()
        index = to
        settle(position.toDouble())
        load(if (same) 40 else loadMs)
        Player.PositionInfo(null, to, items.getOrNull(to), null, to, position, position, -1, -1).let { listener?.onPositionDiscontinuity(it, it, Player.DISCONTINUITY_REASON_SEEK) }
        moved(before, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        changed()
    }

    fun set(list: List<MediaItem>, start: Int, position: Long) {
        val before = items.getOrNull(index)
        silence()
        items.clear(); items += list
        index = start
        settle(position.toDouble())
        load(loadMs)
        moved(before, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        changed()
    }

    private fun splice(a: Int, b: Int, list: List<MediaItem>) {
        check(a > index) { "the song playing is touched" }
        repeat(b.coerceAtMost(items.size) - a) { items.removeAt(a) }
        items.addAll(a.coerceAtMost(items.size), list)
        changed()
    }

    @Suppress("UNCHECKED_CAST")
    val player: Player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { self, method, args ->
        val a = args.orEmpty()
        when (method.name) {
            "getCurrentMediaItem" -> items.getOrNull(index)
            "getCurrentMediaItemIndex" -> index
            "getMediaItemCount" -> items.size
            "getMediaItemAt" -> items[a[0] as Int]
            "getCurrentPosition" -> exact().roundToLong()
            "getDuration" -> lengthOf(index)
            "getPlayWhenReady" -> wanted
            "isPlaying" -> sounds
            "getPlaybackState" -> state
            "getPlaybackSuppressionReason", "getRepeatMode" -> 0
            "getPlayerError" -> null
            "getPlaybackParameters" -> PlaybackParameters(speed)
            "setPlaybackParameters" -> { settle(); speed = (a[0] as PlaybackParameters).speed; changed() }
            "play" -> want(true)
            "pause" -> want(false)
            "prepare" -> prepare()
            "stop" -> { loading?.cancel(); become(Player.STATE_IDLE) }
            "seekTo" -> if (a.size == 1) seek(index, a[0] as Long) else seek(a[0] as Int, a[1] as Long)
            "seekToNextMediaItem" -> if (index + 1 < items.size) seek(index + 1, 0) else Unit
            "setMediaItems" -> set(a[0] as List<MediaItem>, a.getOrNull(1) as? Int ?: 0, a.getOrNull(2) as? Long ?: 0)
            "addMediaItems" -> if (a.size == 1) splice(items.size, items.size, a[0] as List<MediaItem>) else splice(a[0] as Int, a[0] as Int, a[1] as List<MediaItem>)
            "removeMediaItem" -> splice(a[0] as Int, a[0] as Int + 1, emptyList())
            "removeMediaItems" -> splice(a[0] as Int, a[1] as Int, emptyList())
            "replaceMediaItems" -> splice(a[0] as Int, a[1] as Int, a[2] as List<MediaItem>)
            "equals" -> self === a[0]
            "hashCode" -> System.identityHashCode(self)
            "toString" -> "SimPlayer"
            "addListener", "removeListener" -> null
            else -> error("the player was asked to ${method.name}")
        }.let { if (method.returnType == Void.TYPE) null else it }
    } as Player
}

internal class SimServer(private val scope: CoroutineScope, private val now: () -> Long) {
    val phones = mutableListOf<Phone>()
    var playback = PartyPlayback()
    var queue = PartyQueue()
    var locked = false
    private val ready = mutableSetOf<Phone>()
    val told = mutableListOf<String>()

    /** Nothing gets through any more, and nobody notices. */
    var deaf = false

    fun clock() = now() + 7_000_000

    private fun members() = phones.map { PartyMember(it.name, it.name, host = it === phones.first(), connected = true, away = it.away) }

    fun tell() {
        val (p, q, m, l) = listOf(playback, queue, members(), locked)
        for (phone in phones.toList()) scope.launch {
            delay(phone.latencyMs)
            if (!deaf && !phone.heardNothing && phone in phones) phone.said.value = PartyState(
                code = "ABC234", you = phone.name, startedHere = phone === phones.first(), connected = true,
                playback = p as PartyPlayback, queue = q as PartyQueue, locked = l as Boolean,
                members = @Suppress("UNCHECKED_CAST") (m as List<PartyMember>),
            )
        }
    }

    fun enter(phone: Phone) { phones += phone; tell() }

    fun hear(phone: Phone, m: JsonObject) {
        if (deaf) return
        scope.launch { delay(phone.latencyMs); phone.heardAt = now() }
        fun num(k: String) = m[k]?.jsonPrimitive?.long ?: 0
        val t = m.getValue("t").jsonPrimitive.content
        if (t != "ready") told += "${phone.name} $t"
        val may = !locked || phone === phones.first()
        when (t) {
            "ready" -> if (playback.starting && num("seq").toInt() == playback.seq) { 
                ready += phone
                maybeStart()
                // Who is ready does not wait long for the others.
                val seq = playback.seq
                scope.launch { delay(1_500); if (playback.starting && playback.seq == seq) start() }
            }
            "away" -> { phone.away = m.getValue("on").jsonPrimitive.boolean; tell(); maybeStart() }
            "leave" -> { phones -= phone; tell() }
            "track" -> if (may) {
                m["queue"]?.let { queue = PartyQueue(queue.seq + 1, Json.decodeFromJsonElement(it)) }
                val going = m["now"]?.jsonPrimitive?.boolean == true && phones.size == 1
                set(phone, Json.decodeFromJsonElement(m.getValue("track")), num("pos"), m.getValue("playing").jsonPrimitive.boolean)
                if (going) playback = playback.copy(starting = false, at = num("at"))
                tell()
            }
            "advance" -> if (playback.track?.entry == m.getValue("from").jsonPrimitive.content) {
                val at = queue.items.indexOfFirst { it.entry == m.getValue("entry").jsonPrimitive.content }
                if (at >= 0) {
                    playback = playback.copy(seq = playback.seq + 1, track = queue.items[at], starting = false, pos = num("pos"), at = num("at"))
                    queue = PartyQueue(queue.seq + 1, queue.items.drop(at + 1))
                    tell()
                }
            }
            "play", "pause", "seek" -> if (may) { set(phone, playback.track, num("pos"), if (t == "seek") playback.playing else t == "play"); tell() }
            "queue" -> if (may) { queue = PartyQueue(queue.seq + 1, Json.decodeFromJsonElement(m.getValue("items"))); tell() }
        }
    }

    private fun set(by: Phone, track: PartyTrack?, pos: Long, playing: Boolean) {
        ready.clear()
        playback = PartyPlayback(playback.seq + 1, track, playing, starting = playing, pos = pos, at = clock(), by = by.name)
    }

    private fun maybeStart() {
        if (playback.starting && phones.filterNot { it.away }.all { it in ready }) start()
    }

    private fun start() {
        ready.clear()
        playback = playback.copy(seq = playback.seq + 1, starting = false, at = clock() + if (phones.size > 1) 250 else 0)
        tell()
    }
}

/** One phone: what its listener does goes through the session player, as in the app. */
internal class Phone(
    val name: String,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val server: SimServer,
    val latencyMs: Long = 60,
    loadMs: Long = 400,
    rate: Double = 1.0,
    takesSpeed: Boolean = true,
    /** How wrong it reads the server's clock. */
    private val clockErrorMs: Long = 0,
) {
    val sim = SimPlayer(scope, now, loadMs, rate, takesSpeed)
    var away = false
    var heardAt = 0L

    /** Its line is down: what the session says does not reach it. */
    var heardNothing = false
    val hooks = mutableListOf<String>()

    /** What the session has said to this phone so far. */
    val said = MutableStateFlow(PartyState())
    val returns = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val notices = mutableListOf<PartyNotice>()
    val letGo = mutableListOf<String>()

    val link: PartyLink = object : PartyLink {
        override val state = said
        override val returns = this@Phone.returns
        override fun tell(notice: PartyNotice) { notices += notice }
        override fun send(message: JsonObjectBuilder.() -> Unit): Boolean {
            if (!state.value.connected) return false
            val told = buildJsonObject(message)
            scope.launch { delay(latencyMs); server.hear(this@Phone, told) }
            return true
        }
        override fun heardAt() = this@Phone.heardAt
        override fun serverNow() = server.clock() + clockErrorMs
        override fun leave() {
            send { put("t", kotlinx.serialization.json.JsonPrimitive("leave")) }
            state.value = PartyState()
        }
    }

    val sync = PartySync(scope, link, { sim.player }, now, object : PartySync.Hooks {
        override fun beforeEnter() { hooks += "save" }
        override fun onEnter() { hooks += "enter" }
        override fun onLeave(ownQueue: Boolean) { hooks += if (ownQueue) "own queue back" else "keep" }
        override fun onTaken() { hooks += "taken" }
        override fun onCleared() { hooks += "cleared" }
        override fun onLetGo(rows: List<MediaItem>) { letGo += rows.map { it.queueEntryId.orEmpty() } }
        override fun onShownChanged() = Unit
    })
    val session = SessionPlayer(sim.player, party = sync, onUserIntent = sync::onLocalIntent)

    init {
        sim.listener = sync
        sync.attach()
    }

    fun has(vararg songs: Song, playing: Boolean = false) { sim.set(songs.map { it.toMediaItem() }, 0, 0); sim.prepare(); if (playing) sim.want(true) }
    fun picks(vararg songs: Song) { session.setMediaItems(songs.map { it.toMediaItem() }, 0, 0); session.prepare(); session.play() }
    val rows: String get() = sim.items.drop(sim.index).joinToString(" ") { it.queueEntryId.orEmpty() }
}
