/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_API_BASE?: string
  /** '1' builds the static recorded replay: no server, the exported files answer (ADR-0027). */
  readonly VITE_STATIC_REPLAY?: string
  /** '1' builds the live front door: it probes /api/v1/live-status and falls back to the replay (ADR-0037). */
  readonly VITE_LIVE_FALLBACK?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
