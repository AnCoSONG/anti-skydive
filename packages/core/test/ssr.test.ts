// @vitest-environment node
import { describe, expect, it } from 'vitest';
import { createSkydiveGuard, minInterval } from '../src';

describe('SSR', () => {
  it('creates an inert guard without window', () => {
    expect(typeof window).toBe('undefined');
    let t = 0;
    const guard = createSkydiveGuard({ now: () => (t += 5), detectors: [minInterval({ sameSpotPx: 0 })] });
    expect(guard.running).toBe(false);
    let err = null;
    for (let i = 0; i < 5; i++) err = guard.record('click') ?? err;
    expect(err?.detector).toBe('minInterval');
  });
});
