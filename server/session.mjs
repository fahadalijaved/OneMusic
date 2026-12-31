// One listening session: who is in it, what plays, and from which instant. No sockets here, only the rules, so all of it can be tested.
import { randomBytes, randomInt, timingSafeEqual } from 'node:crypto'

export const LIMITS = {
  members: 8,
  upcoming: 50,
  /** How far ahead a start is set, so that every phone has it before it comes. */
  leadMs: 250,
  /** Once one phone is ready, how long the others are waited for; and how long a start waits at most. */
  othersMs: 1500,
  startMs: 6000,
  /** A phone that lost its connection keeps its place this long; someone alone, who may be passing the code on in another app, longer. */
  graceMs: 180_000,
  aloneMs: 900_000,
  ageMs: 12 * 3600_000,
}

/** No 0, O, 1, I or L: a code is read out and typed. */
const LETTERS = '23456789ABCDEFGHJKMNPQRSTUVWXYZ'
export const newCode = () => Array.from({ length: 6 }, () => LETTERS[randomInt(LETTERS.length)]).join('')
export const cleanCode = (raw) => (typeof raw === 'string' ? raw.toUpperCase().replace(/[^A-Z0-9]/g, '').slice(0, 12) : '')

const PICTURES = /^https:\/\/([a-z0-9-]+\.)*(googleusercontent\.com|ytimg\.com|ggpht\.com)\//
/** One line of plain text: no control characters, and none that turn the writing around for what follows. */
const text = (raw, max) => (typeof raw === 'string'
  ? raw.replace(/[\u200e\u200f\u202a-\u202e\u2066-\u2069]/g, '').replace(/[\u0000-\u001f\u007f]+/g, ' ').trim().slice(0, max) : '')
const time = (raw) => (Number.isFinite(raw) && raw > 0 ? Math.min(Math.round(raw), 24 * 3600_000) : 0)

/** A song as the others need it: which one, and what to show. Null when it is not one they could play. */
export function track(raw) {
  if (!raw || typeof raw !== 'object' || typeof raw.id !== 'string' || !/^[\w-]{11}$/.test(raw.id)) return null
  const entry = text(raw.entry, 80)
  if (!entry) return null
  const art = typeof raw.art === 'string' && raw.art.length <= 1000 && PICTURES.test(raw.art) ? raw.art : null
  return { entry, id: raw.id, title: text(raw.title, 300), artist: text(raw.artist, 300), art, ms: time(raw.ms), auto: raw.auto === true }
}

/** The songs of a queue, each row once, without the one that plays ([playing]). */
const tracks = (raw, playing) => {
  const seen = new Set([playing])
  return (Array.isArray(raw) ? raw.slice(0, 200) : []).map(track)
    .filter((t) => t && !seen.has(t.entry) && seen.add(t.entry)).slice(0, LIMITS.upcoming)
}

export class Session {
  members = new Map()
  locked = false
  playback = { seq: 0, track: null, playing: false, starting: false, pos: 0, at: 0, by: null }
  queue = { seq: 0, items: [] }

  #now
  #tell
  #ready = new Set()
  #timers = []
  /** Which songs stood in the queue at its last few versions, to join edits made at the same moment. */
  #versions = new Map([[0, new Set()]])

  /** [now]: the clock everybody counts from. [tell]: sends a message to one member, or to all with null. */
  constructor(code, { now, tell }) {
    this.code = code
    this.#now = now
    this.#tell = tell
    this.createdAt = now()
  }

  /** All of it as plain data, for a server that sleeps between messages; [from] makes a session of it again. */
  toJSON() {
    return {
      code: this.code, createdAt: this.createdAt, locked: this.locked, playback: this.playback, queue: this.queue,
      members: [...this.members.values()].map(({ id, token, name, host, connected, away, seenAt }) => ({ id, token, name, host, connected, away, seenAt })),
      versions: [...this.#versions].map(([seq, entries]) => [seq, [...entries]]),
    }
  }

  static from(saved, tools) {
    const s = new Session(saved.code, tools)
    s.createdAt = saved.createdAt
    s.locked = saved.locked
    s.playback = saved.playback
    s.queue = saved.queue
    for (const m of saved.members) s.members.set(m.id, { ...m })
    s.#versions = new Map(saved.versions.map(([seq, entries]) => [seq, new Set(entries)]))
    // It slept in the middle of a start: who was ready is forgotten, how long a start waits at most is not.
    if (s.playback.starting) s.#timers = [s.#after(Math.max(0, s.playback.at + LIMITS.startMs - s.#now()))]
    return s
  }

  // Members.

  join(name) {
    if (this.members.size >= LIMITS.members) return null
    // Whoever is away for a moment, sending the code perhaps, has as long from now on as anyone.
    for (const m of this.members.values()) if (!m.connected) m.seenAt = this.#now()
    const member = {
      id: randomBytes(6).toString('hex'), token: randomBytes(24).toString('hex'), name: text(name, 40) || 'Guest',
      host: this.members.size === 0, connected: true, away: false, seenAt: this.#now(),
    }
    this.members.set(member.id, member)
    this.tellMembers()
    return member
  }

  byToken(token) {
    if (typeof token !== 'string') return null
    const given = Buffer.from(token)
    for (const m of this.members.values()) {
      const own = Buffer.from(m.token)
      if (own.length === given.length && timingSafeEqual(own, given)) return m
    }
    return null
  }

  setConnected(member, connected) {
    member.connected = connected
    member.seenAt = this.#now()
    this.tellMembers()
    this.#maybeStart()
  }

  leave(member) {
    if (!this.members.delete(member.id)) return
    if (member.host) {
      // The one who has been here longest takes over, somebody who is connected first.
      const next = [...this.members.values()].find((m) => m.connected) ?? this.members.values().next().value
      if (next) next.host = true
    }
    if (this.members.size === 0) return this.stop()
    this.tellMembers()
    this.#maybeStart()
  }

  /** Members whose connection has been gone too long leave. True when nobody is left or the session is too old. */
  sweep() {
    const now = this.#now()
    for (const m of [...this.members.values()]) {
      if (!m.connected && now - m.seenAt > (this.members.size > 1 ? LIMITS.graceMs : LIMITS.aloneMs)) this.leave(m)
    }
    return this.members.size === 0 || now - this.createdAt > LIMITS.ageMs
  }

  stop() { this.#timers.forEach(clearTimeout); this.#timers = [] }

  // What members do.

  /** Whether [member] may change what plays. */
  may(member) { return member.host || !this.locked }

  /** Does what [message] asks. Returns an error's name, or null. */
  handle(member, message) {
    switch (message.t) {
      case 'ready':
        if (this.playback.starting && message.seq === this.playback.seq) { this.#ready.add(member.id); this.#maybeStart() }
        return null
      case 'away':
        if (member.away !== (message.on === true)) { member.away = message.on === true; this.tellMembers(); this.#maybeStart() }
        return null
      case 'locked':
        if (!member.host) return 'host_only'
        this.locked = message.on === true
        this.tellMembers()
        return null
    }
    const p = this.playback
    // A song that has run out moves on from anybody's phone; before its end that is a skip, which only those who may can do.
    const ranOut = message.t === 'advance' && p.track?.ms > 0 && this.position() > p.track.ms - 15_000
    if (!this.may(member) && !ranOut) return message.t === 'advance' ? null : 'host_only'
    switch (message.t) {
      case 'track': {
        const song = track(message.track)
        if (!song) return 'bad_track'
        if (Array.isArray(message.queue)) this.#setQueue(tracks(message.queue, song.entry))
        // Someone alone who starts a session with their music on goes on listening: nobody else has to be waited for.
        const goesOn = message.now === true && message.playing === true && this.#others(member) === 0
        this.#set(member, { track: song, pos: time(message.pos), playing: message.playing === true }, goesOn ? this.#stamp(message) : null)
        return null
      }
      case 'advance': {
        // Every phone reaches the end of a song by itself; the first to say so moves the session on, and the rest agree with it.
        if (!p.track || message.from !== p.track.entry) return null
        const at = this.queue.items.findIndex((t) => t.entry === message.entry)
        if (at < 0) return null
        const song = this.queue.items[at]
        this.#setQueue(this.queue.items.slice(at + 1))
        this.#cancelStart()
        this.playback = { seq: p.seq + 1, track: song, playing: p.playing, starting: false, ...this.#stamp(message), by: p.by }
        this.#tellState()
        return null
      }
      case 'play':
        if (!p.track) return 'nothing_plays'
        this.#set(member, { track: p.track, pos: time(message.pos), playing: true })
        return null
      case 'pause':
        if (!p.track) return 'nothing_plays'
        this.#set(member, { track: p.track, pos: time(message.pos), playing: false })
        return null
      case 'seek':
        if (!p.track || message.entry !== p.track.entry) return null
        this.#set(member, { track: p.track, pos: time(message.pos), playing: p.playing })
        return null
      case 'queue': {
        const items = tracks(message.items, p.track?.entry)
        this.#setQueue(this.#joined(items, message.base))
        return null
      }
    }
    return 'unknown'
  }

  /** Where the music is now. */
  position() {
    const p = this.playback
    if (!p.playing || p.starting) return p.pos
    const at = p.pos + Math.max(0, this.#now() - p.at)
    return p.track?.ms ? Math.min(at, p.track.ms) : at
  }

  // Starting together: the phones load first, say when they are ready, and are all given one instant to start at.

  #set(member, { track: song, pos, playing }, going = null) {
    this.#cancelStart()
    this.playback = { seq: this.playback.seq + 1, track: song, playing, starting: playing && !going, pos, at: this.#now(), by: member.name, ...going }
    this.#tellState()
    if (this.playback.starting) this.#timers = [this.#after(LIMITS.startMs)]
  }

  #others(member) { return [...this.members.values()].filter((m) => m !== member && m.connected && !m.away).length }

  #after(ms) { const t = setTimeout(() => this.#start(), ms); t.unref?.(); return t }

  #maybeStart() {
    if (!this.playback.starting) return
    const waited = [...this.members.values()].filter((m) => m.connected && !m.away)
    if (waited.every((m) => this.#ready.has(m.id))) this.#start()
    else if (this.#ready.size > 0 && this.#timers.length < 2) this.#timers.push(this.#after(LIMITS.othersMs))
  }

  #start() {
    if (!this.playback.starting) return
    this.#cancelStart()
    // Someone alone has nobody to start with.
    const lead = this.#others(null) > 1 ? LIMITS.leadMs : 0
    this.playback = { ...this.playback, seq: this.playback.seq + 1, starting: false, at: this.#now() + lead }
    this.#tellState()
  }

  #cancelStart() { this.stop(); this.#ready.clear() }

  /** The position a phone reports with the instant it was true at, which is trusted only near now. */
  #stamp({ pos, at }) {
    const now = this.#now()
    return { pos: time(pos), at: Number.isFinite(at) && Math.abs(at - now) < 3000 ? Math.round(at) : now }
  }

  // The queue: only what comes after the song playing.

  #setQueue(items) {
    const same = items.length === this.queue.items.length && items.every((t, i) => t.entry === this.queue.items[i].entry && t.auto === this.queue.items[i].auto)
    if (same) return
    this.queue = { seq: this.queue.seq + 1, items: items.slice(0, LIMITS.upcoming) }
    this.#versions.set(this.queue.seq, new Set(this.queue.items.map((t) => t.entry)))
    this.#versions.delete(this.queue.seq - 16)
    this.#tell(null, { t: 'queue', queue: this.queue })
  }

  /** [items] as one phone wants the queue, made from version [base]: what others added or took out since then stays that way. */
  #joined(items, base) {
    if (base === this.queue.seq) return items
    const known = this.#versions.get(base)
    if (!known) return items
    const current = new Set(this.queue.items.map((t) => t.entry))
    const mine = new Set(items.map((t) => t.entry))
    return [
      ...items.filter((t) => current.has(t.entry) || !known.has(t.entry)),
      ...this.queue.items.filter((t) => !known.has(t.entry) && !mine.has(t.entry)),
    ]
  }

  // What members see.

  view() {
    return {
      locked: this.locked,
      members: [...this.members.values()].map(({ id, name, host, connected, away }) => ({ id, name, host, connected, away })),
    }
  }

  tellMembers() { this.#tell(null, { t: 'members', ...this.view() }) }

  #tellState() { this.#tell(null, { t: 'state', playback: this.playback, now: this.#now() }) }
}

/** How much one phone may say: 40 messages at once, 20 a second for good. Kept as plain data, [left] of it at [at]. */
export const allowed = (budget, at) => {
  const left = Math.min(40, (budget?.left ?? 40) + (at - (budget?.at ?? at)) * 0.02)
  return left < 1 ? null : { left: left - 1, at }
}

/** What a phone says, as a message; null when it is none. */
export const read = (raw) => {
  let message
  try { message = JSON.parse(raw) } catch { return null }
  return message && typeof message === 'object' && typeof message.t === 'string' ? message : null
}

/** Does what [member], who is in [session], says. [say] answers them alone, [part] sees somebody out for a reason. */
export function hear(session, member, message, { say, part, now }) {
  switch (message.t) {
    case 'ping': return say({ t: 'pong', at: Number.isFinite(message.at) ? message.at : 0, now: now() })
    case 'leave': return part(member, 'left')
    case 'remove': {
      const other = session.members.get(message.member)
      if (!member.host) say({ t: 'error', error: 'host_only' })
      else if (other && other !== member) part(other, 'removed')
      return
    }
  }
  const error = session.handle(member, message)
  if (error) say({ t: 'error', error })
}

export const VERSION = 1

/** The first thing a phone hears once it is in. */
export const welcome = (session, member, now) => (
  { t: 'welcome', v: VERSION, code: session.code, you: member.id, token: member.token, ...session.view(), playback: session.playback, queue: session.queue, now: now() })
