# The session server

What lets phones listen together. It passes on which song plays, where in it, and what comes next, and names one instant at which every
phone starts. It never carries any music: each phone plays the song itself.

There are two ways to run it, with the same rules (`session.mjs`) and messages: on Cloudflare, or on a computer of your own.

## On Cloudflare

`cloudflare/worker.mjs`, on [Workers](https://developers.cloudflare.com/workers/) with a Durable Object for each session. The free plan
is enough: between messages a session is put to sleep, and costs nothing meanwhile. Until it ends a session is in that object's storage, so
that it can sleep, and is deleted with it.

    npx wrangler deploy --config cloudflare/wrangler.jsonc

It asks for a Cloudflare account the first time, or takes a token from `CLOUDFLARE_API_TOKEN` (permissions: Account, Workers Scripts, Edit;
Account, Account Settings, Read). The address it prints is the one the app needs. `APP_CERTIFICATE` (`vars` in `wrangler.jsonc`) is the
SHA-256 of the certificate the app is signed with; with it, Android opens the invitations of this address in the app.

`npx wrangler dev --config cloudflare/wrangler.jsonc` runs it here.

## On a computer of your own

It keeps everything in memory and writes nothing down. Restarted, it has forgotten every session.

Node.js 22 or newer, and nothing to install:

    node server.mjs

| Setting (environment) | Default | |
|---|---|---|
| `PORT` | `8787` | |
| `HOST` | `127.0.0.1` | The address it listens on. |
| `BEHIND_PROXY` | | `1`: the caller's address is the last one in `X-Forwarded-For`. Only behind a proxy that writes it. |
| `MAX_SESSIONS` | `300` | |
| `MAX_PER_ADDRESS` | `24` | Connections from one address. Phones on a mobile network can share one. |
| `APP_CERTIFICATE` | | The SHA-256 of the certificate the app is signed with: Android then opens this address's invitations in the app. |

The app connects with encryption only (`wss://your-server/listen`), so put it behind something that speaks HTTPS and passes WebSockets
on. `GET /health` answers `ok`.

`GET /join/CODE` is the page behind an invitation. The app shares a session as the link `https://your-server/join/CODE`, in a message or as
a QR code, and reads that link itself. Opened in a browser, or by the phone's camera, the page shows the code and a button that hands the
link to the app. It is the same page for every code, so it does not tell whether a session exists.

`npm test` runs the tests. `WRANGLER=/path/to/wrangler npm test` also runs them against the one for Cloudflare, on this computer.

## The messages

JSON over one WebSocket, `/listen` to start a session and `/listen?code=CODE` to join one or come back to it. `t` says what a message is. Times are milliseconds: `pos` in the song, `at` on the server's clock,
which each phone works out from its pings.

The first message is one of these three, with `v: 1`:

| | |
|---|---|
| `create {name}` | A new session; whoever starts it is its host. |
| `join {code, name}` | Into a session. Capitals, spaces and dashes in the code do not matter. |
| `resume {code, token}` | Back to one's place after the connection broke, for three minutes; for fifteen while nobody else is in the session. |

Answered with `welcome {code, you, token, members, locked, playback, queue, now}`, or `error {error, last: true}`: `no_session`, `full`,
`busy`, `version`, `hello`.

From a phone:

| | |
|---|---|
| `ping {at}` | Answered with `pong {at, now}`. |
| `track {track, pos, playing, queue, now?, at?}` | This song, and what follows it. `now`: it already sounds here, and need not stop if nobody else is listening. |
| `play {pos}`, `pause {pos}`, `seek {entry, pos}` | |
| `ready {seq}` | The song of that `playback` is loaded, and can start. |
| `advance {from, entry, pos, at}` | The song ran out here and the next one sounds. The first phone to say so counts. |
| `queue {base, items}` | What follows, changed from version `base`. |
| `away {on}` | This phone stands aside (a call), and is not waited for. |
| `leave` | |
| `locked {on}`, `remove {member}` | The host's: only they control what plays; someone has to go. |

From the server, to a phone it has not heard for a while: `ping`, which any message answers. And whenever it changes: `state {playback, now}`, `queue {queue}`, `members {members, locked}`; and `bye {reason}` at the end.

`playback` is `{seq, track, playing, starting, pos, at, by}`. While `starting`, every phone loads the song and is quiet; it then starts
at `at`, a moment ahead of now, for all of them. A song is `{entry, id, title, artist, art, ms, auto}`; `entry` names the row in the
queue, the same on every phone.

## Limits

8 people and 50 songs ahead in a session. It ends when the last one has left, or after 12 hours. Messages that are too long, too many or
make no sense are dropped, and whoever keeps sending them is disconnected.
