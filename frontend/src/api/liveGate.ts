import { BACKEND_REASONS, type ReplayReason } from './replay'

/** The result of asking the backend whether the live system may be used. */
export type LiveProbe = { live: true } | { live: false; reason: ReplayReason }

const BASE: string = import.meta.env.VITE_API_BASE ?? ''
const UNREACHABLE: LiveProbe = { live: false, reason: 'UNREACHABLE' }

function isReason(value: unknown): value is ReplayReason {
  return typeof value === 'string' && (BACKEND_REASONS as readonly string[]).includes(value)
}

/**
 * Asks GET /api/v1/live-status once (ADR-0037, R-12). Only a JSON object whose {@code live} is the
 * boolean true counts as live; a network error, a timeout, a CDN error page, the single-page index
 * served by a missing rewrite, invalid JSON or an unknown reason all show the labelled replay.
 */
export async function probeLiveStatus(timeoutMs = 4000): Promise<LiveProbe> {
  const controller = new AbortController()
  const timer = setTimeout(() => {
    controller.abort()
  }, timeoutMs)
  try {
    const response = await fetch(`${BASE}/api/v1/live-status`, {
      cache: 'no-store',
      credentials: 'omit',
      headers: { Accept: 'application/json' },
      signal: controller.signal,
    })
    if (!response.ok) {
      return UNREACHABLE
    }
    const body: unknown = await response.json()
    if (typeof body !== 'object' || body === null || Array.isArray(body)) {
      return UNREACHABLE
    }
    const status = body as { live?: unknown; reason?: unknown }
    if (status.live === true) {
      return { live: true }
    }
    if (status.live === false && isReason(status.reason)) {
      return { live: false, reason: status.reason }
    }
    return UNREACHABLE
  } catch {
    return UNREACHABLE
  } finally {
    clearTimeout(timer)
  }
}
