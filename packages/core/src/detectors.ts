import {
  clamp01,
  coefficientOfVariation,
  distance,
  intervals,
  median,
  pointLineDistance,
  timingEntropy,
} from './stats';
import type { Detector, InputKind } from './types';

type PerKind<T> = Partial<Record<InputKind | 'default', T>>;

function pick<T>(table: PerKind<T>, kind: InputKind): T | undefined {
  return table[kind] ?? table.default;
}

/**
 * Typical human interval (ms) between two consecutive operations of a kind.
 * Used to express findings as "N x human speed".
 */
export const HUMAN_BASELINE_MS: PerKind<number> = {
  click: 400,
  pointerdown: 400,
  touch: 400,
  keydown: 180,
  input: 180,
  submit: 3000,
  navigation: 1500,
  default: 400,
};

function speedupFor(kind: InputKind, observedMs: number): number | undefined {
  const base = pick(HUMAN_BASELINE_MS, kind);
  if (!base) return undefined;
  return base / Math.max(observedMs, 1);
}

// ---------------------------------------------------------------------------

export interface RateWindowOptions {
  /** Sliding window size in ms. Default `1000`. */
  windowMs?: number;
  /** Max operations per window, per kind. Kinds without an entry are ignored. */
  maxEvents?: PerKind<number>;
}

export const DEFAULT_MAX_EVENTS: PerKind<number> = {
  click: 15,
  pointerdown: 15,
  touch: 15,
  keydown: 25,
  input: 30,
  submit: 2,
  navigation: 4,
};

/** Too many operations of the same kind inside a sliding window. */
export function rateWindow(options: RateWindowOptions = {}): Detector {
  const windowMs = options.windowMs ?? 1000;
  const maxEvents = { ...DEFAULT_MAX_EVENTS, ...options.maxEvents };
  return {
    name: 'rateWindow',
    inspect(sample, ctx) {
      const max = pick(maxEvents, sample.kind);
      if (max === undefined) return null;
      const recent = ctx.history(sample.kind).filter((s) => s.t > sample.t - windowMs);
      if (recent.length <= max) return null;
      const observed = windowMs / recent.length;
      return {
        detector: 'rateWindow',
        reason: `${recent.length} ${sample.kind} events in ${windowMs}ms (max ${max})`,
        score: clamp01(0.8 + (recent.length / max - 1) * 0.4),
        speedup: speedupFor(sample.kind, observed),
        details: { count: recent.length, max, windowMs },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface MinIntervalOptions {
  /** Minimum plausible human interval in ms between two operations, per kind. */
  minMs?: PerKind<number>;
  /** Number of consecutive too-fast intervals required. Default `3`. */
  consecutive?: number;
}

export const DEFAULT_MIN_INTERVAL_MS: PerKind<number> = {
  click: 60,
  pointerdown: 60,
  touch: 60,
  keydown: 25,
  input: 20,
  submit: 400,
  navigation: 250,
};

/** Consecutive operations arriving faster than any human can produce them. */
export function minInterval(options: MinIntervalOptions = {}): Detector {
  const minMs = { ...DEFAULT_MIN_INTERVAL_MS, ...options.minMs };
  const consecutive = Math.max(1, options.consecutive ?? 3);
  return {
    name: 'minInterval',
    inspect(sample, ctx) {
      const min = pick(minMs, sample.kind);
      if (min === undefined) return null;
      const hist = ctx.history(sample.kind);
      if (hist.length < consecutive + 1) return null;
      const gaps = intervals(hist.slice(-(consecutive + 1)).map((s) => s.t));
      if (!gaps.every((g) => g < min)) return null;
      const med = median(gaps);
      return {
        detector: 'minInterval',
        reason: `${consecutive} consecutive ${sample.kind} intervals below ${min}ms (median ${med.toFixed(1)}ms)`,
        score: clamp01(0.85 + (1 - med / min) * 0.15),
        speedup: speedupFor(sample.kind, med),
        details: { intervals: gaps, minMs: min },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface TimingRegularityOptions {
  /** Kinds to analyse. Default discrete operations (clicks, keys, taps). */
  kinds?: readonly InputKind[];
  /** Number of most recent intervals to analyse. Default `8`. */
  samples?: number;
  /** Only intervals shorter than this are considered part of a burst. Default `2000`. */
  maxGapMs?: number;
  /** Coefficient of variation below which timing is "machine-regular". Default `0.06`. */
  maxCv?: number;
  /** Shannon entropy (bits, 10ms bins) below which timing is suspicious. Default `0.5`. */
  minEntropy?: number;
}

/** Perfectly regular intervals: humans are never metronomes. */
export function timingRegularity(options: TimingRegularityOptions = {}): Detector {
  const kinds = options.kinds ?? ['click', 'pointerdown', 'touch', 'keydown'];
  const n = options.samples ?? 8;
  const maxGap = options.maxGapMs ?? 2000;
  const maxCv = options.maxCv ?? 0.06;
  const minEntropy = options.minEntropy ?? 0.5;
  return {
    name: 'timingRegularity',
    kinds,
    inspect(sample, ctx) {
      const hist = ctx.history(sample.kind);
      if (hist.length < n + 1) return null;
      const gaps = intervals(hist.slice(-(n + 1)).map((s) => s.t));
      if (gaps.some((g) => g > maxGap)) return null;
      const cv = coefficientOfVariation(gaps);
      const entropy = timingEntropy(gaps);
      if (cv > maxCv || entropy > minEntropy) return null;
      return {
        detector: 'timingRegularity',
        reason: `${n} ${sample.kind} intervals with variation ${(cv * 100).toFixed(1)}% (humans > ${(maxCv * 100).toFixed(0)}%)`,
        score: clamp01(0.8 + (1 - cv / maxCv) * 0.2),
        speedup: speedupFor(sample.kind, median(gaps)),
        details: { cv, entropy, intervals: gaps },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface PointerTeleportOptions {
  /** Max plausible pointer speed in px/ms. Default `8` (8000 px/s). */
  maxSpeedPxPerMs?: number;
  /** Ignore jumps shorter than this. Default `40`. */
  minDistancePx?: number;
}

/**
 * A click/press lands far away from the last known pointer position with no movement in between:
 * the pointer "teleported". Touch input is exempt (fingers legitimately teleport).
 */
export function pointerTeleport(options: PointerTeleportOptions = {}): Detector {
  const maxSpeed = options.maxSpeedPxPerMs ?? 8;
  const minDist = options.minDistancePx ?? 40;
  return {
    name: 'pointerTeleport',
    kinds: ['click', 'pointerdown'],
    inspect(sample, ctx) {
      if (sample.x === undefined || sample.y === undefined) return null;
      if (sample.pointerType === 'touch' || sample.pointerType === 'pen') return null;
      const hist = ctx.history(['pointermove', 'pointerdown', 'click']);
      let prev;
      for (let i = hist.length - 2; i >= 0; i--) {
        const s = hist[i];
        if (s && s.x !== undefined && s.y !== undefined && s.pointerType !== 'touch') {
          prev = s;
          break;
        }
      }
      if (!prev || prev.x === undefined || prev.y === undefined) return null;
      const d = distance(prev.x, prev.y, sample.x, sample.y);
      if (d < minDist) return null;
      const dt = Math.max(sample.t - prev.t, 0.5);
      const speed = d / dt;
      if (speed <= maxSpeed) return null;
      return {
        detector: 'pointerTeleport',
        reason: `pointer jumped ${d.toFixed(0)}px in ${dt.toFixed(1)}ms without moving (${speed.toFixed(1)} px/ms)`,
        score: clamp01(0.85 + (speed / maxSpeed - 1) * 0.05),
        details: { distance: d, dt, speed },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface PointerPathOptions {
  /** Number of recent moves to analyse. Default `10`. */
  samples?: number;
  /** Max perpendicular deviation (px) from a straight line. Default `0.75`. */
  maxDeviationPx?: number;
  /** Max coefficient of variation of the per-step velocity. Default `0.05`. */
  maxVelocityCv?: number;
  /** Ignore paths shorter than this. Default `80`. */
  minLengthPx?: number;
}

/** Perfectly straight pointer paths at perfectly constant velocity (linear interpolation). */
export function pointerPath(options: PointerPathOptions = {}): Detector {
  const n = options.samples ?? 10;
  const maxDev = options.maxDeviationPx ?? 0.75;
  const maxVcv = options.maxVelocityCv ?? 0.05;
  const minLen = options.minLengthPx ?? 80;
  return {
    name: 'pointerPath',
    kinds: ['pointermove'],
    inspect(sample, ctx) {
      const moves = ctx
        .history('pointermove')
        .filter((s) => s.x !== undefined && s.y !== undefined && s.pointerType !== 'touch')
        .slice(-n);
      if (moves.length < n) return null;
      const a = moves[0]!;
      const b = moves[moves.length - 1]!;
      const len = distance(a.x!, a.y!, b.x!, b.y!);
      if (len < minLen) return null;
      let maxSeen = 0;
      const velocities: number[] = [];
      for (let i = 1; i < moves.length; i++) {
        const p = moves[i]!;
        const q = moves[i - 1]!;
        maxSeen = Math.max(maxSeen, pointLineDistance(p.x!, p.y!, a.x!, a.y!, b.x!, b.y!));
        velocities.push(distance(q.x!, q.y!, p.x!, p.y!) / Math.max(p.t - q.t, 0.5));
      }
      const vcv = coefficientOfVariation(velocities);
      if (maxSeen > maxDev || vcv > maxVcv) return null;
      return {
        detector: 'pointerPath',
        reason: `pointer moved ${len.toFixed(0)}px in a perfect line (max deviation ${maxSeen.toFixed(2)}px) at constant speed`,
        score: 0.85,
        details: { length: len, deviation: maxSeen, velocityCv: vcv },
      };
    },
  };
}

// ---------------------------------------------------------------------------

/** Script-dispatched events (`isTrusted === false`). Opt-in: test runners also produce these. */
export function syntheticEvents(): Detector {
  return {
    name: 'syntheticEvents',
    inspect(sample) {
      if (sample.trusted !== false) return null;
      return {
        detector: 'syntheticEvents',
        reason: `untrusted (script-dispatched) ${sample.kind} event`,
        score: 1,
      };
    },
  };
}

/** The detectors used when none are passed explicitly. */
export function defaultDetectors(): Detector[] {
  return [rateWindow(), minInterval(), timingRegularity(), pointerTeleport(), pointerPath()];
}
