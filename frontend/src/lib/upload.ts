/**
 * What the upload form accepts (api.md §4.1, FR-69): one PDF, one to fifteen JPEG or PNG photos,
 * or 200 to 60,000 characters of text, within 10 MB. The API checks the real file type again by its
 * magic bytes; these checks give the reader an answer before anything is sent.
 */

import { isLiveFallbackBuild } from '../api/replay'

export const MAX_BYTES = 10 * 1024 * 1024
/**
 * The most a request may carry through the Vercel rewrite of the live build (ADR-0037). Probe of
 * 18 Dec 2026 through Vercel: 256 KB and 512 KB passed 8 of 8 times each, 1 MB 7 of 9, 1.5 MB 2 of 6
 * and 2 to 4 MB about half the time; larger bodies were answered with a 502 by Vercel's router
 * (ROUTER_EXTERNAL_TARGET_CONNECTION_ERROR), while the same sizes up to 10 MB passed directly on the
 * Funnel. The form refuses above the limit with a clear message instead. The 5,000-character text
 * limit makes a contract of about two pages, so 512 KB is enough. Other builds keep the 10 MB of the API.
 */
export const LIVE_MAX_BYTES = 512 * 1024
export const MAX_IMAGES = 15
export const MIN_TEXT = 200
export const MAX_TEXT = 60_000

export type UploadError =
  | 'noInput'
  | 'tooLarge'
  | 'refused'
  | 'unsupportedType'
  | 'tooManyImages'
  | 'textTooShort'
  | 'textTooLong'

/** An upload the form refuses after the files were prepared, or that the proxies in front refused. */
export class UploadRejected extends Error {
  readonly problem: UploadError

  constructor(problem: UploadError) {
    super(problem)
    this.name = 'UploadRejected'
    this.problem = problem
  }
}

/** The size limit of an upload in this build, in bytes. */
export function uploadLimitBytes(): number {
  return isLiveFallbackBuild() ? LIVE_MAX_BYTES : MAX_BYTES
}

export type FileKind = 'pdf' | 'image' | 'text' | 'unsupported'

function extension(name: string): string {
  const dot = name.lastIndexOf('.')
  return dot < 0 ? '' : name.slice(dot + 1).toLowerCase()
}

/** The kind of a file by its type, or by its extension when the browser gives no type. */
export function classifyFile(file: Pick<File, 'name' | 'type'>): FileKind {
  const type = file.type.toLowerCase()
  const ext = extension(file.name)
  if (type === 'application/pdf' || (type === '' && ext === 'pdf')) {
    return 'pdf'
  }
  if (type === 'image/jpeg' || type === 'image/png') {
    return 'image'
  }
  if (type === '' && (ext === 'jpg' || ext === 'jpeg' || ext === 'png')) {
    return 'image'
  }
  if (
    type === 'text/plain' ||
    type === 'text/markdown' ||
    (type === '' && ['txt', 'md'].includes(ext))
  ) {
    return 'text'
  }
  return 'unsupported'
}

export function validatePdf(file: Pick<File, 'name' | 'type' | 'size'>): UploadError | null {
  if (classifyFile(file) !== 'pdf') {
    return 'unsupportedType'
  }
  return file.size > uploadLimitBytes() ? 'tooLarge' : null
}

/** Count and type of the chosen photos; their size is judged after they are made smaller. */
export function validateImages(
  files: readonly Pick<File, 'name' | 'type' | 'size'>[],
): UploadError | null {
  if (files.length === 0) {
    return 'noInput'
  }
  if (files.length > MAX_IMAGES) {
    return 'tooManyImages'
  }
  return files.some((file) => classifyFile(file) !== 'image') ? 'unsupportedType' : null
}

/** The size of the photos that will really be sent (after downscaling), against this build's limit. */
export function validateImagesSize(files: readonly Pick<File, 'size'>[]): UploadError | null {
  return files.reduce((sum, file) => sum + file.size, 0) > uploadLimitBytes() ? 'tooLarge' : null
}

export function validateText(text: string): UploadError | null {
  const length = text.trim().length
  if (length === 0) {
    return 'noInput'
  }
  if (length < MIN_TEXT) {
    return 'textTooShort'
  }
  return length > MAX_TEXT ? 'textTooLong' : null
}
