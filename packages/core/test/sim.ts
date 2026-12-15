import type { InputSample } from '../src';

/** Deterministic PRNG so tests are reproducible. */
export function rng(seed = 42): () => number {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = s;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** A human: curved, jittery mouse paths, then a click; 250-900ms between actions; noisy typing. */
export function humanSession(actions = 30, seed = 7): InputSample[] {
  const r = rng(seed);
  const out: InputSample[] = [];
  let t = 1000;
  let x = 100;
  let y = 100;
  for (let i = 0; i < actions; i++) {
    const tx = 50 + r() * 800;
    const ty = 50 + r() * 500;
    const steps = 12 + Math.floor(r() * 10);
    const bend = (r() - 0.5) * 120;
    for (let s = 1; s <= steps; s++) {
      const p = s / steps;
      const ease = p * p * (3 - 2 * p);
      t += 8 + r() * 12;
      out.push({
        kind: 'pointermove',
        t,
        x: x + (tx - x) * ease + Math.sin(p * Math.PI) * bend + (r() - 0.5) * 2,
        y: y + (ty - y) * ease + (r() - 0.5) * 2,
        pointerType: 'mouse',
      });
    }
    x = tx;
    y = ty;
    t += 60 + r() * 120;
    out.push({ kind: 'pointerdown', t, x, y, pointerType: 'mouse' });
    t += 40 + r() * 80;
    out.push({ kind: 'click', t, x, y, pointerType: 'mouse' });
    if (i % 5 === 0) {
      for (let k = 0; k < 12; k++) {
        t += 70 + r() * 200;
        out.push({ kind: 'keydown', t });
      }
    }
    t += 250 + r() * 650;
  }
  return out;
}

/** A computer-use agent at ~26x human speed: teleporting clicks at a fixed cadence, instant typing. */
export function skydiveSession(actions = 30, intervalMs = 15): InputSample[] {
  const out: InputSample[] = [];
  let t = 1000;
  for (let i = 0; i < actions; i++) {
    out.push({ kind: 'click', t, x: (i * 137) % 900, y: (i * 89) % 600, pointerType: 'mouse' });
    t += intervalMs;
  }
  return out;
}
