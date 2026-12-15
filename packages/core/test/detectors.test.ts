import { describe, expect, it } from 'vitest';
import {
  createAnalyzer,
  minInterval,
  pointerPath,
  pointerTeleport,
  rateWindow,
  syntheticEvents,
  timingRegularity,
  type InputSample,
} from '../src';
import { humanSession, skydiveSession } from './sim';

function run(samples: InputSample[], detectors = undefined as Parameters<typeof createAnalyzer>[0]) {
  const a = createAnalyzer(detectors);
  return samples.map((s) => a.feed(s)).filter(Boolean);
}

describe('default detectors', () => {
  it('never flag a simulated human across many seeds', () => {
    for (let seed = 1; seed <= 25; seed++) {
      expect(run(humanSession(40, seed))).toHaveLength(0);
    }
  });

  it('flag a 26x skydive session', () => {
    const errors = run(skydiveSession(30));
    expect(errors.length).toBeGreaterThan(0);
    expect(errors[0]!.detector).toBe('pointerTeleport');
    expect(errors.some((e) => (e!.speedup ?? 0) > 20)).toBe(true);
  });
});

describe('rateWindow', () => {
  it('fires when more than maxEvents happen within the window', () => {
    const a = createAnalyzer({ detectors: [rateWindow({ windowMs: 1000, maxEvents: { click: 5 } })] });
    const res = [0, 100, 200, 300, 400, 500].map((t) => a.feed({ kind: 'click', t }));
    expect(res.slice(0, 5).every((r) => r === null)).toBe(true);
    expect(res[5]?.detector).toBe('rateWindow');
  });

  it('ignores kinds without a limit', () => {
    const a = createAnalyzer({ detectors: [rateWindow()] });
    for (let t = 0; t < 200; t++) expect(a.feed({ kind: 'pointermove', t })).toBeNull();
  });
});

describe('minInterval', () => {
  it('requires N consecutive too-fast intervals', () => {
    const a = createAnalyzer({ detectors: [minInterval({ consecutive: 3 })] });
    expect(a.feed({ kind: 'click', t: 0 })).toBeNull();
    expect(a.feed({ kind: 'click', t: 10 })).toBeNull();
    expect(a.feed({ kind: 'click', t: 20 })).toBeNull();
    const err = a.feed({ kind: 'click', t: 30 });
    expect(err?.detector).toBe('minInterval');
    expect(err?.speedup).toBeCloseTo(40, 0);
  });

  it('a single human double-click is fine', () => {
    const a = createAnalyzer({ detectors: [minInterval()] });
    for (const t of [0, 45, 700, 1300, 1345, 2100]) expect(a.feed({ kind: 'click', t })).toBeNull();
  });

  it('supports per-kind overrides', () => {
    const a = createAnalyzer({ detectors: [minInterval({ minMs: { keydown: 100 }, consecutive: 2 })] });
    a.feed({ kind: 'keydown', t: 0 });
    a.feed({ kind: 'keydown', t: 80 });
    expect(a.feed({ kind: 'keydown', t: 160 })?.detector).toBe('minInterval');
  });
});

describe('timingRegularity', () => {
  it('flags metronome-like timing even at human-ish speed', () => {
    const a = createAnalyzer({ detectors: [timingRegularity({ samples: 8 })] });
    let err = null;
    for (let i = 0; i <= 8; i++) err = a.feed({ kind: 'click', t: i * 300 });
    expect(err?.detector).toBe('timingRegularity');
  });

  it('accepts natural jitter', () => {
    const a = createAnalyzer({ detectors: [timingRegularity()] });
    const ts = [0, 310, 590, 1010, 1260, 1700, 1950, 2400, 2610, 3100];
    for (const t of ts) expect(a.feed({ kind: 'click', t })).toBeNull();
  });
});

describe('pointerTeleport', () => {
  it('flags a click far from the last pointer position with no movement', () => {
    const a = createAnalyzer({ detectors: [pointerTeleport()] });
    a.feed({ kind: 'pointermove', t: 0, x: 10, y: 10, pointerType: 'mouse' });
    const err = a.feed({ kind: 'click', t: 5, x: 800, y: 500, pointerType: 'mouse' });
    expect(err?.detector).toBe('pointerTeleport');
  });

  it('exempts touch', () => {
    const a = createAnalyzer({ detectors: [pointerTeleport()] });
    a.feed({ kind: 'click', t: 0, x: 10, y: 10, pointerType: 'touch' });
    expect(a.feed({ kind: 'click', t: 5, x: 800, y: 500, pointerType: 'touch' })).toBeNull();
  });

  it('accepts a fast but continuous human flick', () => {
    const a = createAnalyzer({ detectors: [pointerTeleport()] });
    a.feed({ kind: 'pointermove', t: 0, x: 0, y: 0, pointerType: 'mouse' });
    a.feed({ kind: 'pointermove', t: 100, x: 400, y: 0, pointerType: 'mouse' });
    expect(a.feed({ kind: 'click', t: 200, x: 405, y: 2, pointerType: 'mouse' })).toBeNull();
  });
});

describe('pointerPath', () => {
  it('flags perfectly linear constant-speed paths', () => {
    const a = createAnalyzer({ detectors: [pointerPath()] });
    let err = null;
    for (let i = 0; i < 10; i++) err = a.feed({ kind: 'pointermove', t: i * 16, x: i * 20, y: i * 10, pointerType: 'mouse' });
    expect(err?.detector).toBe('pointerPath');
  });
});

describe('syntheticEvents', () => {
  it('flags untrusted events only', () => {
    const a = createAnalyzer({ detectors: [syntheticEvents()] });
    expect(a.feed({ kind: 'click', t: 0, trusted: true })).toBeNull();
    expect(a.feed({ kind: 'click', t: 1, trusted: false })?.detector).toBe('syntheticEvents');
  });
});

describe('analyzer', () => {
  it('honours threshold', () => {
    const a = createAnalyzer({ detectors: [syntheticEvents()], threshold: 1.01 });
    expect(a.feed({ kind: 'click', t: 0, trusted: false })).toBeNull();
    expect(a.inspect({ kind: 'click', t: 1, trusted: false })).toHaveLength(1);
  });

  it('supports custom detectors', () => {
    const a = createAnalyzer({
      extraDetectors: [
        {
          name: 'noPaste',
          kinds: ['custom'],
          inspect: (s) => (s.target === 'paste' ? { detector: 'noPaste', reason: 'pasted', score: 0.9 } : null),
        },
      ],
    });
    expect(a.feed({ kind: 'custom', t: 0, target: 'paste' })?.detector).toBe('noPaste');
  });

  it('bounds history and supports reset', () => {
    const a = createAnalyzer({ detectors: [minInterval()], historySize: 2 });
    for (let i = 0; i < 10; i++) expect(a.feed({ kind: 'click', t: i })).toBeNull();
    a.reset();
  });
});
