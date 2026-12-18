import { act, render, screen, waitFor } from '@testing-library/react'
import { http, HttpResponse } from 'msw'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { I18nextProvider } from 'react-i18next'
import i18n from '../../i18n'
import {
  enterReplayFallback,
  isStaticReplay,
  leaveReplayFallback,
  replayFallbackReason,
} from '../../api/replay'
import { server } from '../../test/msw/server'
import { BootGate } from './BootGate'
import { StaticReplayBanner } from './StaticReplayBanner'

function app() {
  return (
    <I18nextProvider i18n={i18n}>
      <BootGate>
        <StaticReplayBanner />
        <p>the app</p>
      </BootGate>
    </I18nextProvider>
  )
}

function status(body: unknown, init?: ResponseInit) {
  server.use(
    http.get('/api/v1/live-status', () => HttpResponse.json(body as Record<string, unknown>, init)),
  )
}

describe('FR-85 BootGate (the front door of the Vercel build)', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('en')
    leaveReplayFallback()
    vi.stubEnv('VITE_LIVE_FALLBACK', '1')
  })
  afterEach(() => {
    leaveReplayFallback()
    vi.unstubAllEnvs()
  })

  it('FR-85 shows a short checking notice, then the live app when the backend is live', async () => {
    status({ live: true, mode: 'LIVE', reason: 'READY' })
    render(app())
    expect(screen.getByRole('status')).toHaveTextContent('Checking the live system')
    expect(await screen.findByText('the app')).toBeInTheDocument()
    expect(isStaticReplay()).toBe(false)
    expect(screen.queryByRole('note', { name: 'Recorded replay' })).toBeNull()
  })

  it.each([
    ['DAILY_CAP', "Today's live analysis allowance is used up"],
    ['WARMING_UP', 'The live system is starting up'],
    ['DEGRADED', 'The live system is not working right now'],
  ])('FR-85 shows the replay, labelled recorded, with the reason %s', async (reason, text) => {
    status({ live: false, mode: 'LIVE', reason })
    render(app())
    const banner = await screen.findByRole('note', { name: 'Recorded replay' })
    expect(banner).toHaveTextContent(/Recorded replay/i)
    expect(banner).toHaveTextContent(text)
    expect(isStaticReplay()).toBe(true)
    expect(replayFallbackReason()).toBe(reason)
  })

  it('FR-85 shows the replay when the backend cannot be reached, in Bangla too', async () => {
    await i18n.changeLanguage('bn')
    server.use(http.get('/api/v1/live-status', () => HttpResponse.error()))
    render(app())
    const banner = await screen.findByRole('note', { name: 'রেকর্ড করা রিপ্লে' })
    expect(banner).toHaveTextContent('রেকর্ড')
    expect(replayFallbackReason()).toBe('UNREACHABLE')
  })

  it('FR-85 without the fallback flag it does not probe and renders at once', async () => {
    vi.stubEnv('VITE_LIVE_FALLBACK', '')
    let asked = 0
    server.use(
      http.get('/api/v1/live-status', () => {
        asked += 1
        return HttpResponse.json({ live: true, mode: 'LIVE', reason: 'READY' })
      }),
    )
    render(app())
    expect(screen.getByText('the app')).toBeInTheDocument()
    await waitFor(() => {
      expect(asked).toBe(0)
    })
  })

  it('FR-85 the static build is always the replay and never probes', () => {
    vi.stubEnv('VITE_STATIC_REPLAY', '1')
    let asked = 0
    server.use(
      http.get('/api/v1/live-status', () => {
        asked += 1
        return HttpResponse.json({ live: true, mode: 'LIVE', reason: 'READY' })
      }),
    )
    render(app())
    expect(screen.getByText('the app')).toBeInTheDocument()
    expect(isStaticReplay()).toBe(true)
    expect(asked).toBe(0)
  })

  it('FR-85 redraws the whole app as the replay when the visitor switches after a failure', async () => {
    status({ live: true, mode: 'LIVE', reason: 'READY' })
    render(app())
    expect(await screen.findByText('the app')).toBeInTheDocument()
    expect(screen.queryByRole('note', { name: 'Recorded replay' })).toBeNull()

    act(() => {
      enterReplayFallback('USER_SWITCH')
    })

    const banner = await screen.findByRole('note', { name: 'Recorded replay' })
    expect(banner).toHaveTextContent('You chose the recorded replay')
    expect(banner).toHaveTextContent(/Recorded replay/i)
  })
})
