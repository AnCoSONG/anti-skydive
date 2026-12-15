#!/usr/bin/env node
// Adversarial benchmark: drives the bench target page with real automation and measures
// detection rate, time-to-detect and false positives. See docs/guide/benchmark.md.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { execFileSync } from 'node:child_process';
import { chromium } from 'playwright';
import { agentPlan, humanPlan, HUMAN_PROFILES } from './lib/plan.mjs';
import { DRIVERS } from './lib/drivers.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, '..');
const env = process.env;
const list = (v, d) => (v ? v.split(',').map((s) => s.trim()).filter(Boolean) : d);

const config = {
  maxSpeedup: Number(env.MAX_SPEEDUP || 3),
  speeds: list(env.SPEEDS, ['1.5', '2', '3', '5', '10', '26', '50']).map(Number),
  drivers: list(env.DRIVERS, ['playwright', 'cdp', 'xdotool']),
  trials: Number(env.TRIALS || 3),
  humanSeeds: Number(env.HUMAN_SEEDS || 3),
  humanDriver: env.HUMAN_DRIVER || 'cdp',
  out: env.OUT || path.join(here, 'results', 'latest.json'),
};

function canUseX() {
  if (!env.DISPLAY) return false;
  try {
    execFileSync('xdotool', ['getmouselocation'], { stdio: 'ignore' });
    return true;
  } catch {
    return false;
  }
}
if (config.drivers.includes('xdotool') && !canUseX()) {
  console.warn('[bench] xdotool/DISPLAY unavailable: skipping the xdotool driver');
  config.drivers = config.drivers.filter((d) => d !== 'xdotool');
}

// --- static server --------------------------------------------------------------------------
const mounts = [
  ['/core/', path.join(root, 'packages/core/dist')],
  ['/', path.join(here, 'target')],
];
const server = http.createServer((req, res) => {
  const url = new URL(req.url, 'http://x');
  for (const [prefix, dir] of mounts) {
    if (!url.pathname.startsWith(prefix)) continue;
    let rel = url.pathname.slice(prefix.length) || 'index.html';
    const file = path.join(dir, rel);
    if (!file.startsWith(dir) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) continue;
    res.setHeader('content-type', file.endsWith('.js') ? 'text/javascript' : 'text/html');
    return res.end(fs.readFileSync(file));
  }
  res.statusCode = 404;
  res.end('not found');
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const base = `http://127.0.0.1:${server.address().port}/`;
if (!fs.existsSync(path.join(root, 'packages/core/dist/index.js'))) {
  console.error('[bench] build the core first: pnpm --filter @anti-skydive/core build');
  process.exit(1);
}

// --- browsers ------------------------------------------------------------------------------
const VIEWPORT = { width: 1200, height: 760 };
const START = { x: 600, y: 700 };
const headless = await chromium.launch();
let headed = null;
if (config.drivers.includes('xdotool')) {
  headed = await chromium.launch({
    headless: false,
    args: ['--window-position=0,0', '--window-size=1400,1000', '--force-device-scale-factor=1'],
  });
}

async function openPage(driver) {
  const browser = driver.headed ? headed : headless;
  const ctx = await browser.newContext(driver.headed ? { viewport: null } : { viewport: VIEWPORT });
  const page = await ctx.newPage();
  let detected = null;
  await page.exposeFunction('__benchNotify', (d) => {
    detected ??= d;
  });
  await page.goto(`${base}?maxSpeedup=${config.maxSpeedup}`);
  await page.waitForFunction(() => window.__bench?.ready);
  if (driver.headed) await page.bringToFront();
  const targets = await page.evaluate(() => {
    const out = {};
    for (const el of document.querySelectorAll('.product, #coupon, #submit')) {
      const b = el.getBoundingClientRect();
      out[el.id] = { id: el.id, x: b.left, y: b.top, w: b.width, h: b.height };
    }
    return out;
  });
  let offset = { x: 0, y: 0 };
  if (driver.headed) {
    // Calibrate screen -> viewport offset with two real pointer moves.
    await page.evaluate(() => {
      window.__lastMove = null;
      addEventListener('pointermove', (e) => (window.__lastMove = [e.clientX, e.clientY]), true);
    });
    execFileSync('xdotool', ['mousemove', '500', '500', 'sleep', '0.05', 'mousemove', '520', '520']);
    await page.waitForFunction(() => window.__lastMove, null, { timeout: 5000 });
    await new Promise((r) => setTimeout(r, 50));
    const [cx, cy] = await page.evaluate(() => window.__lastMove);
    offset = { x: 520 - cx, y: 520 - cy };
  }
  return { ctx, page, targets, offset, isDetected: () => detected !== null, clearDetected: () => (detected = null) };
}

async function runOnce(driverName, steps) {
  const driver = DRIVERS[driverName];
  const { ctx, page, offset, isDetected, clearDetected } = await openPage(driver);
  // Plans are built against the same layout in every context.
  // Put the cursor at the plan's start point, then forget everything seen so far.
  if (driver.headed) execFileSync('xdotool', ['mousemove', String(offset.x + START.x), String(offset.y + START.y)]);
  else await page.mouse.move(START.x, START.y);
  await new Promise((r) => setTimeout(r, 150));
  const start = await page.evaluate(() => {
    window.__guard.reset();
    window.__bench.detections = [];
    window.__bench.events = 0;
    return (window.__bench.start = performance.now());
  });
  clearDetected();
  const wall0 = performance.now();
  await driver.run(page, steps, isDetected, { offset });
  const planMs = steps.length ? steps[steps.length - 1].t : 0;
  await new Promise((r) => setTimeout(r, isDetected() ? 50 : 400));
  const state = await page.evaluate(() => window.__bench);
  await ctx.close();
  const first = state.detections[0];
  return {
    detected: !!first,
    ttdMs: first ? Math.round(first.t - start) : null,
    detector: first?.detector ?? null,
    detectors: first?.detectors ?? [],
    speedup: first?.speedup ?? null,
    events: state.events,
    planMs: Math.round(planMs),
    wallMs: Math.round(performance.now() - wall0),
  };
}

// --- matrix --------------------------------------------------------------------------------
const results = { config: { ...config, out: undefined }, startedAt: new Date().toISOString(), agents: [], humans: [] };
const probe = await openPage(DRIVERS.playwright);
const targets = probe.targets;
await probe.ctx.close();

for (const driver of config.drivers) {
  for (const evasive of [false, true]) {
    for (const speed of config.speeds) {
      for (let trial = 0; trial < config.trials; trial++) {
        const steps = agentPlan({ targets, speed, evasive, seed: 1000 + trial * 31 + Math.round(speed * 10) });
        const r = await runOnce(driver, steps);
        results.agents.push({ driver, evasive, speed, trial, ...r });
        console.log(
          `${driver.padEnd(10)} ${(evasive ? 'evasive' : 'naive').padEnd(8)} ${String(speed).padStart(4)}x #${trial}  ` +
            (r.detected ? `DETECTED in ${r.ttdMs}ms by ${r.detector}` : `not detected (${r.planMs}ms plan)`),
        );
      }
    }
  }
}

for (const profile of Object.keys(HUMAN_PROFILES)) {
  for (let seed = 1; seed <= config.humanSeeds; seed++) {
    const steps = humanPlan({ targets, profile, seed });
    const r = await runOnce(config.humanDriver, steps);
    results.humans.push({ profile, seed, driver: config.humanDriver, ...r });
    console.log(`human ${profile.padEnd(13)} #${seed}  ` + (r.detected ? `FALSE POSITIVE: ${r.detector}` : `ok (${r.planMs}ms)`));
  }
}

results.finishedAt = new Date().toISOString();
fs.mkdirSync(path.dirname(config.out), { recursive: true });
fs.writeFileSync(config.out, JSON.stringify(results, null, 2));
console.log(`\n[bench] wrote ${path.relative(root, config.out)}`);

await headless.close();
await headed?.close();
server.close();

const fp = results.humans.filter((h) => h.detected).length;
if (env.BENCH_FAIL_ON_FP && fp > 0) {
  console.error(`[bench] ${fp} false positive(s)`);
  process.exit(1);
}
