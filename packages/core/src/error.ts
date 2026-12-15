import type { Finding, InputKind, InputSample } from './types';

export const SKYDIVE_ERROR_CODE = 'SKYDIVE_DETECTED' as const;

export interface SkydiveErrorInit {
  findings: readonly Finding[];
  sample: InputSample;
  /** Free-form label identifying the guard (e.g. "checkout-form"). */
  source?: string;
}

/**
 * The single, global error raised whenever superhuman input is detected,
 * on every platform (Web, iOS `SkydiveDetectedError`, Android `SkydiveDetectedException`).
 */
export class SkydiveDetectedError extends Error {
  override readonly name = 'SkydiveDetectedError';
  readonly code = SKYDIVE_ERROR_CODE;
  /** Strongest finding. */
  readonly detector: string;
  readonly reason: string;
  readonly score: number;
  /** Estimated multiple of human speed (max over findings), if measurable. */
  readonly speedup: number | undefined;
  readonly kind: InputKind;
  readonly sample: InputSample;
  readonly findings: readonly Finding[];
  readonly source: string | undefined;
  readonly timestamp: number;

  constructor(init: SkydiveErrorInit) {
    const sorted = [...init.findings].sort((a, b) => b.score - a.score);
    const top = sorted[0] ?? { detector: 'unknown', reason: 'superhuman input', score: 1 };
    const speedups = sorted.map((f) => f.speedup).filter((s): s is number => typeof s === 'number');
    const speedup = speedups.length ? Math.max(...speedups) : undefined;
    super(
      `[anti-skydive] Superhuman ${init.sample.kind} input detected by "${top.detector}": ${top.reason}` +
        (speedup ? ` (~${speedup.toFixed(1)}x human speed)` : ''),
    );
    this.detector = top.detector;
    this.reason = top.reason;
    this.score = top.score;
    this.speedup = speedup;
    this.kind = init.sample.kind;
    this.sample = init.sample;
    this.findings = sorted;
    this.source = init.source;
    this.timestamp = Date.now();
    Object.setPrototypeOf(this, new.target.prototype);
  }

  /** JSON-safe payload, suitable for logging or `navigator.sendBeacon`. */
  toJSON(): Record<string, unknown> {
    return {
      name: this.name,
      code: this.code,
      message: this.message,
      detector: this.detector,
      reason: this.reason,
      score: this.score,
      speedup: this.speedup,
      kind: this.kind,
      source: this.source,
      timestamp: this.timestamp,
      findings: this.findings,
    };
  }
}

/** Cross-realm safe type guard (works across iframes and duplicated bundles). */
export function isSkydiveError(value: unknown): value is SkydiveDetectedError {
  return (
    value instanceof SkydiveDetectedError ||
    (typeof value === 'object' &&
      value !== null &&
      (value as { code?: unknown }).code === SKYDIVE_ERROR_CODE &&
      (value as { name?: unknown }).name === 'SkydiveDetectedError')
  );
}
