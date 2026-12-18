import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient } from '@tanstack/react-query'
import { render } from '@testing-library/react'
import { QueryClientProvider } from '@tanstack/react-query'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import i18n from '../../i18n'
import { isStaticReplay, leaveReplayFallback, replayFallbackReason } from '../../api/replay'
import { SwitchToReplay } from './SwitchToReplay'

describe('FR-85 SwitchToReplay', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('en')
    leaveReplayFallback()
  })
  afterEach(() => {
    leaveReplayFallback()
  })

  it('FR-85 says it is a recording, and switches the app to the replay and forgets live data', async () => {
    const client = new QueryClient()
    client.setQueryData(['meta'], { live: 'stale' })
    render(
      <QueryClientProvider client={client}>
        <SwitchToReplay />
      </QueryClientProvider>,
    )
    expect(screen.getByText(/it is a recording, not a live analysis/i)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Switch to the recorded replay' }))

    expect(isStaticReplay()).toBe(true)
    expect(replayFallbackReason()).toBe('USER_SWITCH')
    expect(client.getQueryData(['meta'])).toBeUndefined()
  })

  it('FR-85 is labelled recorded in Bangla too', async () => {
    await i18n.changeLanguage('bn')
    render(
      <QueryClientProvider client={new QueryClient()}>
        <SwitchToReplay />
      </QueryClientProvider>,
    )
    expect(screen.getByRole('button')).toHaveTextContent('রেকর্ড করা রিপ্লে')
  })
})
