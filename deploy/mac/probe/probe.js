// Rehearsal probes (ADR-0037), started only with the compose profile "probe". They answer the
// questions the Vercel rewrite and Tailscale Funnel leave open: which headers arrive, does a stream
// stay open, how long may the first byte take, how large may a body be. Nothing here touches the
// backend, a model or a secret; it is removed from the compose file's default start.
'use strict'
const http = require('node:http')

const PREFIX = '/api/__probe/'

function json(res, status, body) {
  res.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
  res.end(JSON.stringify(body))
}

http
  .createServer((req, res) => {
    const url = new URL(req.url, 'http://probe')
    const route = url.pathname.startsWith(PREFIX) ? url.pathname.slice(PREFIX.length) : ''
    if (route === 'headers') {
      // The caller sees only its own request as the edge received it.
      const wanted = ['x-forwarded-for', 'x-vercel-forwarded-for', 'x-real-ip', 'x-forwarded-proto', 'x-forwarded-host', 'host', 'forwarded', 'via']
      const seen = {}
      for (const name of wanted) if (req.headers[name] !== undefined) seen[name] = req.headers[name]
      return json(res, 200, { peer: req.socket.remoteAddress, headers: seen })
    }
    if (route === 'sse') {
      const seconds = Math.min(Number(url.searchParams.get('seconds') ?? 200), 600)
      const every = Math.max(Number(url.searchParams.get('every') ?? 5), 1)
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-store' })
      res.write(': open\n\n')
      const started = Date.now()
      let n = 0
      const timer = setInterval(() => {
        n += 1
        const elapsed = Math.round((Date.now() - started) / 1000)
        res.write(`id: ${n}\nevent: tick\ndata: {"n":${n},"elapsedSeconds":${elapsed}}\n\n`)
        if (elapsed >= seconds) {
          clearInterval(timer)
          res.end()
        }
      }, every * 1000)
      req.on('close', () => clearInterval(timer))
      return undefined
    }
    if (route === 'delay') {
      const seconds = Math.min(Number(url.searchParams.get('s') ?? 1), 300)
      setTimeout(() => json(res, 200, { waitedSeconds: seconds }), seconds * 1000)
      return undefined
    }
    if (route === 'size' && req.method === 'POST') {
      let received = 0
      req.on('data', (chunk) => (received += chunk.length))
      req.on('end', () => json(res, 200, { received }))
      return undefined
    }
    if (route === 'blob') {
      const mb = Math.min(Number(url.searchParams.get('mb') ?? 1), 20)
      res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store', 'Content-Length': mb * 1024 * 1024 })
      const chunk = Buffer.alloc(64 * 1024, 0x61)
      let left = mb * 1024 * 1024
      const write = () => {
        while (left > 0) {
          const part = left >= chunk.length ? chunk : chunk.subarray(0, left)
          left -= part.length
          if (!res.write(part)) return res.once('drain', write)
        }
        return res.end()
      }
      return write()
    }
    return json(res, 404, { error: 'unknown probe' })
  })
  .listen(3000, '0.0.0.0')
