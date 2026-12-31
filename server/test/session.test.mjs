import assert from 'node:assert/strict'
import { test, mock } from 'node:test'
import { LIMITS, Session, cleanCode, newCode, track } from '../session.mjs'

const song = (n, more = {}) => ({ entry: `e${n}`, id: `video-id-${String(n).padStart(2, '0')}`, title: `Song ${n}`, artist: 'Someone', ms: 200_000, ...more })
const queued = (s) => s.queue.items.map((t) => t.entry).join(' ')

function room(names = ['Ada', 'Ben']) {
  let clock = 1_000_000
  const said = []
  const s = new Session('ABC234', { now: () => clock, tell: (to, m) => said.push(m) })
  const people = names.map((n) => s.join(n))
  return { s, people, said, pass: (ms) => { clock += ms; mock.timers.tick(ms) }, at: () => clock }
}

test.beforeEach(() => mock.timers.enable({ apis: ['setTimeout'] }))
test.afterEach(() => mock.timers.reset())

test('a song starts for everyone at one instant, once every phone has it', () => {
  const { s, people: [ada, ben], at } = room()
  assert.equal(s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true, queue: [song(2)] }), null)
  assert.equal(s.playback.starting, true)
  const { seq } = s.playback
  s.handle(ada, { t: 'ready', seq })
  assert.equal(s.playback.starting, true, 'the other phone is still loading')
  s.handle(ben, { t: 'ready', seq })
  assert.deepEqual([s.playback.starting, s.playback.at, s.playback.pos], [false, at() + LIMITS.leadMs, 0])
})

test('a slow phone is waited for a moment, and one that never answers holds nobody up', () => {
  const { s, people: [ada], pass } = room()
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true })
  s.handle(ada, { t: 'ready', seq: s.playback.seq })
  pass(LIMITS.othersMs - 1)
  assert.equal(s.playback.starting, true)
  pass(1)
  assert.equal(s.playback.starting, false)
  s.handle(ada, { t: 'seek', entry: 'e1', pos: 50_000 })
  pass(LIMITS.startMs)
  assert.deepEqual([s.playback.starting, s.playback.pos], [false, 50_000])
})

test('a phone that stands aside or loses its connection is not waited for', () => {
  const { s, people: [ada, ben, cleo] } = room(['Ada', 'Ben', 'Cleo'])
  s.handle(ben, { t: 'away', on: true })
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true })
  s.handle(ada, { t: 'ready', seq: s.playback.seq })
  assert.equal(s.playback.starting, true)
  s.setConnected(cleo, false)
  assert.equal(s.playback.starting, false)
})

test('a late "ready" for an earlier start counts for nothing', () => {
  const { s, people: [ada, ben] } = room()
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true })
  const old = s.playback.seq
  s.handle(ada, { t: 'track', track: song(2), pos: 0, playing: true })
  s.handle(ada, { t: 'ready', seq: s.playback.seq })
  s.handle(ben, { t: 'ready', seq: old })
  assert.equal(s.playback.starting, true)
})

test('the end of a song moves the session on once, however many phones say so', () => {
  const { s, people: [ada, ben], pass, at } = room()
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true, queue: [song(2), song(3)] })
  for (const m of [ada, ben]) s.handle(m, { t: 'ready', seq: s.playback.seq })
  pass(200_000)
  s.handle(ada, { t: 'advance', from: 'e1', entry: 'e2', pos: 40, at: at() - 60 })
  assert.deepEqual([s.playback.track.entry, s.playback.pos, s.playback.at, s.playback.starting], ['e2', 40, at() - 60, false])
  const { seq } = s.playback
  s.handle(ben, { t: 'advance', from: 'e1', entry: 'e2', pos: 10, at: at() })
  assert.equal(s.playback.seq, seq)
  assert.equal(queued(s), 'e3')
  pass(1060)
  assert.equal(s.position(), 40 + 60 + 1060)
})

test('a time that cannot be right is not believed', () => {
  const { s, people: [ada], at } = room()
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true, queue: [song(2)] })
  s.handle(ada, { t: 'advance', from: 'e1', entry: 'e2', pos: 0, at: at() + 3_600_000 })
  assert.equal(s.playback.at, at())
})

test('two people changing the queue at once both get what they did', () => {
  const { s, people: [ada, ben] } = room()
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: false, queue: [song(2), song(3), song(4)] })
  const base = s.queue.seq
  s.handle(ada, { t: 'queue', base, items: [song(9), song(2), song(3), song(4)] })
  // Ben had not seen song 9 yet; he added song 8 and took song 3 out.
  s.handle(ben, { t: 'queue', base, items: [song(2), song(4), song(8)] })
  assert.equal(queued(s), 'e2 e4 e8 e9')
  // And what Ben took out does not come back with Ada's next edit from the older list.
  s.handle(ada, { t: 'queue', base: base + 1, items: [song(9), song(2), song(3), song(4), song(7)] })
  assert.equal(queued(s), 'e9 e2 e4 e7 e8')
})

test('when only the host controls, the others cannot, and the setting passes on with the host', () => {
  const { s, people: [ada, ben] } = room()
  assert.equal(s.handle(ben, { t: 'locked', on: true }), 'host_only')
  s.handle(ada, { t: 'locked', on: true })
  for (const m of [{ t: 'track', track: song(1) }, { t: 'queue', items: [] }, { t: 'pause' }, { t: 'seek' }]) assert.equal(s.handle(ben, m), 'host_only')
  assert.equal(s.handle(ben, { t: 'away', on: true }), null, 'their own phone stays theirs')
  s.leave(ada)
  assert.equal(ben.host, true)
  assert.equal(s.handle(ben, { t: 'track', track: song(1), playing: false }), null)
})

test('a place is kept for a while when the connection drops, and given up after that', () => {
  const { s, people: [ada, ben], pass } = room()
  s.setConnected(ada, false)
  pass(LIMITS.graceMs)
  assert.equal(s.sweep(), false)
  assert.equal(s.members.size, 2)
  pass(1)
  s.sweep()
  assert.deepEqual([[...s.members.values()].map((m) => m.name), ben.host], [['Ben'], true])
})

test('someone alone, who may be sending the code to a friend, keeps the session longer', () => {
  const { s, people: [ada], pass } = room(['Ada'])
  s.setConnected(ada, false)
  pass(LIMITS.graceMs + 1000)
  assert.equal(s.sweep(), false)
  pass(LIMITS.aloneMs)
  assert.equal(s.sweep(), true)
})

test('a friend who joins while the host is gone for a moment does not take the session from them', () => {
  const { s, people: [ada], pass } = room(['Ada'])
  s.setConnected(ada, false)
  pass(LIMITS.graceMs + 60_000)
  s.join('Ben')
  pass(25_000)
  s.sweep()
  assert.ok(s.members.has(ada.id) && ada.host)
  pass(LIMITS.graceMs)
  s.sweep()
  assert.ok(!s.members.has(ada.id))
})

test('standing aside outlasts a broken connection', () => {
  const { s, people: [ada, ben] } = room()
  s.handle(ben, { t: 'away', on: true })
  s.setConnected(ben, false)
  s.setConnected(ben, true)
  assert.equal(s.view().members[1].away, true)
  s.handle(ada, { t: 'track', track: { entry: 'e1', id: 'dQw4w9WgXcQ', ms: 200_000 }, playing: true })
  s.handle(ada, { t: 'ready', seq: s.playback.seq })
  assert.equal(s.playback.starting, false)
})

test('a session is full at its limit, and too old at its age', () => {
  const { s, pass } = room(Array.from({ length: LIMITS.members }, (_, i) => `P${i}`))
  assert.equal(s.join('One more'), null)
  pass(LIMITS.ageMs + 1)
  assert.equal(s.sweep(), true)
})

test('only songs everybody can play, and pictures from where YouTube Music keeps them', () => {
  assert.equal(track({ ...song(1), id: 'content://media/1' }), null)
  assert.equal(track({ ...song(1), entry: '' }), null)
  assert.equal(track({ ...song(1), art: 'https://example.com/pixel.png' }).art, null)
  assert.equal(track({ ...song(1), art: 'https://ytimg.com.example.com/a.png' }).art, null)
  const art = 'https://lh3.googleusercontent.com/abc=w544'
  assert.equal(track({ ...song(1), art }).art, art)
  const { s, people: [ada] } = room()
  s.handle(ada, { t: 'track', track: song(1), playing: false, queue: [song(1), song(2), song(2), ...Array.from({ length: 99 }, (_, i) => song(i + 3))] })
  assert.equal(s.queue.items.length, LIMITS.upcoming)
  assert.equal(new Set(s.queue.items.map((t) => t.entry)).size, LIMITS.upcoming)
})

test('names are short and show as they are, and tokens never leave with the members', () => {
  const { s } = room(['  A\u202Eda\n', 'x'.repeat(99), ''])
  assert.deepEqual(s.view().members.map((m) => m.name.length), [3, 40, 5])
  assert.ok(!JSON.stringify(s.view()).includes('token'))
})

test('codes are easy to read out, and typed loosely', () => {
  for (let i = 0; i < 500; i++) assert.match(newCode(), /^[2-9A-HJKMNP-Z]{6}$/)
  assert.equal(cleanCode(' abc-234 '), 'ABC234')
  assert.equal(cleanCode(null), '')
})

test('in a session only the host controls, a song that has run out still moves on from any phone', () => {
  const { s, people: [ada, ben], pass, at } = room()
  s.handle(ada, { t: 'locked', on: true })
  s.handle(ada, { t: 'track', track: song(1), pos: 0, playing: true, queue: [song(2)] })
  for (const m of [ada, ben]) s.handle(m, { t: 'ready', seq: s.playback.seq })
  pass(60_000)
  s.handle(ben, { t: 'advance', from: 'e1', entry: 'e2', pos: 0, at: at() })
  assert.equal(s.playback.track.entry, 'e1', 'a skip under another name')
  pass(139_000)
  s.handle(ben, { t: 'advance', from: 'e1', entry: 'e2', pos: 0, at: at() })
  assert.equal(s.playback.track.entry, 'e2')
})

test('someone alone does not wait: their music goes on into the session, and a song starts as soon as it is there', () => {
  const { s, people: [ada], at } = room(['Ada'])
  s.handle(ada, { t: 'track', track: song(1), pos: 61_000, at: at() - 30, playing: true, now: true })
  assert.deepEqual([s.playback.starting, s.playback.pos, s.playback.at], [false, 61_000, at() - 30])
  s.handle(ada, { t: 'track', track: song(2), pos: 0, playing: true })
  s.handle(ada, { t: 'ready', seq: s.playback.seq })
  assert.deepEqual([s.playback.starting, s.playback.at], [false, at()])
  // With somebody else there, both have to have the song.
  s.join('Ben')
  s.handle(ada, { t: 'track', track: song(3), pos: 0, playing: true, now: true })
  assert.equal(s.playback.starting, true)
})
