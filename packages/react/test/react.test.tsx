// @vitest-environment happy-dom
import { act, useEffect } from 'react';
import { createRoot } from 'react-dom/client';
import { renderToString } from 'react-dom/server';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearSkydiveHandlers, minInterval } from '@anti-skydive/core';
import { SkydiveProvider, useLastSkydive, useOnSkydive, useSkydive } from '../src';

(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

afterEach(() => clearSkydiveHandlers());

function burst(n: number, step: () => void) {
  for (let i = 0; i < n; i++) {
    step();
    document.body.dispatchEvent(new MouseEvent('click', { bubbles: true }));
  }
}

describe('@anti-skydive/react', () => {
  it('SkydiveProvider installs a guard; hooks see detections', async () => {
    let t = 0;
    const seen = vi.fn();
    let last: string | undefined;
    let guardRunning = false;

    function Probe() {
      const guard = useSkydive();
      const err = useLastSkydive();
      useOnSkydive(seen);
      useEffect(() => {
        guardRunning = !!guard?.running;
      }, [guard]);
      last = err?.detector;
      return null;
    }

    const el = document.createElement('div');
    document.body.appendChild(el);
    const root = createRoot(el);
    await act(async () => {
      root.render(
        <SkydiveProvider now={() => t} detectors={[minInterval({ sameSpotPx: 0 })]}>
          <Probe />
        </SkydiveProvider>,
      );
    });
    expect(guardRunning).toBe(true);
    await act(async () => burst(5, () => (t += 5)));
    expect(seen).toHaveBeenCalledTimes(1);
    expect(last).toBe('minInterval');
    await act(async () => root.unmount());
  });

  it('renders on the server without touching window', () => {
    const html = renderToString(
      <SkydiveProvider>
        <p>ok</p>
      </SkydiveProvider>,
    );
    expect(html).toContain('ok');
  });
});
