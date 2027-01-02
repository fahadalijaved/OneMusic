#!/usr/bin/env node
// OneMusic's listening sessions: `node server.mjs`, nothing to install. See README.md for the messages and the settings.
import { realpathSync } from 'node:fs'
import { createServer } from 'node:http'
import { pathToFileURL } from 'node:url'
import { appLinks, headers as inviteHeaders, isInvite, page as invitePage } from './invite.mjs'
import { accept, hangUp } from './websocket.mjs'
import { LIMITS, Session, VERSION, allowed, cleanCode, hear, newCode, read, welcome } from './session.mjs'

const started = Date.now() - performance.now()
/** The clock every phone counts from. It never jumps, whatever is done to this computer's own. */
export const now = () => Math.round(started + performance.now())

/** [count] times in [ms] for each key; the keys that have been quiet are forgotten. */
function allowance(count, ms) {
  const seen = new Map()
  return {
    take(key) {
      const at = performance.now()
      const e = seen.get(key)
      if (!e || at - e.from > ms) { seen.set(key, { from: at, n: 1 }); return true }
      return ++e.n <= count
    },
    sweep() { const at = performance.now(); for (const [k, e] of seen) if (at - e.from > ms) seen.delete(k) },
  }
}

export function start({
  port = Number(process.env.PORT ?? 8787), host = process.env.HOST ?? '127.0.0.1',
  behindProxy = process.env.BEHIND_PROXY === '1', maxSessions = Number(process.env.MAX_SESSIONS ?? 300), maxPerAddress = Number(process.env.MAX_PER_ADDRESS ?? 24),
  certificate = process.env.APP_CERTIFICATE,
} = {}) {
  const sessions = new Map()
  const sockets = new Set()
  const perAddress = new Map()
  const creates = allowance(20, 600_000)
  const tries = allowance(30, 60_000)

  const http = createServer((request, response) => {
    if (request.method === 'GET' && isInvite(request.url)) {
      response.writeHead(200, inviteHeaders)
      response.end(invitePage)
      return
    }
    if (request.method === 'GET' && request.url === '/.well-known/assetlinks.json' && certificate) {
      response.writeHead(200, { 'content-type': 'application/json' })
      response.end(JSON.stringify(appLinks(certificate)))
      return
    }
    const ok = request.method === 'GET' && request.url === '/health'
    response.writeHead(ok ? 200 : 404, { 'content-type': 'text/plain', 'cache-control': 'no-store' })
    response.end(ok ? 'ok\n' : 'not found\n')
  })
  http.headersTimeout = 10_000
  http.requestTimeout = 10_000

  /** The last hop is the one the proxy in front wrote; anything before it is the caller's own claim. */
  const addressOf = (request) => {
    const forwarded = behindProxy ? String(request.headers['x-forwarded-for'] ?? '').split(',').pop().trim() : ''
    return forwarded || request.socket.remoteAddress || ''
  }

  http.on('upgrade', (request, stream, head) => {
    const address = addressOf(request)
    const count = perAddress.get(address) ?? 0
    // Phones only: a page in a browser always names where it comes from, and none has any business here.
    if (request.url.split('?')[0] !== '/listen' || request.headers.origin || count >= maxPerAddress) {
      hangUp(stream, 'HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n')
      return
    }
    const socket = accept(request, stream, head)
    if (!socket) return
    perAddress.set(address, count + 1)
    sockets.add(socket)
    connect(socket, address)
  })

  function connect(socket, address) {
    let session = null
    let member = null
    let budget = null
    const say = (message) => socket.send(JSON.stringify(message))
    const refuse = (error) => { say({ t: 'error', error, last: true }); socket.close() }
    const late = setTimeout(() => socket.close(), 10_000)

    const enter = (s, m) => {
      clearTimeout(late)
      session = s
      member = m
      // The connection this phone had before, if it has not noticed yet that it is gone.
      const before = m.socket
      m.socket = socket
      before?.close()
      say(welcome(s, m, now))
    }

    const hello = (message) => {
      if (message.v !== VERSION) return refuse('version')
      if (message.t === 'create') {
        if (!creates.take(address)) return refuse('busy')
        if (sessions.size >= maxSessions) return refuse('busy')
        let code
        do code = newCode(); while (sessions.has(code))
        const s = new Session(code, { now, tell: (to, m) => tell(s, to, m) })
        sessions.set(code, s)
        return enter(s, s.join(message.name))
      }
      if (message.t !== 'join' && message.t !== 'resume') return refuse('hello')
      if (!tries.take(address)) return refuse('busy')
      const s = sessions.get(cleanCode(message.code))
      if (!s) return refuse('no_session')
      if (message.t === 'join') {
        const m = s.join(message.name)
        return m ? enter(s, m) : refuse('full')
      }
      const m = s.byToken(message.token)
      if (!m) return refuse('no_session')
      enter(s, m)
      s.setConnected(m, true)
    }

    // Whatever one phone says, the others' sessions go on.
    socket.onText = (raw) => {
      try { heard(raw) } catch (error) { console.error('a message could not be answered:', error.message); socket.close(1011) }
    }

    const heard = (raw) => {
      budget = allowed(budget, performance.now())
      if (!budget) return refuse('too_fast')
      const message = read(raw)
      if (!message) return refuse('hello')
      if (!member) return hello(message)
      if (member.socket === socket) hear(session, member, message, { say, part, now })
    }

    const part = (who, reason) => {
      const s = session
      const theirs = who.socket
      who.socket = null
      theirs?.send(JSON.stringify({ t: 'bye', reason }))
      theirs?.close()
      s.leave(who)
      if (s.members.size === 0) sessions.delete(s.code)
    }

    socket.onClose = () => {
      clearTimeout(late)
      sockets.delete(socket)
      const left = (perAddress.get(address) ?? 1) - 1
      if (left > 0) perAddress.set(address, left)
      else perAddress.delete(address)
      if (member?.socket === socket) { member.socket = null; session.setConnected(member, false) }
    }
  }

  function tell(session, to, message) {
    const raw = JSON.stringify(message)
    for (const m of to ? [to] : session.members.values()) m.socket?.send(raw)
  }

  const beat = setInterval(() => {
    for (const s of sockets) { if (!s.alive) s.close(1001); else { s.alive = false; s.ping() } }
    for (const [code, s] of sessions) {
      if (!s.sweep()) continue
      sessions.delete(code)
      s.stop()
      for (const m of s.members.values()) { m.socket?.send(JSON.stringify({ t: 'bye', reason: 'ended' })); m.socket?.close() }
    }
    creates.sweep()
    tries.sweep()
  }, 25_000)
  beat.unref()

  return new Promise((resolve, reject) => {
    http.once('error', reject)
    http.listen(port, host, () => resolve({
      port: http.address().port,
      sessions,
      stop: () => new Promise((done) => { clearInterval(beat); for (const s of sockets) s.close(1001); http.close(done); http.closeAllConnections() }),
    }))
  })
}

// Started as a program, also through a linked folder, and not imported by a test.
if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) {
  const { port } = await start()
  console.log(`OneMusic sessions on port ${port}, at most ${LIMITS.members} in each`)
}
