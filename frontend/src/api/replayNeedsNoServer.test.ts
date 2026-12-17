import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { http, HttpResponse } from 'msw'
import { server } from '../test/msw/server'
import {
  enterReplayFallback,
  isStaticReplay,
  leaveReplayFallback,
  replayBlob,
  replayRequest,
  resetReplaySession,
} from './replay'

/**
 * FR-85, ADR-0037 (b), R-12: whatever puts the front door into the replay, the replay itself needs
 * no server, no Ollama and no embeddings. Every request it makes is a file under replay/.
 */
describe('FR-85 the replay needs no server or Ollama', () => {
  const urls: string[] = []
  const listener = ({ request }: { request: Request }) => urls.push(request.url)

  beforeEach(() => {
    urls.length = 0
    resetReplaySession()
    enterReplayFallback('UNREACHABLE')
    server.events.on('request:start', listener)
    const json = (body: unknown) => () => HttpResponse.json(body as Record<string, unknown>)
    server.use(
      http.get(
        '/replay/meta.bn.json',
        json({ name: 'ShromikAI', recordedDemo: { side: 'WORKER' } }),
      ),
      http.get('/replay/login.worker.json', json({ accessToken: 'stub' })),
      http.get('/replay/analysis-accepted.json', json({ analysisId: 'a-1' })),
      http.get('/replay/analysis.bn.json', json({ analysisId: 'a-1', findings: [] })),
      http.get('/replay/trace.bn.json', json({ analysisId: 'a-1', events: [] })),
      http.get(
        '/replay/memo.bn.pdf',
        () =>
          new HttpResponse(new Uint8Array([0x25, 0x50, 0x44, 0x46]), {
            headers: { 'Content-Type': 'application/pdf' },
          }),
      ),
    )
  })
  afterEach(() => {
    server.events.removeListener('request:start', listener)
    leaveReplayFallback()
    vi.unstubAllEnvs()
  })

  it('FR-85 the fallback makes the app behave as the static replay', () => {
    expect(isStaticReplay()).toBe(true)
    leaveReplayFallback()
    expect(isStaticReplay()).toBe(false)
  })

  it('FR-85 the sample flow (meta, sign-in, analysis, trace, memo) reads only replay files', async () => {
    await replayRequest('GET', '/api/v1/meta', 'bn')
    await replayRequest('POST', '/api/v1/auth/demo/worker', 'bn')
    const form = new FormData()
    form.set('options', '{"sample":true}')
    await replayRequest('POST', '/api/v1/analyses', 'bn', form)
    await replayRequest('GET', '/api/v1/analyses/a-1', 'bn')
    await replayRequest('GET', '/api/v1/analyses/a-1/trace', 'bn')
    await replayBlob('/api/v1/memos/render', 'bn', { format: 'PDF' })

    expect(urls.length).toBeGreaterThanOrEqual(6)
    for (const url of urls) {
      expect(new URL(url).pathname, url).toMatch(/^\/replay\/[^/]+$/)
    }
  })

  it('FR-85 a request the files cannot answer is refused without a network call', async () => {
    const before = urls.length
    await expect(replayRequest('GET', '/api/v1/memos/whatever', 'bn')).rejects.toMatchObject({
      status: 501,
    })
    await expect(
      replayRequest(
        'POST',
        '/api/v1/analyses',
        'bn',
        (() => {
          const f = new FormData()
          f.set('text', 'a real contract')
          return f
        })(),
      ),
    ).rejects.toMatchObject({ status: 501 })
    expect(urls.length).toBe(before)
  })

  it('FR-85 the module has no path to the API, to Ollama or to an embedding service', () => {
    // the code, without its comments (which say in words what this test pins)
    const source = readFileSync(resolve(process.cwd(), 'src/api/replay.ts'), 'utf8')
      .replace(/\/\*[\s\S]*?\*\//g, '')
      .replace(/^\s*\/\/.*$/gm, '')
    expect(source).not.toMatch(/fetch\([^)]*\/api\//)
    expect(source).not.toMatch(/ollama|11434|11436|embed|bge-m3|live-status/i)
  })
})
