// The session server on Cloudflare Workers: each session is a Durable Object of its own, named by its code. Same rules and messages as
// ../server.mjs. Between messages an object is put to sleep and costs nothing, so whatever has to outlast that is in its storage (the
// session) or on the connections themselves (who is at the other end). See ../README.md for putting it there.
import { DurableObject } from 'cloudflare:workers'
import { appLinks, headers as inviteHeaders, isInvite, page as invitePage } from '../invite.mjs'
import { Session, VERSION, allowed, cleanCode, hear, newCode, read, welcome } from '../session.mjs'

/** Shorter than the ten quiet seconds after which an object may be put to sleep, and its timers with it. */
const HELLO_MS = 7000
const LONGEST = 65_536
/** How often the connections are looked at, by whatever wakes the session and at the latest by its alarm. */
const LOOK_MS = 20_000
const ALARM_MS = 60_000
/** A phone says something every 15 seconds. One this quiet is asked whether it is there, and then has this long to answer. */
const QUIET_MS = 35_000
const ANSWER_MS = 15_000

const plain = (text, status) => new Response(text, { status, headers: { 'content-type': 'text/plain', 'cache-control': 'no-store' } })

/** One connection's household: all of an IPv6 network, which is what one subscriber is given. */
const caller = (request) => {
  const address = request.headers.get('cf-connecting-ip') ?? ''
  return address.includes(':') ? address.split(':').slice(0, 4).join(':') : address
}

/** Says why not and hangs up, so that the app can tell it from a server that is not there. */
const refusal = (error) => {
  const [phone, here] = Object.values(new WebSocketPair())
  here.accept()
  here.send(JSON.stringify({ t: 'error', error, last: true }))
  here.close(1000)
  return new Response(null, { status: 101, webSocket: phone })
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url)
    if (request.method !== 'GET') return plain('not found\n', 404)
    if (isInvite(url.pathname)) return new Response(invitePage, { headers: inviteHeaders })
    if (url.pathname === '/health') return plain('ok\n', 200)
    if (url.pathname === '/.well-known/assetlinks.json' && env.APP_CERTIFICATE) return Response.json(appLinks(env.APP_CERTIFICATE))
    if (url.pathname !== '/listen') return plain('not found\n', 404)
    if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') return plain('a WebSocket is expected here\n', 426)
    // Phones only: a page in a browser always names where it comes from, and none has any business here.
    if (request.headers.has('origin')) return plain('forbidden\n', 403)

    // Which session has to be known before the first message: `?code=` names the one to join, without it a new one is made.
    const code = cleanCode(url.searchParams.get('code'))
    if (!code && url.searchParams.has('code')) return refusal('no_session')
    const { success } = await (code ? env.JOINS : env.STARTS).limit({ key: caller(request) })
    if (!success) return refusal('busy')
    const at = (name, start) => env.SESSIONS.get(env.SESSIONS.idFromName(name)).fetch(new Request(`https://session/${name}${start ? '?start' : ''}`, request))
    if (code) return at(code, false)
    for (let i = 0; i < 5; i++) {
      const answer = await at(newCode(), true)
      if (answer.status !== 409) return answer
    }
    return refusal('busy')
  },
}

export class ListeningSession extends DurableObject {
  session = null
  /** Each member's connection, by the member's id. */
  #lines = new Map()
  #time = 0
  #looked = 0
  /** Who has not said anything yet, and is not waited for much longer. A timer keeps the object awake, so none is left running. */
  #strangers = new Map()
  #saving = false

  #now = () => (this.#time = Math.max(this.#time, Date.now()))
  #tools = { now: this.#now, tell: (to, message) => this.#tell(to, message) }

  constructor(ctx, env) {
    super(ctx, env)
    ctx.blockConcurrencyWhile(async () => {
      const saved = await ctx.storage.get('session')
      if (!saved) return
      this.session = Session.from(saved, this.#tools)
      for (const ws of ctx.getWebSockets()) {
        const { member } = ws.deserializeAttachment() ?? {}
        if (member && ws.readyState === WebSocket.OPEN) this.#lines.set(member, ws)
      }
      // Connections do not outlast a restart: whoever had one has lost it now, and has the usual time to come back.
      for (const m of this.session.members.values()) if (m.connected && !this.#lines.has(m.id)) this.session.setConnected(m, false)
    })
  }

  async fetch(request) {
    const url = new URL(request.url)
    const start = url.search === '?start'
    if (start && this.session) return new Response(null, { status: 409 })
    const [phone, here] = Object.values(new WebSocketPair())
    this.ctx.acceptWebSocket(here)
    here.serializeAttachment({ code: url.pathname.slice(1), start, member: null, heard: this.#now() })
    this.#strangers.set(here, setTimeout(() => this.#gone(here, 1000), HELLO_MS))
    return new Response(null, { status: 101, webSocket: phone })
  }

  // One connection.

  webSocketMessage(ws, raw) {
    // Whatever one phone says, the others go on.
    try {
      this.#heard(ws, raw)
    } catch (error) {
      console.error('a message could not be answered:', error.message)
      this.#gone(ws, 1011)
    }
    if (this.session && this.#now() - this.#looked > LOOK_MS) this.#look()
  }

  webSocketClose(ws) { this.#gone(ws) }
  webSocketError(ws) { this.#gone(ws) }

  #heard(ws, raw) {
    this.#greeted(ws)
    const line = ws.deserializeAttachment()
    if (!line || line.over) return
    if (typeof raw !== 'string' || raw.length > LONGEST) return this.#gone(ws, 1009)
    line.budget = allowed(line.budget, this.#now())
    if (!line.budget) return this.#refuse(ws, 'too_fast')
    line.heard = this.#now()
    delete line.asked
    ws.serializeAttachment(line)
    const message = read(raw)
    if (!message) return this.#refuse(ws, 'hello')
    if (!line.member) return this.#hello(ws, line, message)
    const member = this.session?.members.get(line.member)
    if (!member || this.#lines.get(member.id) !== ws) return
    hear(this.session, member, message, { say: (m) => this.#send(ws, m), part: (who, reason) => this.#part(who, reason), now: this.#now })
  }

  #greeted(ws) {
    clearTimeout(this.#strangers.get(ws))
    this.#strangers.delete(ws)
  }

  #hello(ws, line, message) {
    if (message.v !== VERSION) return this.#refuse(ws, 'version')
    if (message.t === 'create') {
      // Two at the same moment under one code, or a phone too old to say which session it means.
      if (!line.start || this.session) return this.#refuse(ws, 'busy')
      this.session = new Session(line.code, this.#tools)
      return this.#enter(ws, line, this.session.join(message.name))
    }
    if (message.t !== 'join' && message.t !== 'resume') return this.#refuse(ws, 'hello')
    if (line.start) return this.#refuse(ws, 'version')
    if (!this.session) return this.#refuse(ws, 'no_session')
    if (message.t === 'join') {
      const m = this.session.join(message.name)
      return m ? this.#enter(ws, line, m) : this.#refuse(ws, 'full')
    }
    const m = this.session.byToken(message.token)
    if (!m) return this.#refuse(ws, 'no_session')
    this.#enter(ws, line, m)
    this.session.setConnected(m, true)
  }

  #enter(ws, line, member) {
    // The connection this phone had before, if it has not noticed yet that it is gone.
    const before = this.#lines.get(member.id)
    this.#lines.set(member.id, ws)
    ws.serializeAttachment({ ...line, member: member.id })
    if (before) this.#close(before, 1000)
    this.#send(ws, welcome(this.session, member, this.#now))
    this.#save()
  }

  #part(who, reason) {
    const ws = this.#lines.get(who.id)
    this.#lines.delete(who.id)
    if (ws) { this.#send(ws, { t: 'bye', reason }); this.#close(ws, 1000) }
    this.session.leave(who)
    this.#save()
  }

  #refuse(ws, error) {
    this.#send(ws, { t: 'error', error, last: true })
    this.#gone(ws, 1000)
  }

  /** [ws] is lost, or let go of with [code]; whoever was at the other end keeps their place for a while. */
  #gone(ws, code) {
    this.#greeted(ws)
    const { member: id } = ws.deserializeAttachment() ?? {}
    this.#close(ws, code ?? 1000)
    if (!id || this.#lines.get(id) !== ws) return
    this.#lines.delete(id)
    const member = this.session?.members.get(id)
    if (member) this.session.setConnected(member, false)
  }

  #close(ws, code) {
    try { ws.serializeAttachment({ ...ws.deserializeAttachment(), over: true }); ws.close(code) } catch { /* it is closed already */ }
  }

  #send(ws, message) {
    try { ws.send(typeof message === 'string' ? message : JSON.stringify(message)) } catch { /* its end is told by itself */ }
  }

  #tell(to, message) {
    const raw = JSON.stringify(message)
    for (const m of to ? [to] : this.session?.members.values() ?? []) { const ws = this.#lines.get(m.id); if (ws) this.#send(ws, raw) }
    this.#save()
  }

  // What outlasts the sleep.

  /** Once for all that happens in one go, and after it was sent: nobody waits for the storage. */
  #save() {
    if (this.#saving) return
    this.#saving = true
    queueMicrotask(() => {
      this.#saving = false
      if (!this.session) return
      if (this.session.members.size === 0) return this.#end()
      this.ctx.waitUntil(this.ctx.storage.put('session', this.session.toJSON(), { allowUnconfirmed: true }))
      this.ctx.waitUntil(this.#wake())
    })
  }

  async #wake() {
    if (await this.ctx.storage.getAlarm() === null && this.session) await this.ctx.storage.setAlarm(Date.now() + ALARM_MS, { allowUnconfirmed: true })
  }

  async alarm() {
    this.#look()
    if (this.session) await this.ctx.storage.setAlarm(Date.now() + ALARM_MS)
  }

  /** Lets go of connections that nobody answers on, and of members who have been gone too long. */
  #look() {
    const now = this.#looked = this.#now()
    for (const ws of this.ctx.getWebSockets()) {
      const line = ws.deserializeAttachment()
      if (!line || line.over) continue
      if (!line.member) { if (now - line.heard > HELLO_MS) this.#gone(ws, 1000) } else if (line.asked && now - line.asked > ANSWER_MS) this.#gone(ws, 1001)
      else if (!line.asked && now - line.heard > QUIET_MS) { ws.serializeAttachment({ ...line, asked: now }); this.#send(ws, { t: 'ping' }) }
    }
    if (!this.session?.sweep()) return
    for (const ws of this.#lines.values()) { this.#send(ws, { t: 'bye', reason: 'ended' }); this.#close(ws, 1000) }
    this.#end()
  }

  #end() {
    this.session?.stop()
    this.session = null
    this.#lines.clear()
    this.ctx.waitUntil(this.ctx.storage.deleteAlarm().then(() => this.ctx.storage.deleteAll()))
  }
}
