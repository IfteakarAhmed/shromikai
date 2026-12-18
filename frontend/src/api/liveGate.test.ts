import { afterEach, describe, expect, it } from 'vitest'
import { delay, http, HttpResponse } from 'msw'
import { server } from '../test/msw/server'
import { probeLiveStatus } from './liveGate'

/** FR-85, ADR-0037, R-12: the front door asks the backend once; only a plain "live: true" counts. */
describe('FR-85 probeLiveStatus', () => {
  afterEach(() => {
    server.resetHandlers()
  })

  it('FR-85 is live only when the answer says live is true', async () => {
    server.use(
      http.get('/api/v1/live-status', () =>
        HttpResponse.json({ live: true, mode: 'LIVE', reason: 'READY' }),
      ),
    )
    expect(await probeLiveStatus()).toEqual({ live: true })
  })

  it('FR-85 passes the reason of a backend that says it is not live', async () => {
    server.use(
      http.get('/api/v1/live-status', () =>
        HttpResponse.json({ live: false, mode: 'LIVE', reason: 'DAILY_CAP' }),
      ),
    )
    expect(await probeLiveStatus()).toEqual({ live: false, reason: 'DAILY_CAP' })
  })

  it('FR-85 asks for a fresh answer, never a cached one', async () => {
    let cache: string | null = null
    server.use(
      http.get('/api/v1/live-status', ({ request }) => {
        cache = request.headers.get('cache-control') ?? request.cache
        return HttpResponse.json({ live: true, mode: 'LIVE', reason: 'READY' })
      }),
    )
    await probeLiveStatus()
    expect(cache).toMatch(/no-store|no-cache/)
  })

  it.each([
    ['a network error', () => HttpResponse.error()],
    ['a 502 from the CDN', () => new HttpResponse('Bad gateway', { status: 502 })],
    ['a 504 from the CDN', () => new HttpResponse('Timeout', { status: 504 })],
    ['a 503 from the backend', () => HttpResponse.json({ status: 'DOWN' }, { status: 503 })],
    [
      'the single-page index (a missing rewrite)',
      () =>
        new HttpResponse('<!doctype html><title>x</title>', {
          headers: { 'Content-Type': 'text/html' },
        }),
    ],
    [
      'invalid JSON',
      () => new HttpResponse('{oops', { headers: { 'Content-Type': 'application/json' } }),
    ],
    ['a JSON array', () => HttpResponse.json([{ live: true }])],
    ['live as a string', () => HttpResponse.json({ live: 'true', mode: 'LIVE', reason: 'READY' })],
    ['live missing', () => HttpResponse.json({ mode: 'LIVE', reason: 'READY' })],
  ])('FR-85 falls back to the replay on %s', async (_name, answer) => {
    server.use(http.get('/api/v1/live-status', answer))
    expect(await probeLiveStatus()).toEqual({ live: false, reason: 'UNREACHABLE' })
  })

  it('FR-85 never lets an unknown reason through; the replay says it cannot be reached', async () => {
    server.use(
      http.get('/api/v1/live-status', () =>
        HttpResponse.json({ live: false, mode: 'LIVE', reason: '<script>alert(1)</script>' }),
      ),
    )
    expect(await probeLiveStatus()).toEqual({ live: false, reason: 'UNREACHABLE' })
  })

  it('FR-85 gives up after the timeout and shows the replay', async () => {
    server.use(
      http.get('/api/v1/live-status', async () => {
        await delay('infinite')
        return HttpResponse.json({ live: true, mode: 'LIVE', reason: 'READY' })
      }),
    )
    expect(await probeLiveStatus(50)).toEqual({ live: false, reason: 'UNREACHABLE' })
  })

  it('FR-85 never takes the visitor-chosen reason from the backend', async () => {
    server.use(
      http.get('/api/v1/live-status', () =>
        HttpResponse.json({ live: false, mode: 'LIVE', reason: 'USER_SWITCH' }),
      ),
    )
    expect(await probeLiveStatus()).toEqual({ live: false, reason: 'UNREACHABLE' })
  })
})
