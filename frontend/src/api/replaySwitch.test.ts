import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  enterReplayFallback,
  isStaticReplay,
  leaveReplayFallback,
  replayEpoch,
  replayFallbackReason,
  subscribeReplay,
} from './replay'

describe('FR-85 the replay switch is observable', () => {
  afterEach(() => {
    leaveReplayFallback()
  })

  it('FR-85 tells subscribers when the app enters or leaves the replay, and counts the changes', () => {
    const listener = vi.fn()
    const unsubscribe = subscribeReplay(listener)
    const before = replayEpoch()

    enterReplayFallback('USER_SWITCH')
    expect(isStaticReplay()).toBe(true)
    expect(replayFallbackReason()).toBe('USER_SWITCH')
    expect(replayEpoch()).toBe(before + 1)
    expect(listener).toHaveBeenCalledTimes(1)

    leaveReplayFallback()
    expect(replayEpoch()).toBe(before + 2)
    unsubscribe()
    enterReplayFallback('DEGRADED')
    expect(listener).toHaveBeenCalledTimes(2)
  })
})
