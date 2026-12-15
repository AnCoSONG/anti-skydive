export function intervals(ts: readonly number[]): number[] {
  const out: number[] = [];
  for (let i = 1; i < ts.length; i++) out.push((ts[i] as number) - (ts[i - 1] as number));
  return out;
}

export function mean(xs: readonly number[]): number {
  if (!xs.length) return 0;
  let s = 0;
  for (const x of xs) s += x;
  return s / xs.length;
}

export function stddev(xs: readonly number[]): number {
  if (xs.length < 2) return 0;
  const m = mean(xs);
  let s = 0;
  for (const x of xs) s += (x - m) * (x - m);
  return Math.sqrt(s / (xs.length - 1));
}

/** Coefficient of variation (stddev / mean). Humans are noisy: typically 0.2 - 0.6 for clicks and keys. */
export function coefficientOfVariation(xs: readonly number[]): number {
  const m = mean(xs);
  return m > 0 ? stddev(xs) / m : 0;
}

export function median(xs: readonly number[]): number {
  if (!xs.length) return 0;
  const s = [...xs].sort((a, b) => a - b);
  const mid = s.length >> 1;
  return s.length % 2 ? (s[mid] as number) : ((s[mid - 1] as number) + (s[mid] as number)) / 2;
}

/** Shannon entropy (bits) of values bucketed into `binMs` bins. Scripted timing collapses into 1-2 bins. */
export function timingEntropy(xs: readonly number[], binMs = 10): number {
  if (!xs.length) return 0;
  const counts = new Map<number, number>();
  for (const x of xs) {
    const b = Math.floor(x / binMs);
    counts.set(b, (counts.get(b) ?? 0) + 1);
  }
  let h = 0;
  for (const c of counts.values()) {
    const p = c / xs.length;
    h -= p * Math.log2(p);
  }
  return h;
}

export function distance(ax: number, ay: number, bx: number, by: number): number {
  return Math.hypot(bx - ax, by - ay);
}

/** Perpendicular distance from point P to the line through A and B. */
export function pointLineDistance(
  px: number,
  py: number,
  ax: number,
  ay: number,
  bx: number,
  by: number,
): number {
  const len = distance(ax, ay, bx, by);
  if (len === 0) return distance(px, py, ax, ay);
  return Math.abs((bx - ax) * (ay - py) - (ax - px) * (by - ay)) / len;
}

export const clamp01 = (x: number): number => (x < 0 ? 0 : x > 1 ? 1 : x);
