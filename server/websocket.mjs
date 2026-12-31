// The few parts of RFC 6455 a session needs: text frames, ping, pong and close, with no package to install or keep up to date.
import { createHash } from 'node:crypto'

const GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11'

/** Says [last] and closes, whether or not the other side does so too. */
export function hangUp(stream, last) {
  stream.on('error', () => stream.destroy())
  stream.end(last)
  setTimeout(() => stream.destroy(), 2000).unref()
}

/** Answers an upgrade request and calls back with a [Socket], or closes the connection when it is not a WebSocket's. */
export function accept(request, stream, head, { maxBytes = 65536 } = {}) {
  const key = request.headers['sec-websocket-key']
  if ((request.headers.upgrade || '').toLowerCase() !== 'websocket' || !key || request.headers['sec-websocket-version'] !== '13') {
    hangUp(stream, 'HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n')
    return null
  }
  const answer = createHash('sha1').update(key + GUID).digest('base64')
  stream.write(`HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${answer}\r\n\r\n`)
  return new Socket(stream, head, maxBytes)
}

export class Socket {
  onText = () => {}
  onClose = () => {}
  /** Whether the other side has said anything since the last [ping]. */
  alive = true

  #stream
  #max
  #buffer
  #parts = []
  #partBytes = 0
  #open = true

  constructor(stream, head, maxBytes) {
    this.#stream = stream
    this.#max = maxBytes
    this.#buffer = head?.length ? Buffer.from(head) : Buffer.alloc(0)
    stream.setNoDelay(true)
    stream.setTimeout(0)
    stream.on('data', (chunk) => {
      if (!this.#open) return
      this.#buffer = this.#buffer.length ? Buffer.concat([this.#buffer, chunk]) : chunk
      this.#read()
    })
    stream.on('close', () => this.#gone())
    stream.on('error', () => stream.destroy())
    if (this.#buffer.length) queueMicrotask(() => this.#read())
  }

  get open() { return this.#open }

  /** False when the other side reads so slowly that it is given up on. */
  send(text) {
    if (!this.#open) return false
    this.#frame(1, Buffer.from(text))
    if (this.#stream.writableLength > 1 << 20) { this.#stream.destroy(); return false }
    return true
  }

  ping() { if (this.#open) this.#frame(9, Buffer.alloc(0)) }

  close(code = 1000) {
    if (!this.#open) return
    const body = Buffer.alloc(2)
    body.writeUInt16BE(code)
    this.#frame(8, body)
    hangUp(this.#stream)
    this.#gone()
  }

  #gone() {
    if (!this.#open) return
    this.#open = false
    this.#buffer = Buffer.alloc(0)
    this.#parts = []
    this.onClose()
  }

  #frame(opcode, body) {
    let head
    if (body.length < 126) head = Buffer.from([0x80 | opcode, body.length])
    else if (body.length < 65536) { head = Buffer.alloc(4); head[0] = 0x80 | opcode; head[1] = 126; head.writeUInt16BE(body.length, 2) }
    else { head = Buffer.alloc(10); head[0] = 0x80 | opcode; head[1] = 127; head.writeBigUInt64BE(BigInt(body.length), 2) }
    this.#stream.write(Buffer.concat([head, body]))
  }

  #read() {
    while (this.#open) {
      const b = this.#buffer
      if (b.length < 2) return
      const opcode = b[0] & 15
      let length = b[1] & 127
      let at = 2
      // No extension was agreed to, and a client always masks.
      if ((b[0] & 0x70) !== 0 || (b[1] & 128) === 0) return this.close(1002)
      if (length === 126) { if (b.length < 4) return; length = b.readUInt16BE(2); at = 4 }
      else if (length === 127) { if (b.length < 10) return; const long = b.readBigUInt64BE(2); if (long > BigInt(this.#max)) return this.close(1009); length = Number(long); at = 10 }
      if (length + this.#partBytes > this.#max) return this.close(1009)
      if (b.length < at + 4 + length) return
      const mask = b.subarray(at, at + 4)
      const body = Buffer.from(b.subarray(at + 4, at + 4 + length))
      for (let i = 0; i < body.length; i++) body[i] ^= mask[i & 3]
      this.#buffer = b.subarray(at + 4 + length)
      this.alive = true
      const last = (b[0] & 128) !== 0
      if (opcode === 8) return this.close(1000)
      if (opcode === 9) { this.#frame(10, body); continue }
      if (opcode === 10) continue
      if (opcode !== 1 && opcode !== 0) return this.close(1003)
      // A message starts with its kind and goes on with 0; anything else is out of order.
      if ((opcode === 0) !== this.#parts.length > 0) return this.close(1002)
      this.#parts.push(body)
      this.#partBytes += body.length
      if (!last) continue
      const text = Buffer.concat(this.#parts).toString('utf8')
      this.#parts = []
      this.#partBytes = 0
      this.onText(text)
    }
  }
}
