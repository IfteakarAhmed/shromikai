import { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { warningText } from '../../lib/warnings'
import type { AnalysisResult, RiskFinding } from '../../api/analyses'
import type { CitationGroup } from '../../lib/citations'
import { Badge } from '../../components/ui/Badge'
import { GlassCard } from '../../components/ui/GlassCard'
import { Icon } from '../../components/ui/Icon'
import { LinkButton } from '../../components/ui/Button'
import { isStaticReplay } from '../../api/replay'
import { Disclaimer } from '../../components/ui/Disclaimer'
import { RiskCard } from '../../components/result/RiskCard'
import { clauseNumbers } from '../../lib/clauses'
import { SealMoment } from '../../components/result/SealMoment'
import { DisplayText } from '../../components/ui/DisplayText'
import {
  bigProblemCount,
  nextSteps,
  verificationFinished,
  type NextStep,
} from '../../lib/resultSummary'
import { SeverityTag, type Severity } from '../../components/result/SeverityTag'
import { VerificationLegend } from '../../components/result/VerificationLegend'
import { sortFindings } from '../../lib/findings'
import { formatNumber } from '../../lib/format'
import type { Language } from '../../i18n'
import { Tabs } from '../../components/ui/Tabs'
import { rememberTicketCode } from '../../state/ticketCodes'
import { CitationSheet } from './CitationSheet'
import { DutiesView } from './DutiesView'
import { MemoView } from './MemoView'
import { RedlineView } from './RedlineView'
import { VerifierDataNotice } from './VerifierDataNotice'
import { WhySheet } from './WhySheet'

const SEVERITIES: readonly Severity[] = ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW']

const STEP_ICONS = {
  proposals: 'file',
  review: 'help',
  duties: 'list',
  memo: 'printer',
} as const

/** Where a next step leads: a tab of this result, or the review ticket. */
function stepTarget(step: NextStep): string {
  switch (step.id) {
    case 'review':
      return `/app/tickets/${step.ticketId}`
    case 'proposals':
    case 'duties':
    case 'memo':
      return `?tab=${step.id}`
  }
}

interface ResultsViewProps {
  result: AnalysisResult
}

/**
 * The result: a summary by severity and the uncertain count, one card per risk, the legend of the
 * two verification marks, how it was made and the disclaimer (FR-70, FR-77). Nothing here is
 * computed from anything but the API response.
 */
export function ResultsView({ result }: ResultsViewProps) {
  const { t, i18n } = useTranslation()
  const language: Language = i18n.language === 'en' ? 'en' : 'bn'
  const [citation, setCitation] = useState<CitationGroup | null>(null)
  const [why, setWhy] = useState<RiskFinding | null>(null)
  // Ticked duties live here, in memory, so they survive a change of tab but not the page (R-02).
  const [doneDuties, setDoneDuties] = useState<ReadonlySet<string>>(new Set())
  const [params, setParams] = useSearchParams()
  const requested = params.get('tab')
  const tab = ['risks', 'proposals', 'duties', 'memo'].includes(requested ?? '')
    ? (requested ?? 'risks')
    : 'risks'
  // The ticket's secret code is shown once, with the result; keep it for this page load only.
  if (result.reviewTicket !== null) {
    rememberTicketCode(result.reviewTicket.ticketId, result.reviewTicket.token)
  }
  const findings = sortFindings(result.findings)
  const { summary } = result
  const n = (value: number) => formatNumber(value, language)
  const big = bigProblemCount(summary)
  const steps = nextSteps(result)
  // Compare needs a live server: the static replay leaves its buttons out (FR-85).
  const replay = isStaticReplay()

  return (
    <div className="mx-auto max-w-6xl px-(--gutter) pb-28 pt-8 lg:pb-12">
      <header className="parallax flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-3xl font-bold">{t('results.title')}</h1>
          <div className="mt-2 flex flex-wrap items-center gap-2">
            {result.input.sample && <Badge tone="neutral">{t('results.sampleLabel')}</Badge>}
            {result.provenance.recorded && <Badge tone="uncertain">{t('common.recorded')}</Badge>}
          </div>
        </div>
        <div className="hidden lg:block">
          <div className="flex gap-2">
            {!replay && (
              <LinkButton to="/app/compare" variant="outline">
                <Icon name="columns" />
                {t('results.compare')}
              </LinkButton>
            )}
            <LinkButton to="/app">
              <Icon name="upload" />
              {t('results.newAnalysis')}
            </LinkButton>
          </div>
        </div>
      </header>

      <section
        aria-labelledby="plain-summary"
        className="mt-6 grid items-center gap-6 lg:grid-cols-[1fr_auto]"
      >
        <div>
          <h2 id="plain-summary" className="text-3xl leading-tight sm:text-4xl">
            <DisplayText
              text={
                big > 0 ? t('results.summary.big', { count: n(big) }) : t('results.summary.noBig')
              }
            />
          </h2>
          <p className="mt-2 text-muted-foreground">
            {t('results.summary.meaning', {
              critical: t('severity.critical'),
              high: t('severity.high'),
            })}
          </p>
          <p className="mt-1">
            {t('results.summary.total', { count: n(result.findings.length) })}{' '}
            {summary.uncertainFindings > 0 &&
              t('results.summary.uncertain', { count: n(summary.uncertainFindings) })}
          </p>
        </div>
        {verificationFinished(result) && (
          <SealMoment verified={summary.verifiedFindings} uncertain={summary.uncertainFindings} />
        )}
      </section>

      <section aria-labelledby="next-title" className="mt-8">
        <h2 id="next-title" className="text-2xl">
          {t('results.next.title')}
        </h2>
        <ol className="mt-4 grid gap-3 md:grid-cols-2">
          {steps.map((step) => (
            <GlassCard as="li" interactive key={step.id}>
              <Link
                to={stepTarget(step)}
                onClick={() => {
                  if (step.id !== 'review') {
                    document.getElementById('results-tabs')?.scrollIntoView({ block: 'start' })
                  }
                }}
                className="flex min-h-14 items-center gap-3 rounded-2xl px-4 py-3 font-semibold"
              >
                <span className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-primary/15 text-primary">
                  <Icon name={STEP_ICONS[step.id]} />
                </span>
                <span className="flex-1">
                  {step.id === 'memo'
                    ? t('results.next.memo')
                    : t(`results.next.${step.id}`, { count: n(step.count) })}
                </span>
                <Icon name="arrowRight" className="shrink-0 text-muted-foreground" />
              </Link>
            </GlassCard>
          ))}
        </ol>
        <p className="mt-3 text-sm text-muted-foreground">{t('results.next.note')}</p>
      </section>

      <section aria-labelledby="summary-heading" className="mt-8">
        <h2 id="summary-heading" className="sr-only">
          {t('results.summaryTitle')}
        </h2>
        <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
          <GlassCard className="p-4">
            <p className="text-sm text-muted-foreground">{t('results.total')}</p>
            <p className="text-3xl font-bold" data-testid="total-findings">
              {n(result.findings.length)}
            </p>
          </GlassCard>
          <GlassCard className="border-uncertain/40 p-4">
            <p className="text-sm text-muted-foreground">{t('results.uncertain')}</p>
            <p className="text-3xl font-bold text-uncertain" data-testid="uncertain-findings">
              {n(summary.uncertainFindings)}
            </p>
          </GlassCard>
          <GlassCard className="p-4">
            <p className="text-sm text-muted-foreground">{t('results.verifiedCitations')}</p>
            <p className="text-3xl font-bold text-verified">{n(summary.verifiedCitations)}</p>
          </GlassCard>
          <GlassCard className="p-4">
            <p className="text-sm text-muted-foreground">{t('results.nonObvious')}</p>
            <p className="text-3xl font-bold">{n(summary.nonObviousFindings)}</p>
          </GlassCard>
        </div>
        <ul className="mt-3 flex flex-wrap items-center gap-2" aria-label={t('severity.label')}>
          {SEVERITIES.map((severity) => (
            <li key={severity} className="flex items-center gap-1.5">
              <SeverityTag severity={severity} />
              <span className="font-bold">{n(summary.findingsBySeverity[severity])}</span>
            </li>
          ))}
        </ul>
        {summary.overallSeverity === null && (
          <p className="mt-3 text-muted-foreground">{t('results.none')}</p>
        )}
        {summary.coverageNote !== null && (
          <p role="note" className="mt-3 rounded-lg border border-border px-4 py-3">
            <strong>{t('results.coverage')}: </strong>
            {summary.coverageNote}
          </p>
        )}
      </section>

      <div className="mt-6">
        <VerificationLegend />
      </div>

      <div id="results-tabs" className="mt-8 scroll-mt-28">
        <Tabs
          idPrefix="results"
          label={t('tabs.label')}
          value={tab}
          onChange={(id) => {
            setParams(id === 'risks' ? {} : { tab: id }, { replace: true })
          }}
          items={[
            {
              id: 'risks',
              label: t('tabs.risks'),
              panel: (
                <div>
                  <section aria-labelledby="findings-heading">
                    <div className="flex flex-wrap items-baseline justify-between gap-2">
                      <h2 id="findings-heading" className="text-2xl font-bold">
                        {t('results.findingsTitle')}
                      </h2>
                      <p className="text-muted-foreground">
                        {t('results.findingsCount', { count: n(findings.length) })} ·{' '}
                        {t('results.sortNote')}
                      </p>
                    </div>
                    <ul className="mt-4 grid gap-4">
                      {findings.map((finding: RiskFinding) => (
                        <li key={finding.id}>
                          <RiskCard
                            finding={finding}
                            language={result.outputLanguage}
                            clauseNumbers={clauseNumbers(result.clauses)}
                            onOpenCitation={(c) => {
                              setCitation(c)
                            }}
                            onOpenWhy={(f) => {
                              setWhy(f)
                            }}
                            onOpenProposal={() => {
                              setParams({ tab: 'proposals' }, { replace: true })
                            }}
                            ticketHref={
                              result.reviewTicket === null
                                ? undefined
                                : `/app/tickets/${result.reviewTicket.ticketId}`
                            }
                          />
                        </li>
                      ))}
                    </ul>
                  </section>

                  {result.warnings.length > 0 && (
                    <section aria-labelledby="warnings-heading" className="mt-8">
                      <h2 id="warnings-heading" className="text-xl font-bold">
                        {t('results.warnings')}
                      </h2>
                      <ul className="mt-3 space-y-2">
                        {result.warnings.map((warning) => (
                          <li
                            key={warning.code}
                            className="rounded-lg border border-uncertain/30 bg-uncertain/5 px-4 py-3"
                          >
                            {warningText(t, warning)}
                          </li>
                        ))}
                      </ul>
                    </section>
                  )}
                </div>
              ),
            },
            {
              id: 'proposals',
              label: t('tabs.proposals'),
              panel: <RedlineView result={result} onOpenCitation={setCitation} />,
            },
            {
              id: 'duties',
              label: t('tabs.duties'),
              panel: (
                <DutiesView
                  result={result}
                  done={doneDuties}
                  onToggle={(id) => {
                    setDoneDuties((current) => {
                      const next = new Set(current)
                      if (!next.delete(id)) {
                        next.add(id)
                      }
                      return next
                    })
                  }}
                  onOpenCitation={setCitation}
                />
              ),
            },
            { id: 'memo', label: t('tabs.memo'), panel: <MemoView result={result} /> },
          ]}
        />
      </div>

      <section aria-labelledby="method-heading" className="mt-8">
        <GlassCard depth="still" className="p-5">
          <details>
            <summary
              id="method-heading"
              className="flex min-h-11 cursor-pointer items-center gap-2 text-lg font-bold"
            >
              <Icon name="info" />
              {t('results.method')}
            </summary>
            <dl className="mt-4 grid gap-x-6 gap-y-3 sm:grid-cols-[max-content_1fr]">
              <dt className="text-muted-foreground">{t('results.methodModels')}</dt>
              <dd>
                <ul>
                  {Object.entries(result.provenance.models).map(([role, model]) => (
                    <li key={role}>
                      <span className="text-muted-foreground">{role}:</span> {model}
                    </li>
                  ))}
                </ul>
              </dd>
              <dt className="text-muted-foreground">{t('results.methodPrompts')}</dt>
              <dd>
                {Object.entries(result.provenance.promptVersions)
                  .map(([prompt, version]) => `${prompt} v${version}`)
                  .join(', ')}
              </dd>
              <dt className="text-muted-foreground">{t('results.methodCorpus')}</dt>
              <dd>{result.provenance.corpusRelease}</dd>
              <dt className="text-muted-foreground">{t('results.methodIndependence')}</dt>
              <dd>{t(`results.independence.${result.provenance.verifierIndependence}`)}</dd>
            </dl>
            <div className="mt-4">
              <VerifierDataNotice provenance={result.provenance} />
            </div>
            {result.provenance.recorded && (
              <p className="mt-4 text-muted-foreground">
                {t('results.recordedNote', { label: t('common.recorded') })}
              </p>
            )}
          </details>
        </GlassCard>
      </section>

      <div className="mt-8">
        <Disclaimer text={result.disclaimer} />
      </div>

      <div className="fixed inset-x-0 bottom-0 z-20 border-t border-border bg-background/95 p-3 backdrop-blur lg:hidden">
        <div className="mx-auto max-w-6xl">
          <div className="flex gap-2">
            {!replay && (
              <LinkButton to="/app/compare" variant="outline" className="flex-1">
                <Icon name="columns" />
                {t('results.compareShort')}
              </LinkButton>
            )}
            <LinkButton to="/app" className="flex-1">
              <Icon name="upload" />
              {t('results.newAnalysis')}
            </LinkButton>
          </div>
        </div>
      </div>

      <WhySheet
        finding={why}
        result={result}
        onClose={() => {
          setWhy(null)
        }}
      />
      <CitationSheet
        group={citation}
        onClose={() => {
          setCitation(null)
        }}
      />
    </div>
  )
}
