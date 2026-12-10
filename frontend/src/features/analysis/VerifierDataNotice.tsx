import { useTranslation } from 'react-i18next'
import type { AnalysisResult } from '../../api/analyses'

/**
 * R-12: the free tier of the Gemini API lets Google use submitted content, so a result checked
 * through it is acceptable only for synthetic demo and evaluation contracts (ADR-0031). Shown near
 * the verification step; nothing is shown on the paid tier or when no Gemini verifier ran.
 */
export function VerifierDataNotice({ provenance }: { provenance: AnalysisResult['provenance'] }) {
  const { t } = useTranslation()
  if (provenance.verifierDataPolicy !== 'FREE_TIER') {
    return null
  }
  return (
    <p
      role="note"
      className="rounded-lg border border-uncertain/40 bg-uncertain/10 p-3 text-sm text-foreground"
    >
      {t('why.verifierDataNotice')}
    </p>
  )
}
