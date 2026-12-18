import { Fragment, useEffect, useState, useSyncExternalStore, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { probeLiveStatus } from '../../api/liveGate'
import {
  enterReplayFallback,
  isLiveFallbackBuild,
  replayEpoch,
  subscribeReplay,
} from '../../api/replay'

type Decision = 'probing' | 'decided'

/**
 * The front door of the Vercel build (VITE_LIVE_FALLBACK=1, ADR-0037): before anything else is drawn
 * it asks the backend once whether the live system may be used. If not, the app starts in the
 * recorded replay (labelled "recorded", R-12) and never calls the backend again. Other builds draw
 * their children at once, without a probe.
 */
export function BootGate({ children }: { children: ReactNode }) {
  const { t } = useTranslation()
  const gated = isLiveFallbackBuild()
  // entering the replay later (the visitor's switch after a failed request) redraws everything
  const epoch = useSyncExternalStore(subscribeReplay, replayEpoch)
  const [decision, setDecision] = useState<Decision>(gated ? 'probing' : 'decided')

  useEffect(() => {
    if (!gated) {
      return
    }
    let cancelled = false
    void probeLiveStatus().then((probe) => {
      if (cancelled) {
        return
      }
      if (!probe.live) {
        enterReplayFallback(probe.reason)
      }
      setDecision('decided')
    })
    return () => {
      cancelled = true
    }
  }, [gated])

  if (decision === 'probing') {
    return (
      <div role="status" className="flex min-h-dvh items-center justify-center p-6 text-center">
        {t('boot.checking')}
      </div>
    )
  }
  return <Fragment key={epoch}>{children}</Fragment>
}
