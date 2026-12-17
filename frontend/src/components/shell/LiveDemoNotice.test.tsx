import { render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { I18nextProvider } from 'react-i18next'
import i18n from '../../i18n'
import { enterReplayFallback, leaveReplayFallback } from '../../api/replay'
import { LiveDemoNotice } from './LiveDemoNotice'

function show() {
  return render(
    <I18nextProvider i18n={i18n}>
      <LiveDemoNotice />
    </I18nextProvider>,
  )
}

describe('FR-85 LiveDemoNotice', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('en')
    leaveReplayFallback()
  })
  afterEach(() => {
    leaveReplayFallback()
    vi.unstubAllEnvs()
  })

  it('FR-85 tells the visitor of the live demo to use synthetic contracts only, in both languages', async () => {
    vi.stubEnv('VITE_LIVE_FALLBACK', '1')
    show()
    expect(screen.getByRole('note')).toHaveTextContent('synthetic')
    expect(screen.getByRole('note')).toHaveTextContent('Do not upload a real contract')
    await i18n.changeLanguage('bn')
    const { container } = show()
    expect(container.textContent).toContain('কাল্পনিক')
  })

  it('FR-85 is not shown on the replay, in a build without the fallback, or in the static build', () => {
    vi.stubEnv('VITE_LIVE_FALLBACK', '1')
    enterReplayFallback('DAILY_CAP')
    expect(show().container).toBeEmptyDOMElement()
    leaveReplayFallback()
    vi.stubEnv('VITE_LIVE_FALLBACK', '')
    expect(show().container).toBeEmptyDOMElement()
    vi.stubEnv('VITE_STATIC_REPLAY', '1')
    expect(show().container).toBeEmptyDOMElement()
  })
})
