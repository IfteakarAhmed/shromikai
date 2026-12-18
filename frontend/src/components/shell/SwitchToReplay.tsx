import { useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { enterReplayFallback } from '../../api/replay'
import { Button } from '../ui/Button'
import { Icon } from '../ui/Icon'

/**
 * Offered after a failed live request: a clearly labelled way to the recorded replay, so a backend
 * that fails in the middle of a demo needs no reload. The replay says it is a recording (R-12).
 */
export function SwitchToReplay() {
  const { t } = useTranslation()
  const client = useQueryClient()
  return (
    <div className="mt-3 flex flex-col items-start gap-2">
      <p className="text-sm text-muted-foreground">{t('replay.switch.explain')}</p>
      <Button
        variant="outline"
        onClick={() => {
          // what the live system answered is forgotten; the replay answers from its files
          client.clear()
          enterReplayFallback('USER_SWITCH')
        }}
      >
        <Icon name="play" />
        {t('replay.switch.button')}
      </Button>
    </div>
  )
}
