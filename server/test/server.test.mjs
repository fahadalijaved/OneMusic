import assert from 'node:assert/strict'
import { connect } from 'node:net'
import { test } from 'node:test'
import { start } from '../server.mjs'

// These run against a server of their own, or with SERVER=127.0.0.1:8788 against the one there: ../cloudflare in `wrangler dev`.
const there = process.env.SERVER
const own = { skip: there ? 'about the connections of server.mjs itself' : false }

const song = (n) => ({ entry: `e${n}`, id: `video-id-${String(n).padStart(2, '0')}`, title: `Song ${n}`, artist: 'Someone', ms: 200_000 })
const wait = (ms) => new Promise((done) => setTimeout(done, ms))

/** A phone: what it was told, and [until] something in particular was. */
class Phone {
  static all = []
  heard = []
  #waiting = []
  closed = false
  constructor(code) {
    this.ws = new WebSocket(`ws://${host}/listen${code ? `?code=${code}` : ''}`)
    this.ws.onmessage = ({ data }) => { this.heard.push(JSON.parse(data)); this.#waiting = this.#waiting.filter((w) => !w()) }
    this.ws.onclose = () => { this.closed = true; this.#waiting = this.#waiting.filter((w) => !w()) }
    Phone.all.push(this)
    this.opened = new Promise((done, failed) => { this.ws.onopen = done; this.ws.onerror = failed })
  }
  say(message) { this.ws.send(JSON.stringify(message)) }
  until(what, name = String(what)) {
    return new Promise((done, failed) => {
      const late = setTimeout(() => failed(new Error(`never: ${name}; heard ${JSON.stringify(this.heard).slice(0, 800)}`)), 4000)
      const look = () => { const found = what(this); if (found) { clearTimeout(late); done(found) } return found }
      if (!look()) this.#waiting.push(look)
    })
  }
  message(t, and = () => true) { return this.until((p) => p.heard.find((m) => m.t === t && and(m)), t) }
  static async to(hello) { const p = new Phone(hello.code); await p.opened; p.say({ v: 1, ...hello }); return p }
}

const server = there ? null : await start({ port: 0 })
const host = there ?? `127.0.0.1:${server.port}`
test.after(() => { for (const p of Phone.all) p.ws.close(); return server?.stop() })

test('two phones: one starts a session, the other joins, and both are given the same start', async () => {
  const ada = await Phone.to({ t: 'create', name: 'Ada' })
  const { code } = await ada.message('welcome')
  const ben = await Phone.to({ t: 'join', name: 'Ben', code: code.toLowerCase() })
  const hello = await ben.message('welcome')
  assert.deepEqual(hello.members.map((m) => [m.name, m.host]), [['Ada', true], ['Ben', false]])
  ada.say({ t: 'track', track: song(1), pos: 0, playing: true, queue: [song(2)] })
  const { playback } = await ben.message('state', (m) => m.playback.starting)
  assert.equal((await ben.message('queue')).queue.items[0].entry, 'e2')
  ada.say({ t: 'ready', seq: playback.seq })
  ben.say({ t: 'ready', seq: playback.seq })
  const starts = await Promise.all([ada, ben].map((p) => p.message('state', (m) => m.playback.playing && !m.playback.starting)))
  assert.equal(starts[0].playback.at, starts[1].playback.at)
  const told = ada.heard.find((m) => m.t === 'state' && m.playback.playing && !m.playback.starting)
  assert.ok(told.playback.at - told.now > 100, 'still ahead')
  ada.say({ t: 'ping', at: 123 })
  assert.equal((await ada.message('pong')).at, 123)
  ada.ws.close(); ben.ws.close()
})

test('a phone that lost its connection comes back to its own place', async () => {
  const ada = await Phone.to({ t: 'create', name: 'Ada' })
  const { code, token, you } = await ada.message('welcome')
  const ben = await Phone.to({ t: 'join', name: 'Ben', code })
  await ben.message('welcome')
  ada.ws.close()
  await ben.message('members', (m) => m.members[0].connected === false)
  const again = await Phone.to({ t: 'resume', code, token })
  const back = await again.message('welcome')
  assert.deepEqual([back.you, back.members.length], [you, 2])
  // The same place taken by a newer connection: the older one goes, and the place stays connected.
  const newer = await Phone.to({ t: 'resume', code, token })
  await newer.message('welcome')
  await again.until((p) => p.closed, 'closed')
  assert.equal((await (await Phone.to({ t: 'join', name: 'Cleo', code })).message('welcome')).members.find((m) => m.id === you).connected, true)
  const wrong = await Phone.to({ t: 'resume', code, token: 'x'.repeat(48) })
  assert.equal((await wrong.message('error')).error, 'no_session')
  newer.ws.close(); ben.ws.close()
})

test('leaving hands the session on, the host can remove someone, and the last one out ends it', async () => {
  const ada = await Phone.to({ t: 'create', name: 'Ada' })
  const { code } = await ada.message('welcome')
  const [ben, cleo] = [await Phone.to({ t: 'join', name: 'Ben', code }), await Phone.to({ t: 'join', name: 'Cleo', code })]
  const { you } = await cleo.message('welcome')
  await ben.message('welcome')
  ben.say({ t: 'remove', member: you })
  assert.equal((await ben.message('error')).error, 'host_only')
  ada.say({ t: 'remove', member: you })
  assert.equal((await cleo.message('bye')).reason, 'removed')
  await cleo.until((p) => p.closed, 'closed')
  ada.say({ t: 'leave' })
  assert.equal((await ada.message('bye')).reason, 'left')
  await ben.message('members', (m) => m.members.length === 1 && m.members[0].host)
  ben.say({ t: 'leave' })
  await ben.until((p) => p.closed, 'closed')
  assert.equal((await (await Phone.to({ t: 'join', name: 'Dan', code })).message('error')).error, 'no_session')
})

test('what cannot be is refused: a wrong code, another version, no greeting, too much at once', async () => {
  const refused = async (hello) => { const p = await Phone.to(hello); const e = await p.message('error'); await p.until((x) => x.closed, 'closed'); return e.error }
  assert.equal(await refused({ t: 'join', name: 'Ben', code: 'ZZZZZZ' }), 'no_session')
  assert.equal(await refused({ t: 'create', name: 'Ben', v: 99 }), 'version')
  assert.equal(await refused({ t: 'pause' }), 'hello')
  const loud = await Phone.to({ t: 'create', name: 'Loud' })
  await loud.message('welcome')
  for (let i = 0; i < 80; i++) loud.say({ t: 'ping', at: i })
  assert.equal((await loud.message('error')).error, 'too_fast')
  const big = await Phone.to({ t: 'create', name: 'Big' })
  await big.message('welcome')
  big.ws.send('x'.repeat(70_000))
  await big.until((p) => p.closed, 'closed')
})

test('it says whose links its invitations are, once told', async () => {
  const at = (s) => fetch(`http://127.0.0.1:${s.port}/.well-known/assetlinks.json`)
  const [without, told] = [await start({ port: 0 }), await start({ port: 0, certificate: 'AA:BB' })]
  assert.equal((await at(without)).status, 404)
  assert.deepEqual((await (await at(told)).json())[0].target.sha256_cert_fingerprints, ['AA:BB'])
  await Promise.all([without.stop(), told.stop()])
})

test('it answers only at its own door', async () => {
  const [name, port] = host.split(':')
  assert.equal(await (await fetch(`http://${host}/health`)).text(), 'ok\n')
  assert.equal((await fetch(`http://${host}/`)).status, 404)
  const raw = (head) => new Promise((done) => {
    const s = connect(port, name, () => s.write(head))
    let got = ''
    s.on('data', (d) => { got += d; if (got.includes('\r\n\r\n')) { s.destroy(); done(got.split('\r\n')[0]) } })
  })
  const upgrade = 'Host: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n'
  assert.match(await raw(`GET /other HTTP/1.1\r\n${upgrade}\r\n`), /40[34]/)
  assert.match(await raw(`GET /listen HTTP/1.1\r\n${upgrade}Origin: https://example.com\r\n\r\n`), /403/)
  assert.match(await raw(`GET /listen HTTP/1.1\r\n${upgrade}\r\n`), /101/)
})

test('a message in pieces, split anywhere, is still one message', own, async () => {
  const s = connect(server.port, '127.0.0.1')
  let got = Buffer.alloc(0)
  s.on('data', (d) => { got = Buffer.concat([got, d]) })
  s.write('GET /listen HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n')
  await wait(50)
  assert.match(got.toString(), /s3pPLMBiTxaQ9kYGzzhZRbK\+xOo=/)
  const frame = (first, body) => { const mask = Buffer.from([1, 2, 3, 4]); return Buffer.concat([Buffer.from([first, 128 | body.length]), mask, Buffer.from(body).map((b, i) => b ^ mask[i & 3])]) }
  const text = Buffer.from('{"t":"create","v":1,"name":"Ad\u00e9"}')
  const bytes = Buffer.concat([frame(0x01, text.subarray(0, 31)), frame(0x89, Buffer.from('hi')), frame(0x80, text.subarray(31))])
  for (const b of bytes) { s.write(Buffer.from([b])); await wait(1) }
  await wait(50)
  const said = got.toString()
  assert.ok(said.includes('\x8a\x02hi') || got.includes(Buffer.from([0x8a, 2, 0x68, 0x69])), 'the ping is answered in between')
  assert.match(said, /"name":"Adé"/)
  s.destroy()
})

test('nothing one phone says stops the others, and a closed line stays closed', async () => {
  const ada = await Phone.to({ t: 'create', name: 'Ada' })
  await ada.message('welcome')
  ada.ws.send(`{"t":"ping","at":${'['.repeat(9000)}${']'.repeat(9000)}}`)
  assert.equal((await ada.message('pong')).at, 0)
  ada.say({ t: 'leave' })
})

test('sent away, a caller that goes on talking and never hangs up is let go of all the same', own, async () => {
  const s = connect({ port: server.port, host: '127.0.0.1', allowHalfOpen: true })
  s.on('error', () => {})
  const gone = new Promise((done) => s.on('close', done))
  s.write('GET /other HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n')
  s.resume()
  const more = setInterval(() => s.write(Buffer.alloc(1000)), 50)
  await gone
  clearInterval(more)
})

test('an invitation\'s link opens a page that hands it to the app, and says nothing about the session', async () => {
  const at = `http://${host}`
  const ada = await Phone.to({ t: 'create', name: 'Ada' })
  const { code } = await ada.message('welcome')
  const real = await fetch(`${at}/join/${code}`)
  const other = await fetch(`${at}/join/ZZZZZZ`)
  assert.equal(real.status, 200)
  assert.match(real.headers.get('content-type'), /^text\/html/)
  const html = await real.text()
  assert.equal(html, await other.text())
  assert.match(html, /scheme=onemusic;package=com\.fahadali\.onemusic/)
  // The page's own script and style are the only ones that may run, and they are the ones named.
  const { createHash } = await import('node:crypto')
  const policy = real.headers.get('content-security-policy')
  for (const [tag, rule] of [['script', 'script-src'], ['style', 'style-src']]) {
    const inside = html.match(new RegExp(`<${tag}>([^]*?)</${tag}>`))[1]
    assert.ok(policy.includes(`${rule} 'sha256-${createHash('sha256').update(inside).digest('base64')}'`), tag)
  }
  for (const path of ['/join/', '/join/K7', '/join/K7M2QX/more', '/join/%3Cb%3E', '/join']) assert.equal((await fetch(at + path)).status, 404, path)
  assert.equal((await fetch(`${at}/join/K7M2QX`, { method: 'POST' })).status, 404)
  ada.say({ t: 'leave' })
})
