import { defaultDetectors, DEFAULT_MAX_SPEEDUP, type SpeedOptions } from './detectors';
import { SkydiveDetectedError } from './error';
import type { DetectionContext, Detector, Finding, InputKind, InputSample } from './types';

export interface AnalyzerOptions {
  /**
   * Max sustained multiple of typical human speed before input counts as superhuman.
   * Every default speed threshold is derived from it. Default `3`. Ignored when `detectors` is set
   * (pass `maxSpeedup` to each detector instead).
   */
  maxSpeedup?: number;
  /** Override per-kind human baselines (ms) used to derive thresholds. */
  baselineMs?: SpeedOptions['baselineMs'];
  /** Detection strategies. Default {@link defaultDetectors}. */
  detectors?: Detector[];
  /** Extra detectors appended to the defaults (ignored when `detectors` is set). */
  extraDetectors?: Detector[];
  /** A finding fires when `score >= threshold`. Default `0.8`. */
  threshold?: number;
  /** Max samples kept in memory. Default `512`. */
  historySize?: number;
  /** Samples older than this (ms) are dropped. Default `10000`. */
  historyMs?: number;
  /** Label attached to raised errors. */
  source?: string;
}

export interface Analyzer {
  /** Feed one sample. Returns an error (not thrown) when the sample is superhuman, otherwise `null`. */
  feed(sample: InputSample): SkydiveDetectedError | null;
  /** All findings for a sample, including those below the threshold. */
  inspect(sample: InputSample): Finding[];
  reset(): void;
  readonly detectors: readonly Detector[];
  readonly threshold: number;
  readonly maxSpeedup: number;
}

/**
 * Platform-independent detection engine. It never touches the DOM, so it runs in
 * browsers, workers, Node, Deno, React Native and tests. Native SDKs mirror this exact algorithm.
 */
export function createAnalyzer(options: AnalyzerOptions = {}): Analyzer {
  const maxSpeedup = options.maxSpeedup ?? DEFAULT_MAX_SPEEDUP;
  const detectors = options.detectors ?? [
    ...defaultDetectors({ maxSpeedup, baselineMs: options.baselineMs }),
    ...(options.extraDetectors ?? []),
  ];
  const threshold = options.threshold ?? 0.8;
  const historySize = options.historySize ?? 512;
  const historyMs = options.historyMs ?? 10_000;
  let history: InputSample[] = [];

  function push(sample: InputSample): void {
    history.push(sample);
    const cutoff = sample.t - historyMs;
    let drop = 0;
    while (drop < history.length && (history[drop] as InputSample).t < cutoff) drop++;
    if (history.length - drop > historySize) drop = history.length - historySize;
    if (drop) history = history.slice(drop);
  }

  function inspect(sample: InputSample): Finding[] {
    push(sample);
    const ctx: DetectionContext = {
      now: sample.t,
      history(kind?: InputKind | readonly InputKind[]) {
        if (kind === undefined) return history;
        const set = typeof kind === 'string' ? [kind] : kind;
        return history.filter((s) => set.includes(s.kind));
      },
    };
    const findings: Finding[] = [];
    for (const d of detectors) {
      if (d.kinds && !d.kinds.includes(sample.kind)) continue;
      const f = d.inspect(sample, ctx);
      if (f) findings.push(f);
    }
    return findings;
  }

  return {
    detectors,
    threshold,
    maxSpeedup,
    inspect,
    feed(sample) {
      const hits = inspect(sample).filter((f) => f.score >= threshold);
      return hits.length ? new SkydiveDetectedError({ findings: hits, sample, source: options.source }) : null;
    },
    reset() {
      history = [];
      for (const d of detectors) d.reset?.();
    },
  };
}
