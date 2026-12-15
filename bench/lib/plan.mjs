// Builds timed action plans (in page CSS px / ms) for agents and human profiles.
// Every plan is a list of primitive steps with absolute times: {t, type: 'move'|'down'|'up'|'key', x, y, key}.

/** Mulberry32 PRNG. */
export function rng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6d2b79f5) >>> 0;
    let t = s;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/** Log-normal sample with the given mean and coefficient of variation. */
export function lognormal(r, mean, cv) {
  const sigma = Math.sqrt(Math.log(1 + cv * cv));
  const mu = Math.log(mean) - (sigma * sigma) / 2;
  const u1 = Math.max(r(), 1e-9);
  const u2 = r();
  const z = Math.sqrt(-2 * Math.log(u1)) * Math.cos(2 * Math.PI * u2);
  return Math.exp(mu + sigma * z);
}

/** The scripted task: click products around the page, type a coupon, place the order. */
export function task(targets) {
  const order = ['p0', 'p4', 'p2', 'p3', 'p1', 'p5', 'p0', 'p2', 'p4', 'p5', 'p3', 'p1'];
  const steps = order.map((id) => ({ op: 'click', target: targets[id] }));
  steps.push({ op: 'click', target: targets.coupon });
  steps.push({ op: 'type', text: 'SKYDIVE-26X' });
  steps.push({ op: 'click', target: targets.submit });
  return steps;
}

function jitterIn(r, box) {
  return { x: box.x + box.w * (0.3 + 0.4 * r()), y: box.y + box.h * (0.3 + 0.4 * r()) };
}

/** Minimum-jerk position profile. */
const minJerk = (p) => p * p * p * (10 - 15 * p + 6 * p * p);

/** Curved, tremor-y path from a to b over `dur` ms sampled at ~60-125 Hz. */
function curvedPath(r, a, b, t0, dur, out) {
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const len = Math.hypot(dx, dy) || 1;
  const nx = -dy / len;
  const ny = dx / len;
  const bend = (r() - 0.5) * Math.min(160, len * 0.35);
  const overshoot = 1 + (r() < 0.3 ? 0.02 + r() * 0.05 : 0);
  const steps = Math.max(1, Math.floor(dur / (8 + r() * 8)));
  for (let i = 1; i <= steps; i++) {
    const p = i / steps;
    const e = Math.min(minJerk(p) * overshoot, 1 + (overshoot - 1) * (1 - p));
    const arc = Math.sin(Math.PI * p) * bend;
    out.push({
      t: t0 + dur * p,
      type: 'move',
      x: a.x + dx * e + nx * arc + (r() - 0.5) * 1.6,
      y: a.y + dy * e + ny * arc + (r() - 0.5) * 1.6,
    });
  }
  out.push({ t: t0 + dur, type: 'move', x: b.x, y: b.y });
}

/**
 * "1x" = the typical human profile below doing the same task: per click ~475ms decision +
 * Fitts' law movement (a=215ms, b=175ms/bit) + ~100ms press; ~230ms per keystroke.
 * An agent at `speed` x divides every one of those times by `speed`.
 * - naive:   one-step pointer jumps and a fixed cadence (what page.click / xdotool click do).
 * - evasive: log-normal jitter (CV 0.35) on every interval, curved minimum-jerk paths with tremor and
 *            overshoot, variable press duration: everything a human-mimicking agent can cheaply add.
 */
export const TYPICAL = { decision: 475, a: 215, b: 175, press: 100, key: 230 };

export function agentPlan({ targets, speed, evasive, seed = 1, start = { x: 600, y: 700 } }) {
  const r = rng(seed);
  const out = [];
  let t = 0;
  let pos = start;
  const J = (mean) => (evasive ? lognormal(r, mean, 0.35) : mean);
  for (const step of task(targets)) {
    if (step.op === 'click') {
      const dest = evasive ? jitterIn(r, step.target) : { x: step.target.x + step.target.w / 2, y: step.target.y + step.target.h / 2 };
      const d = Math.hypot(dest.x - pos.x, dest.y - pos.y);
      const W = Math.min(step.target.w, step.target.h);
      const decision = J(TYPICAL.decision / speed);
      const move = J((TYPICAL.a + TYPICAL.b * Math.log2(d / W + 1)) / speed);
      const press = J(TYPICAL.press / speed);
      t += decision;
      if (evasive) {
        curvedPath(r, pos, dest, t, move, out);
        t += move;
        out.push({ t, type: 'down', x: dest.x, y: dest.y });
        out.push({ t: t + press, type: 'up', x: dest.x, y: dest.y });
      } else {
        t += move;
        out.push({ t, type: 'move', x: dest.x, y: dest.y });
        out.push({ t, type: 'down', x: dest.x, y: dest.y });
        out.push({ t: t + press, type: 'up', x: dest.x, y: dest.y });
      }
      t += press;
      pos = dest;
    } else {
      t += J(TYPICAL.decision / speed);
      for (const ch of step.text) {
        out.push({ t, type: 'key', key: ch });
        t += J(TYPICAL.key / speed);
      }
    }
  }
  return out;
}

/**
 * Human operators, generated from published motor-control statistics (not recordings):
 * Fitts' law movement times (a 150-250ms, b 120-200ms/bit), 200-700ms decision time, minimum-jerk
 * curved paths with tremor, log-normal inter-key intervals (fast digraphs included).
 */
export const HUMAN_PROFILES = {
  typical: { decision: [250, 700], a: [180, 250], b: [150, 200], keyMean: 230, keyCv: 0.45 },
  'power-user': { decision: [120, 300], a: [140, 180], b: [110, 140], keyMean: 110, keyCv: 0.4 },
  'fast-typist': { decision: [200, 500], a: [160, 220], b: [130, 170], keyMean: 85, keyCv: 0.5 },
  'spam-clicker': { decision: [250, 600], a: [160, 220], b: [130, 170], keyMean: 180, keyCv: 0.45, spam: true },
  elderly: { decision: [600, 1400], a: [300, 450], b: [220, 300], keyMean: 420, keyCv: 0.4 },
};

const between = (r, [lo, hi]) => lo + (hi - lo) * r();

export function humanPlan({ targets, profile, seed = 1, start = { x: 600, y: 700 } }) {
  const p = HUMAN_PROFILES[profile];
  const r = rng(seed * 7919 + profile.length);
  const out = [];
  let t = 0;
  let pos = start;
  const a = between(r, p.a);
  const b = between(r, p.b);
  for (const step of task(targets)) {
    if (step.op === 'click') {
      const dest = jitterIn(r, step.target);
      const d = Math.hypot(dest.x - pos.x, dest.y - pos.y);
      const W = Math.min(step.target.w, step.target.h);
      const mt = (a + b * Math.log2(d / W + 1)) * (0.85 + r() * 0.3);
      t += between(r, p.decision);
      curvedPath(r, pos, dest, t, mt, out);
      t += mt + 30 + r() * 90;
      const press = 60 + r() * 80;
      out.push({ t, type: 'down', x: dest.x, y: dest.y });
      out.push({ t: t + press, type: 'up', x: dest.x, y: dest.y });
      t += press;
      if (p.spam && step.target.id === 'p4') {
        // Hammer the same button ~9-11 times per second for ~1.5s, like a frustrated user.
        for (let i = 0; i < 15; i++) {
          t += lognormal(r, 100, 0.2) - 50;
          const jx = dest.x + (r() - 0.5) * 4;
          const jy = dest.y + (r() - 0.5) * 4;
          out.push({ t, type: 'down', x: jx, y: jy });
          t += 40 + r() * 20;
          out.push({ t, type: 'up', x: jx, y: jy });
        }
      }
      pos = dest;
    } else {
      t += between(r, p.decision);
      for (const ch of step.text) {
        out.push({ t, type: 'key', key: ch });
        const fastDigraph = r() < 0.15;
        t += fastDigraph ? 45 + r() * 35 : lognormal(r, p.keyMean, p.keyCv);
      }
    }
  }
  return out;
}
