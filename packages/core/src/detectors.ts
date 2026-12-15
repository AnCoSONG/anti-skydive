import {
  clamp01,
  coefficientOfVariation,
  distance,
  intervals,
  median,
  timingEntropy,
} from './stats';
import type { Detector, InputKind, InputSample } from './types';

export type PerKind<T> = Partial<Record<InputKind | 'default', T>>;

function pick<T>(table: PerKind<T>, kind: InputKind): T | undefined {
  return table[kind] ?? table.default;
}

/**
 * Default speed limit: input is "superhuman" when it is sustained faster than
 * `maxSpeedup` x a typical human doing the same operation.
 *
 * 3x leaves room for fast, practised users (power users run ~1.5-2x the typical
 * cadence) while catching agents long before marketing-level speeds like 26x.
 */
export const DEFAULT_MAX_SPEEDUP = 3;

/**
 * Typical interval (ms) between two consecutive deliberate operations of a kind,
 * by an ordinary human user. Every speed-based threshold is `baseline / maxSpeedup`.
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

/**
 * Physiological ceiling (operations / second) for repetitive pointer input on the *same* spot
 * (spam-clicking a button). Humans can legitimately reach ~10-14/s, so this is absolute and does
 * not scale with `maxSpeedup`.
 */
export const PHYSIOLOGICAL_MAX_PER_SECOND: PerKind<number> = {
  click: 15,
  pointerdown: 15,
  touch: 15,
};

const POINTER_KINDS: readonly InputKind[] = ['click', 'pointerdown', 'touch'];

export interface SpeedOptions {
  /** Max sustained multiple of typical human speed. Default {@link DEFAULT_MAX_SPEEDUP} (3). */
  maxSpeedup?: number;
  /** Override per-kind human baselines (ms). */
  baselineMs?: PerKind<number>;
}

function resolveSpeed(o: SpeedOptions): { maxSpeedup: number; baselines: PerKind<number> } {
  const maxSpeedup = o.maxSpeedup && o.maxSpeedup > 0 ? o.maxSpeedup : DEFAULT_MAX_SPEEDUP;
  return { maxSpeedup, baselines: { ...HUMAN_BASELINE_MS, ...o.baselineMs } };
}

function speedupFor(baselines: PerKind<number>, kind: InputKind, observedMs: number): number | undefined {
  const base = pick(baselines, kind);
  if (!base) return undefined;
  return base / Math.max(observedMs, 1);
}

function hasXY(s: InputSample | undefined): s is InputSample & { x: number; y: number } {
  return !!s && s.x !== undefined && s.y !== undefined;
}

// ---------------------------------------------------------------------------

export interface RateWindowOptions extends SpeedOptions {
  /** Sliding window size in ms. Default `2000`. */
  windowMs?: number;
  /**
   * Explicit max operations per window, per kind (wins over derived limits).
   * Derived default: `ceil(windowMs / (baseline / maxSpeedup))` for keys, inputs, submits and
   * navigations; the physiological ceiling for pointer kinds.
   */
  maxEvents?: PerKind<number>;
}

/** Sustained rate above `maxSpeedup` x human, measured over a sliding window. */
export function rateWindow(options: RateWindowOptions = {}): Detector {
  const windowMs = options.windowMs ?? 2000;
  const { maxSpeedup, baselines } = resolveSpeed(options);
  const explicit = options.maxEvents ?? {};

  function limit(kind: InputKind): number | undefined {
    const e = pick(explicit, kind);
    if (e !== undefined) return e;
    if (POINTER_KINDS.includes(kind)) {
      const perSec = pick(PHYSIOLOGICAL_MAX_PER_SECOND, kind);
      return perSec === undefined ? undefined : Math.ceil((perSec * windowMs) / 1000);
    }
    if (kind === 'pointermove' || kind === 'scroll' || kind === 'custom') return undefined;
    const base = baselines[kind];
    return base ? Math.max(1, Math.ceil(windowMs / (base / maxSpeedup))) : undefined;
  }

  return {
    name: 'rateWindow',
    inspect(sample, ctx) {
      const max = limit(sample.kind);
      if (max === undefined) return null;
      const recent = ctx.history(sample.kind).filter((s) => s.t > sample.t - windowMs);
      if (recent.length <= max) return null;
      const observed = windowMs / recent.length;
      return {
        detector: 'rateWindow',
        reason: `${recent.length} ${sample.kind} events in ${windowMs}ms (max ${max})`,
        score: clamp01(0.8 + (recent.length / max - 1) * 0.4),
        speedup: speedupFor(baselines, sample.kind, observed),
        details: { count: recent.length, max, windowMs, maxSpeedup },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface MinIntervalOptions extends SpeedOptions {
  /** Explicit minimum interval (ms) per kind. Derived default: `baseline / maxSpeedup`. */
  minMs?: PerKind<number>;
  /** Number of consecutive too-fast intervals required. Default `{ keydown: 6, input: 6, default: 4 }`. */
  consecutive?: number | PerKind<number>;
  /** Pointer operations closer than this (px) count as repeats on the same spot and are exempt. Default `24`. */
  sameSpotPx?: number;
}

/** Consecutive operations faster than `maxSpeedup` x human. */
export function minInterval(options: MinIntervalOptions = {}): Detector {
  const { maxSpeedup, baselines } = resolveSpeed(options);
  const explicit = options.minMs ?? {};
  const consecutiveTable: PerKind<number> =
    typeof options.consecutive === 'number'
      ? { default: options.consecutive }
      : { keydown: 6, input: 6, default: 4, ...options.consecutive };
  const sameSpotPx = options.sameSpotPx ?? 24;

  function min(kind: InputKind): number | undefined {
    const e = pick(explicit, kind);
    if (e !== undefined) return e;
    if (kind === 'pointermove' || kind === 'scroll' || kind === 'custom') return undefined;
    const base = baselines[kind];
    return base ? base / maxSpeedup : undefined;
  }

  return {
    name: 'minInterval',
    inspect(sample, ctx) {
      const limit = min(sample.kind);
      if (limit === undefined) return null;
      const consecutive = Math.max(1, pick(consecutiveTable, sample.kind) ?? 4);
      const hist = ctx.history(sample.kind);
      if (hist.length < consecutive + 1) return null;
      const tail = hist.slice(-(consecutive + 1));
      const gaps: number[] = [];
      for (let i = 1; i < tail.length; i++) {
        const a = tail[i - 1]!;
        const b = tail[i]!;
        if (POINTER_KINDS.includes(sample.kind) && hasXY(a) && hasXY(b) && distance(a.x, a.y, b.x, b.y) < sameSpotPx) {
          return null;
        }
        gaps.push(b.t - a.t);
      }
      if (!gaps.every((g) => g < limit)) return null;
      const med = median(gaps);
      return {
        detector: 'minInterval',
        reason: `${consecutive} consecutive ${sample.kind} intervals below ${limit.toFixed(0)}ms (median ${med.toFixed(1)}ms)`,
        score: clamp01(0.85 + (1 - med / limit) * 0.15),
        speedup: speedupFor(baselines, sample.kind, med),
        details: { intervals: gaps, minMs: limit, maxSpeedup },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface FittsLawOptions extends SpeedOptions {
  /** Fitts' law intercept for a typical human, ms (includes minimal verification time). Default `250`. */
  aMs?: number;
  /** Fitts' law slope for a typical human, ms/bit. Default `150`. */
  bMs?: number;
  /** Assumed target width, px. Default `48`. */
  targetWidthPx?: number;
  /** Ignore moves shorter than this, px. Default `48`. */
  minDistancePx?: number;
  /** Violations required among the last `window` click-to-click transitions. Default `2` of `3`. */
  violations?: number;
  window?: number;
}

/**
 * Click-to-click time vs. distance. A human needs roughly `a + b * log2(D / W + 1)` ms to acquire a
 * target D px away (Fitts' law); the detector fires when transitions are repeatedly faster than
 * that divided by `maxSpeedup`. Spam-clicking the same spot is unaffected.
 */
export function fittsLaw(options: FittsLawOptions = {}): Detector {
  const { maxSpeedup } = resolveSpeed(options);
  const a = options.aMs ?? 250;
  const b = options.bMs ?? 150;
  const w = options.targetWidthPx ?? 48;
  const minD = options.minDistancePx ?? 48;
  const need = options.violations ?? 2;
  const win = options.window ?? 3;
  return {
    name: 'fittsLaw',
    kinds: ['click'],
    inspect(sample, ctx) {
      if (!hasXY(sample) || sample.pointerType === 'touch') return null;
      const clicks = ctx.history('click').filter(hasXY).slice(-(win + 1));
      if (clicks.length < 2) return null;
      const ratios: number[] = [];
      let violations = 0;
      let lastViolates = false;
      for (let i = 1; i < clicks.length; i++) {
        const p = clicks[i - 1]!;
        const q = clicks[i]!;
        const d = distance(p.x, p.y, q.x, q.y);
        if (d < minD) continue;
        const human = a + b * Math.log2(d / w + 1);
        const dt = Math.max(q.t - p.t, 1);
        if (dt < human / maxSpeedup) {
          violations++;
          ratios.push(human / dt);
          if (i === clicks.length - 1) lastViolates = true;
        }
      }
      if (violations < need) return null;
      if (!lastViolates) return null;
      const speedup = median(ratios);
      return {
        detector: 'fittsLaw',
        reason: `${violations} click-to-click moves faster than Fitts' law allows at ${maxSpeedup}x human (~${speedup.toFixed(1)}x)`,
        score: clamp01(0.82 + Math.min(speedup / maxSpeedup - 1, 1) * 0.15),
        speedup,
        details: { violations, maxSpeedup },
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

/** Perfectly regular intervals at any speed: humans are never metronomes. */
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
        speedup: speedupFor(HUMAN_BASELINE_MS, sample.kind, median(gaps)),
        details: { cv, entropy, intervals: gaps },
      };
    },
  };
}

// ---------------------------------------------------------------------------

export interface PointerTeleportOptions {
  /** Max plausible pointer speed in px/ms. Default `8` (8000 px/s). */
  maxSpeedPxPerMs?: number;
  /** Ignore fast moves shorter than this. Default `40`. */
  minDistancePx?: number;
  /**
   * A single pointer event displaced by at least this many px from the previous one is a "jump"
   * (real mice report many small steps). Default `200`.
   */
  jumpPx?: number;
  /** Jumps within `jumpWindowMs` needed to fire (one jump can be the cursor re-entering the page). Default `2`. */
  jumps?: number;
  jumpWindowMs?: number;
}

/**
 * The pointer teleports: a press lands far from the last known position faster than a hand can
 * move, or the pointer repeatedly jumps hundreds of px in a single event. Touch and pen are exempt.
 */
export function pointerTeleport(options: PointerTeleportOptions = {}): Detector {
  const maxSpeed = options.maxSpeedPxPerMs ?? 8;
  const minDist = options.minDistancePx ?? 40;
  const jumpPx = options.jumpPx ?? 200;
  const needJumps = options.jumps ?? 2;
  const jumpWindowMs = options.jumpWindowMs ?? 10_000;
  let jumpTimes: number[] = [];
  return {
    name: 'pointerTeleport',
    kinds: ['click', 'pointerdown', 'pointermove'],
    reset() {
      jumpTimes = [];
    },
    inspect(sample, ctx) {
      if (!hasXY(sample)) return null;
      if (sample.pointerType === 'touch' || sample.pointerType === 'pen') return null;
      const hist = ctx.history(['pointermove', 'pointerdown', 'click']);
      let prev: (InputSample & { x: number; y: number }) | undefined;
      for (let i = hist.length - 2; i >= 0; i--) {
        const s = hist[i];
        if (hasXY(s) && s.pointerType !== 'touch' && s.pointerType !== 'pen') {
          prev = s;
          break;
        }
      }
      if (!prev) return null;
      const d = distance(prev.x, prev.y, sample.x, sample.y);
      const dt = Math.max(sample.t - prev.t, 0.5);
      const speed = d / dt;

      if (d >= jumpPx) {
        jumpTimes = jumpTimes.filter((t) => t > sample.t - jumpWindowMs);
        jumpTimes.push(sample.t);
      }

      if (sample.kind !== 'pointermove' && d >= minDist && speed > maxSpeed) {
        return {
          detector: 'pointerTeleport',
          reason: `pointer jumped ${d.toFixed(0)}px in ${dt.toFixed(1)}ms without moving (${speed.toFixed(1)} px/ms)`,
          score: clamp01(0.85 + (speed / maxSpeed - 1) * 0.05),
          details: { distance: d, dt, speed },
        };
      }
      if (d >= jumpPx && jumpTimes.length >= needJumps) {
        return {
          detector: 'pointerTeleport',
          reason: `pointer jumped ${d.toFixed(0)}px in a single event (${jumpTimes.length} jumps in ${jumpWindowMs / 1000}s)`,
          score: 0.88,
          details: { distance: d, dt, jumps: jumpTimes.length },
        };
      }
      return null;
    },
  };
}

// ---------------------------------------------------------------------------

export interface PointerPathOptions {
  /** Minimum number of moves in the approach path. Default `6`. */
  minMoves?: number;
  /**
   * Max distance (px) between each move and where a straight, constant-velocity motion would put it
   * at that time. Tolerates integer pixel rounding. Default `1`.
   */
  maxDeviationPx?: number;
  /** Ignore approach paths shorter than this. Default `120`. */
  minLengthPx?: number;
  /** Only moves within this many ms before the press count as its approach. Default `3000`. */
  maxApproachMs?: number;
}

/**
 * Linear interpolation: on each press, the pointer's whole approach path (moves since the previous
 * press) is checked. Scripted moves (`page.mouse.move(x, y, { steps })`) follow a straight line at
 * constant velocity; human movements accelerate, decelerate and wobble, leaving large residuals.
 */
export function pointerPath(options: PointerPathOptions = {}): Detector {
  const minMoves = options.minMoves ?? 6;
  const maxDev = options.maxDeviationPx ?? 1;
  const minLen = options.minLengthPx ?? 120;
  const maxApproach = options.maxApproachMs ?? 3000;
  return {
    name: 'pointerPath',
    kinds: ['pointerdown'],
    inspect(sample, ctx) {
      if (sample.pointerType === 'touch') return null;
      const hist = ctx.history(['pointermove', 'pointerdown']);
      const moves: Array<InputSample & { x: number; y: number }> = [];
      for (let i = hist.length - 2; i >= 0; i--) {
        const s = hist[i]!;
        if (s.kind !== 'pointermove' || s.t < sample.t - maxApproach) break;
        if (hasXY(s) && s.pointerType !== 'touch') moves.unshift(s);
      }
      if (moves.length < minMoves) return null;
      const a = moves[0]!;
      const b = moves[moves.length - 1]!;
      const len = distance(a.x, a.y, b.x, b.y);
      const span = b.t - a.t;
      if (len < minLen || span <= 0) return null;
      let worst = 0;
      for (let i = 1; i < moves.length - 1; i++) {
        const p = moves[i]!;
        const f = (p.t - a.t) / span;
        worst = Math.max(worst, distance(p.x, p.y, a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f));
        if (worst > maxDev) return null;
      }
      return {
        detector: 'pointerPath',
        reason: `pointer approached along a ${len.toFixed(0)}px straight line at constant velocity (max residual ${worst.toFixed(2)}px)`,
        score: 0.85,
        details: { length: len, residual: worst, moves: moves.length },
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

/** The detectors used when none are passed explicitly, all derived from `maxSpeedup`. */
export function defaultDetectors(options: SpeedOptions = {}): Detector[] {
  return [
    rateWindow(options),
    minInterval(options),
    fittsLaw(options),
    timingRegularity(),
    pointerTeleport(),
    pointerPath(),
  ];
}
