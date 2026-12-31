// What only the server on Cloudflare does: it sleeps between messages and forgets nothing. Needs Cloudflare's own tool, and takes a
// little over a minute: WRANGLER=/path/to/node_modules/.bin/wrangler npm test
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { mkdtempSync, openSync, readFileSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'

const { WRANGLER } = process.env
const PORT = Number(process.env.WRANGLER_PORT ?? 8788)
const wait = (ms) => new Promise((done) => setTimeout(done, ms))
const song = (n) => ({ entry: `e${n}`, id: `video-id-${String(n).padStart(2, '0')}`, title: `Song ${n}`, artist: 'Someone', ms: 200_000 })

async function phone(hello, host = `127.0.0.1:${PORT}`) {
  const ws = new WebSocket(`ws://${host}/listen${hello.code ? `?code=${hello.code}` : ''}`)
  const heard = []
  const p = {
    ws, heard, closed: false,
    say: (m) => ws.send(JSON.stringify(m)),
    async message(t, and = () => true, ms = 5000) {
      for (const end = Date.now() + ms; ;) {
        const found = heard.find((m) => m.t === t && and(m))
        if (found) return found
        if (Date.now() > end) throw new Error(`never: ${t} ${and}; heard ${JSON.stringify(heard).slice(0, 800)}`)
        await wait(10)
      }
    },
  }
  ws.onmessage = ({ data }) => heard.push(JSON.parse(data))
  ws.onclose = () => { p.closed = true }
  await new Promise((done, failed) => { ws.onopen = done; ws.onerror = failed })
  p.say({ v: 1, ...hello })
  return p
}

/** `wrangler dev` on [port], with what it keeps in [kept]; the answer stops it. */
async function up(port, kept) {
  const answers = () => fetch(`http://127.0.0.1:${port}/health`).then((r) => r.ok, () => false)
  assert.equal(await answers(), false, `something else is on port ${port} already`)
  const log = openSync(join(kept, 'log'), 'a')
  const wrangler = spawn(WRANGLER, ['dev', '--config', fileURLToPath(new URL('../cloudflare/wrangler.jsonc', import.meta.url)), '--ip', '127.0.0.1', '--port', String(port), '--inspector-port', '0', '--persist-to', kept],
    { stdio: ['ignore', log, log], detached: true, env: { ...process.env, WRANGLER_SEND_METRICS: 'false', CI: '1' } })
  const down = async () => {
    if (wrangler.exitCode !== null) throw new Error(`it stopped by itself, ${wrangler.exitCode}: ${readFileSync(join(kept, 'log'), 'utf8').slice(-3000)}`)
    const gone = new Promise((done) => wrangler.once('exit', done))
    process.kill(-wrangler.pid, 'SIGTERM')
    await gone
    await wait(500)
  }
  for (let i = 0; i < 300; i++) { if (await answers()) return down; await wait(100) }
  await down()
  throw new Error('wrangler dev does not answer')
}

const folder = (t) => { const f = mkdtempSync(join(tmpdir(), 'sessions-')); t.after(() => rmSync(f, { recursive: true, force: true })); return f }

test('on Cloudflare', { skip: WRANGLER ? false : 'WRANGLER is not set', concurrency: true }, async (t) => {
  const restart = t.test('restarted, it still knows the session, and the phones come back to their places', async (t) => {
    const [port, kept] = [PORT + 1, folder(t)]
    const host = `127.0.0.1:${port}`
    let down = await up(port, kept)
    try {
      const ada = await phone({ t: 'create', name: 'Ada' }, host)
      const { code, token, you } = await ada.message('welcome')
      ada.say({ t: 'track', track: song(1), pos: 1000, playing: true, now: true, queue: [song(2)] })
      await ada.message('queue')
      await wait(300)
      await down()
      down = await up(port, kept)
      const again = await phone({ t: 'resume', code, token }, host)
      const back = await again.message('welcome')
      assert.deepEqual([back.you, back.playback.track.entry, back.playback.playing, back.queue.items[0].entry], [you, 'e1', true, 'e2'])
      again.say({ t: 'leave' })
      await again.message('bye')
      assert.equal((await (await phone({ t: 'resume', code, token }, host)).message('error')).error, 'no_session')
    } finally { await down() }
  })

  const down = await up(PORT, folder(t))
  t.after(down)
  await t.test('all that server.mjs is tested for', async () => {
    const env = { ...process.env, SERVER: `127.0.0.1:${PORT}` }
    delete env.NODE_TEST_CONTEXT
    const run = spawn(process.execPath, ['--test', fileURLToPath(new URL('./server.test.mjs', import.meta.url))], { env })
    let said = ''
    run.stdout.on('data', (d) => { said += d })
    assert.equal(await new Promise((done) => run.on('exit', done)), 0, said)
    assert.match(said, /pass [5-9]/)
  })

  await t.test('asleep and awake', { concurrency: 4 }, async (t) => {
    const asleep = t.test('it sleeps, and everything is as it was: who is there, what plays, the queue, and what others took out of it', async () => {
      const ada = await phone({ t: 'create', name: 'Ada' })
      const { code } = await ada.message('welcome')
      const ben = await phone({ t: 'join', name: 'Ben', code })
      await ben.message('welcome')
      ada.say({ t: 'track', track: song(1), pos: 0, playing: true, queue: [song(2), song(3), song(4)] })
      const { playback } = await ada.message('state', (m) => m.playback.starting)
      const { queue } = await ben.message('queue')
      for (const p of [ada, ben]) p.say({ t: 'ready', seq: playback.seq })
      const started = await ben.message('state', (m) => m.playback.playing && !m.playback.starting)
      ada.say({ t: 'queue', base: queue.seq, items: [song(2), song(4)] })
      await ben.message('queue', (m) => m.queue.items.length === 2)
      await wait(14_000)
      ben.say({ t: 'ping', at: 5 })
      assert.ok(Math.abs((await ben.message('pong')).now - Date.now()) < 200)
      // Made from the queue before the last change: what Ada took out stays out.
      ben.say({ t: 'queue', base: queue.seq, items: [song(2), song(3), song(4), song(5)] })
      assert.deepEqual((await ada.message('queue', (m) => m.queue.seq > queue.seq + 1)).queue.items.map((s) => s.entry), ['e2', 'e4', 'e5'])
      ben.say({ t: 'pause', pos: 9000 })
      const paused = await ada.message('state', (m) => !m.playback.playing && m.playback.seq > started.playback.seq)
      assert.deepEqual([paused.playback.track.entry, paused.playback.pos, paused.playback.by], ['e1', 9000, 'Ben'])
      assert.ok(!ada.closed && !ben.closed)
      ada.say({ t: 'leave' }); ben.say({ t: 'leave' })
    })
    const silent = t.test('a phone that says nothing is asked, and let go of when it does not answer; one that answers stays', async () => {
      const ada = await phone({ t: 'create', name: 'Ada' })
      const { code } = await ada.message('welcome')
      const ben = await phone({ t: 'join', name: 'Ben', code })
      const cleo = await phone({ t: 'join', name: 'Cleo', code })
      await cleo.message('welcome')
      cleo.ws.addEventListener('message', ({ data }) => { if (JSON.parse(data).t === 'ping') cleo.say({ t: 'ping', at: 1 }) })
      const talk = setInterval(() => ada.say({ t: 'ping', at: 1 }), 5000)
      try {
        const { members } = await ada.message('members', (m) => m.members.some((x) => !x.connected), 85_000)
        assert.deepEqual(members.map((m) => [m.name, m.connected]), [['Ada', true], ['Ben', false], ['Cleo', true]])
        assert.ok(ben.heard.some((m) => m.t === 'ping'))
      } finally { clearInterval(talk) }
      ada.say({ t: 'leave' }); cleo.say({ t: 'leave' })
    })
    const shy = t.test('who never says a word is let go of', async () => {
      const p = await phone({ t: 'create', name: 'Ada' })
      p.say({ t: 'leave' })
      const ws = new WebSocket(`ws://127.0.0.1:${PORT}/listen`)
      await wait(9000)
      assert.ok(ws.readyState >= WebSocket.CLOSING, 'told to go')
    })
    await Promise.all([asleep, silent, shy])
  })

  await restart
})
