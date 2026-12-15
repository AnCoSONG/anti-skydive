import { createAnalyzer, type Analyzer, type AnalyzerOptions } from './analyzer';
import { dispatchSkydive, type DispatchOptions } from './dispatch';
import type { SkydiveDetectedError } from './error';
import type { InputKind, InputSample } from './types';

export interface GuardOptions extends AnalyzerOptions, DispatchOptions {
  /** Where to listen. Default `window`. Events are captured, so nothing escapes the guard. */
  target?: EventTarget;
  /** Which DOM signals to observe. Default: all of them. */
  observe?: readonly ObservedSignal[];
  /**
   * Cancel (`preventDefault` + `stopImmediatePropagation`) the offending event, and every
   * following operation for `blockForMs`. Default `false`.
   */
  block?: boolean;
  /** How long to keep blocking after a detection. Default `2000`. */
  blockForMs?: number;
  /** Minimum time between two dispatched detections (blocking is unaffected). Default `1000`. */
  cooldownMs?: number;
  /** Start listening immediately. Default `true`. */
  autoStart?: boolean;
  /** Monotonic clock, overridable for tests. Default `performance.now`. */
  now?: () => number;
}

export type ObservedSignal = 'click' | 'pointerdown' | 'pointermove' | 'keydown' | 'input' | 'submit' | 'navigation' | 'touch';

export interface SkydiveGuard {
  start(): void;
  stop(): void;
  /** Manually record an operation (custom actions, router transitions, API calls...). */
  record(kind: InputKind, extra?: Partial<Omit<InputSample, 'kind'>>): SkydiveDetectedError | null;
  /** Feed a fully-formed sample. */
  feed(sample: InputSample, event?: Event): SkydiveDetectedError | null;
  reset(): void;
  readonly analyzer: Analyzer;
  readonly running: boolean;
  /** Last dispatched detection, if any. */
  readonly lastError: SkydiveDetectedError | null;
  /** `true` while the guard is blocking input after a detection. */
  readonly blocking: boolean;
}

const ALL: readonly ObservedSignal[] = ['click', 'pointerdown', 'pointermove', 'keydown', 'input', 'submit', 'navigation', 'touch'];

const defaultNow = (): number =>
  typeof performance !== 'undefined' && typeof performance.now === 'function' ? performance.now() : Date.now();

/**
 * Attach anti-skydive to the DOM. SSR-safe: on the server it is an inert guard that
 * still accepts `record()` / `feed()`.
 */
export function createSkydiveGuard(options: GuardOptions = {}): SkydiveGuard {
  const analyzer = createAnalyzer(options);
  const now = options.now ?? defaultNow;
  const cooldownMs = options.cooldownMs ?? 1000;
  const blockForMs = options.blockForMs ?? 2000;
  const observe = options.observe ?? ALL;

  let running = false;
  let lastError: SkydiveDetectedError | null = null;
  let lastDispatchAt = -Infinity;
  let blockUntil = -Infinity;
  const cleanups: Array<() => void> = [];

  function block(event: Event | undefined): void {
    if (!event) return;
    if (event.cancelable) event.preventDefault();
    event.stopImmediatePropagation();
  }

  function feed(sample: InputSample, event?: Event): SkydiveDetectedError | null {
    const error = analyzer.feed(sample);
    const blocking = options.block && sample.t < blockUntil;
    if (!error) {
      if (blocking && sample.kind !== 'pointermove') block(event);
      return null;
    }
    if (options.block) {
      blockUntil = sample.t + blockForMs;
      block(event);
    }
    if (sample.t - lastDispatchAt < cooldownMs) return error;
    lastDispatchAt = sample.t;
    lastError = error;
    dispatchSkydive(error, options);
    return error;
  }

  function listen<K extends keyof WindowEventMap>(
    target: EventTarget,
    type: K | string,
    toSample: (e: Event) => InputSample | null,
    passive = false,
  ): void {
    const handler = (e: Event): void => {
      const sample = toSample(e);
      if (sample) feed(sample, e);
    };
    const opts: AddEventListenerOptions = { capture: true, passive };
    target.addEventListener(type, handler, opts);
    cleanups.push(() => target.removeEventListener(type, handler, opts));
  }

  const pointer =
    (kind: InputKind) =>
    (e: Event): InputSample => {
      const p = e as PointerEvent;
      return {
        kind,
        t: now(),
        x: p.clientX,
        y: p.clientY,
        pointerType: p.pointerType || 'mouse',
        trusted: e.isTrusted,
      };
    };
  const plain =
    (kind: InputKind) =>
    (e: Event): InputSample => ({ kind, t: now(), trusted: e.isTrusted });

  function start(): void {
    if (running || typeof window === 'undefined') return;
    const target = options.target ?? window;
    running = true;
    for (const signal of observe) {
      switch (signal) {
        case 'click':
          listen(target, 'click', pointer('click'));
          break;
        case 'pointerdown':
          listen(target, 'pointerdown', pointer('pointerdown'));
          break;
        case 'pointermove':
          listen(target, 'pointermove', pointer('pointermove'), true);
          break;
        case 'touch':
          listen(target, 'touchstart', (e) => {
            const t = (e as TouchEvent).touches?.[0];
            return { kind: 'touch', t: now(), x: t?.clientX, y: t?.clientY, pointerType: 'touch', trusted: e.isTrusted };
          });
          break;
        case 'keydown':
          listen(target, 'keydown', (e) => ((e as KeyboardEvent).repeat ? null : plain('keydown')(e)));
          break;
        case 'input':
          listen(target, 'input', plain('input'));
          break;
        case 'submit':
          listen(target, 'submit', plain('submit'));
          break;
        case 'navigation':
          listen(window, 'popstate', plain('navigation'));
          listen(window, 'hashchange', plain('navigation'));
          patchHistory();
          break;
      }
    }
  }

  function patchHistory(): void {
    if (typeof history === 'undefined') return;
    const original = { push: history.pushState, replace: history.replaceState };
    const wrap = (fn: History['pushState']): History['pushState'] =>
      function (this: History, ...args: Parameters<History['pushState']>) {
        const blocked = feed({ kind: 'navigation', t: now(), trusted: true }) && options.block;
        if (!blocked) fn.apply(this, args);
      };
    history.pushState = wrap(original.push);
    history.replaceState = wrap(original.replace);
    cleanups.push(() => {
      history.pushState = original.push;
      history.replaceState = original.replace;
    });
  }

  function stop(): void {
    while (cleanups.length) cleanups.pop()!();
    running = false;
  }

  const guard: SkydiveGuard = {
    start,
    stop,
    feed,
    record(kind, extra = {}) {
      return feed({ t: now(), ...extra, kind });
    },
    reset() {
      analyzer.reset();
      lastError = null;
      lastDispatchAt = -Infinity;
      blockUntil = -Infinity;
    },
    analyzer,
    get running() {
      return running;
    },
    get lastError() {
      return lastError;
    },
    get blocking() {
      return now() < blockUntil;
    },
  };

  if (options.autoStart !== false) start();
  return guard;
}
