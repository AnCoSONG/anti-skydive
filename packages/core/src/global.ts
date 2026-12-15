import type { SkydiveDetectedError } from './error';

export type SkydiveHandler = (error: SkydiveDetectedError) => void;

interface Registry {
  handlers: Set<SkydiveHandler>;
}

const KEY = Symbol.for('anti-skydive.registry');

function registry(): Registry {
  const g = globalThis as unknown as Record<symbol, Registry | undefined>;
  let r = g[KEY];
  if (!r) {
    r = { handlers: new Set() };
    g[KEY] = r;
  }
  return r;
}

/**
 * Register a global handler invoked for every detection, from every guard, in every mode.
 * The registry lives on `globalThis`, so duplicated bundles share it.
 * @returns an unsubscribe function.
 */
export function onSkydive(handler: SkydiveHandler): () => void {
  registry().handlers.add(handler);
  return () => offSkydive(handler);
}

export function offSkydive(handler: SkydiveHandler): void {
  registry().handlers.delete(handler);
}

export function clearSkydiveHandlers(): void {
  registry().handlers.clear();
}

/** Deliver an error to every global handler. A throwing handler never breaks the others. */
export function emitSkydive(error: SkydiveDetectedError): void {
  for (const handler of [...registry().handlers]) {
    try {
      handler(error);
    } catch (e) {
      if (typeof console !== 'undefined') console.error('[anti-skydive] onSkydive handler failed', e);
    }
  }
}

export const SKYDIVE_EVENT = 'skydive' as const;
