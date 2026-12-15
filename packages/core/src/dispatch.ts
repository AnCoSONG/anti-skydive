import type { SkydiveDetectedError } from './error';
import { emitSkydive, SKYDIVE_EVENT } from './global';
import type { SkydiveMode } from './types';

export interface DispatchOptions {
  /** `'event'` (default): global handlers + a `skydive` CustomEvent on `window`.
   *  `'throw'`: global handlers, then the error is thrown.
   *  `'report'`: global handlers + `report` callback / `reportUrl` beacon, nothing thrown. */
  mode?: SkydiveMode;
  /** Local handler for this guard only, called after global handlers. */
  onDetect?: (error: SkydiveDetectedError) => void;
  /** Called in `'report'` mode. */
  report?: (error: SkydiveDetectedError) => void;
  /** In `'report'` mode, POST the error JSON here with `navigator.sendBeacon` (falls back to `fetch`). */
  reportUrl?: string;
}

/** Route a detection through global handlers and the configured mode. */
export function dispatchSkydive(error: SkydiveDetectedError, options: DispatchOptions = {}): void {
  const mode = options.mode ?? 'event';
  emitSkydive(error);
  options.onDetect?.(error);

  if (mode === 'throw') throw error;

  if (mode === 'event') {
    if (typeof window !== 'undefined' && typeof CustomEvent === 'function') {
      window.dispatchEvent(new CustomEvent(SKYDIVE_EVENT, { detail: error }));
    }
    return;
  }

  options.report?.(error);
  if (options.reportUrl) sendReport(options.reportUrl, error);
}

function sendReport(url: string, error: SkydiveDetectedError): void {
  const body = JSON.stringify(error);
  try {
    if (typeof navigator !== 'undefined' && typeof navigator.sendBeacon === 'function') {
      const blob = typeof Blob === 'function' ? new Blob([body], { type: 'application/json' }) : body;
      if (navigator.sendBeacon(url, blob)) return;
    }
    if (typeof fetch === 'function') {
      void fetch(url, {
        method: 'POST',
        body,
        keepalive: true,
        headers: { 'content-type': 'application/json' },
      }).catch(() => {});
    }
  } catch {
    // Reporting must never break the host app.
  }
}
