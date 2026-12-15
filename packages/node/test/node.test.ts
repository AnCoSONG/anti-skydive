import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearSkydiveHandlers, onSkydive } from '@anti-skydive/core';
import { createRequestGuard, skydiveMiddleware } from '../src';

afterEach(() => clearSkydiveHandlers());

describe('createRequestGuard', () => {
  it('tracks clients independently', () => {
    const g = createRequestGuard();
    let hit = null;
    for (let i = 0; i < 6; i++) hit = g.check('bot', 'submit', i * 20) ?? hit;
    for (let i = 0; i < 6; i++) expect(g.check(`human-${i}`, 'submit', i * 20)).toBeNull();
    expect(hit?.source).toBe('bot');
  });

  it('notifies global handlers once per cooldown', () => {
    const h = vi.fn();
    onSkydive(h);
    const g = createRequestGuard({ cooldownMs: 1000 });
    for (let i = 0; i < 30; i++) g.check('bot', 'navigation', i * 10);
    expect(h).toHaveBeenCalledTimes(1);
  });

  it('evicts least-recently-seen clients', () => {
    const g = createRequestGuard({ maxClients: 2 });
    g.check('a', 'navigation', 0);
    g.check('b', 'navigation', 0);
    g.check('c', 'navigation', 0);
    expect(g.size).toBe(2);
  });
});

describe('skydiveMiddleware', () => {
  function call(mw: ReturnType<typeof skydiveMiddleware>, method = 'POST') {
    const res = { statusCode: 200, setHeader: vi.fn(), end: vi.fn() };
    const next = vi.fn();
    const req: Record<string, unknown> = { method, headers: { 'x-forwarded-for': '1.2.3.4, 10.0.0.1' } };
    mw(req, res, next);
    return { res, next, req };
  }

  it('rejects bursts with 429', () => {
    let t = 0;
    const mw = skydiveMiddleware({ now: () => (t += 10) });
    const results = Array.from({ length: 6 }, () => call(mw));
    expect(results[0]!.next).toHaveBeenCalledWith();
    const last = results[5]!;
    expect(last.res.statusCode).toBe(429);
    expect(JSON.parse(last.res.end.mock.calls[0]![0])).toMatchObject({ code: 'SKYDIVE_DETECTED' });
  });

  it('next mode forwards the error', () => {
    let t = 0;
    const mw = skydiveMiddleware({ now: () => (t += 10), action: 'next' });
    const results = Array.from({ length: 6 }, () => call(mw));
    expect(results[5]!.next.mock.calls[0]![0]).toMatchObject({ name: 'SkydiveDetectedError' });
  });
});
