import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'

interface Rewrite {
  source: string
  destination: string
}
interface HeaderRule {
  source: string
  headers: { key: string; value: string }[]
}
const config = JSON.parse(readFileSync(resolve(process.cwd(), '../vercel.json'), 'utf8')) as {
  buildCommand: string
  outputDirectory: string
  rewrites: Rewrite[]
  headers: HeaderRule[]
}

/** FR-85, ADR-0037: the already submitted Vercel URL is the only front door. */
describe('FR-85 vercel.json', () => {
  it('FR-85 builds the live front door that falls back to the recorded replay', () => {
    expect(config.buildCommand).toContain('build:live')
    expect(config.outputDirectory).toBe('frontend/dist')
  })

  it('FR-85 sends /api/* to the Funnel address, before the single-page rewrite', () => {
    const api = config.rewrites.findIndex((r) => r.source === '/api/(.*)')
    const spa = config.rewrites.findIndex((r) => r.destination === '/index.html')
    expect(api).toBeGreaterThanOrEqual(0)
    expect(spa).toBeGreaterThan(api)
    expect(config.rewrites[api]?.destination).toBe('https://shromikai.tail1d4248.ts.net/api/$1')
  })

  it('FR-85 keeps the recorded files cacheable and sets no secret or token', () => {
    const replay = config.headers.find((h) => h.source === '/replay/(.*)')
    expect(replay?.headers[0]?.value).toContain('max-age=300')
    expect(JSON.stringify(config)).not.toMatch(/token|secret|password|api[_-]?key/i)
  })

  it('FR-85 never lets a shared cache keep an API answer', () => {
    const api = config.headers.find((h) => h.source === '/api/(.*)')
    expect(api?.headers).toContainEqual({ key: 'Cache-Control', value: 'no-store' })
  })
})
