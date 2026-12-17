import { useTranslation } from 'react-i18next'
import { isLiveFallbackBuild, isStaticReplay } from '../../api/replay'
import { Icon } from '../ui/Icon'

/**
 * Shown on every page of the live demo (the Vercel build while the backend is live): only synthetic
 * contracts, never a real one. Not shown on the replay, which accepts no document at all.
 */
export function LiveDemoNotice() {
  const { t } = useTranslation()
  if (!isLiveFallbackBuild() || isStaticReplay()) {
    return null
  }
  return (
    <div
      role="note"
      aria-label={t('liveNotice.label')}
      className="relative z-10 bg-background text-sm"
    >
      <div className="border-b border-uncertain/30 bg-uncertain/10">
        <p className="mx-auto flex max-w-6xl items-start gap-2 px-(--gutter) py-2">
          <Icon name="info" className="mt-1 shrink-0 text-uncertain" />
          <span>{t('liveNotice.text')}</span>
        </p>
      </div>
    </div>
  )
}
