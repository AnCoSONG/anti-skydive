// @vitest-environment happy-dom
import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  clearSkydiveHandlers,
  createSkydiveGuard,
  isSkydiveError,
  minInterval,
  onSkydive,
  SkydiveDetectedError,
} from '../src';

afterEach(() => clearSkydiveHandlers());

function clock() {
  let t = 0;
  return { now: () => t, tick: (ms: number) => (t += ms) };
}

function burst(target: EventTarget, c: ReturnType<typeof clock>, n: number, gap = 10) {
  for (let i = 0; i < n; i++) {
    c.tick(gap);
    target.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, clientX: 5, clientY: 5 }));
  }
}

describe('createSkydiveGuard', () => {
  it('event mode: calls global handlers and dispatches a window "skydive" event', () => {
    const c = clock();
    const handler = vi.fn();
    const off = onSkydive(handler);
    const listener = vi.fn();
    window.addEventListener('skydive', listener);
    const guard = createSkydiveGuard({ now: c.now, detectors: [minInterval({ sameSpotPx: 0 })] });
    burst(document.body, c, 5);
    expect(handler).toHaveBeenCalledTimes(1);
    expect(handler.mock.calls[0]![0]).toBeInstanceOf(SkydiveDetectedError);
    expect(listener).toHaveBeenCalledTimes(1);
    expect(guard.lastError?.code).toBe('SKYDIVE_DETECTED');
    guard.stop();
    off();
    window.removeEventListener('skydive', listener);
  });

  it('throw mode: throws from feed()/record()', () => {
    const c = clock();
    const guard = createSkydiveGuard({ now: c.now, mode: 'throw', autoStart: false, detectors: [minInterval({ sameSpotPx: 0 })] });
    let caught: unknown;
    try {
      for (let i = 0; i < 5; i++) {
        c.tick(5);
        guard.record('click');
      }
    } catch (e) {
      caught = e;
    }
    expect(isSkydiveError(caught)).toBe(true);
  });

  it('report mode: calls report() and does not dispatch events', () => {
    const c = clock();
    const report = vi.fn();
    const listener = vi.fn();
    window.addEventListener('skydive', listener);
    const guard = createSkydiveGuard({ now: c.now, mode: 'report', report, autoStart: false, detectors: [minInterval({ sameSpotPx: 0 })] });
    for (let i = 0; i < 5; i++) {
      c.tick(5);
      guard.record('click');
    }
    expect(report).toHaveBeenCalledTimes(1);
    expect(listener).not.toHaveBeenCalled();
    window.removeEventListener('skydive', listener);
  });

  it('cooldown limits dispatches while every detection is still returned', () => {
    const c = clock();
    const handler = vi.fn();
    onSkydive(handler);
    const guard = createSkydiveGuard({ now: c.now, autoStart: false, cooldownMs: 1000, detectors: [minInterval({ sameSpotPx: 0 })] });
    const results = [];
    for (let i = 0; i < 20; i++) {
      c.tick(5);
      results.push(guard.record('click'));
    }
    expect(results.filter(Boolean).length).toBeGreaterThan(1);
    expect(handler).toHaveBeenCalledTimes(1);
  });

  it('block: cancels the offending event and keeps blocking for blockForMs', () => {
    const c = clock();
    const guard = createSkydiveGuard({ now: c.now, block: true, blockForMs: 500, detectors: [minInterval({ sameSpotPx: 0 })] });
    const appClicks = vi.fn();
    document.body.addEventListener('click', appClicks);
    burst(document.body, c, 5);
    expect(appClicks).toHaveBeenCalledTimes(4);
    c.tick(300);
    document.body.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
    expect(appClicks).toHaveBeenCalledTimes(4);
    expect(guard.blocking).toBe(true);
    c.tick(600);
    expect(guard.blocking).toBe(false);
    guard.stop();
    document.body.removeEventListener('click', appClicks);
  });

  it('stop() removes listeners', () => {
    const c = clock();
    const handler = vi.fn();
    onSkydive(handler);
    const guard = createSkydiveGuard({ now: c.now, detectors: [minInterval({ sameSpotPx: 0 })] });
    guard.stop();
    expect(guard.running).toBe(false);
    burst(document.body, c, 10);
    expect(handler).not.toHaveBeenCalled();
  });

  it('a throwing global handler does not break others', () => {
    const c = clock();
    const spy = vi.spyOn(console, 'error').mockImplementation(() => {});
    const good = vi.fn();
    onSkydive(() => {
      throw new Error('boom');
    });
    onSkydive(good);
    const guard = createSkydiveGuard({ now: c.now, autoStart: false, detectors: [minInterval({ sameSpotPx: 0 })] });
    for (let i = 0; i < 5; i++) {
      c.tick(5);
      guard.record('click');
    }
    expect(good).toHaveBeenCalledTimes(1);
    spy.mockRestore();
  });

  it('serializes to JSON', () => {
    const c = clock();
    const guard = createSkydiveGuard({ now: c.now, autoStart: false, detectors: [minInterval({ sameSpotPx: 0 })] });
    let err = null;
    for (let i = 0; i < 5; i++) {
      c.tick(5);
      err = guard.record('click') ?? err;
    }
    const json = JSON.parse(JSON.stringify(err));
    expect(json).toMatchObject({ name: 'SkydiveDetectedError', code: 'SKYDIVE_DETECTED', detector: 'minInterval', kind: 'click' });
  });
});
