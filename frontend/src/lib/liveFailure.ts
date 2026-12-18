import { ApiError, NetworkError } from '../api/errors'
import { isLiveFallbackBuild, isStaticReplay } from '../api/replay'
import { UploadRejected } from './upload'

/**
 * Whether a failed request means the live system is failing, as opposed to the visitor's own mistake
 * (a quota, a validation, a file that is too large): no answer at all, a 5xx, or an upload the
 * proxies in front refused. Only then, and only in the live build, the visitor is offered the
 * recorded replay (ADR-0037, R-12).
 */
export function isLiveFailure(error: unknown): boolean {
  if (!isLiveFallbackBuild() || isStaticReplay()) {
    return false
  }
  if (error instanceof NetworkError) {
    return true
  }
  if (error instanceof UploadRejected) {
    return error.problem === 'refused'
  }
  return error instanceof ApiError && error.status >= 500
}
