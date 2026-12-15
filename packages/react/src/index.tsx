import {
  createSkydiveGuard,
  onSkydive,
  type GuardOptions,
  type SkydiveDetectedError,
  type SkydiveGuard,
  type SkydiveHandler,
} from '@anti-skydive/core';
import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from 'react';

const GuardContext = createContext<SkydiveGuard | null>(null);

/**
 * Create a guard for the lifetime of the component. Options are read once on mount;
 * pass a new `key` to the component to re-create it. SSR-safe: nothing runs on the server.
 */
export function useSkydiveGuard(options: GuardOptions = {}): SkydiveGuard | null {
  const [guard, setGuard] = useState<SkydiveGuard | null>(null);
  const optionsRef = useRef(options);
  optionsRef.current = options;

  useEffect(() => {
    const g = createSkydiveGuard({
      ...optionsRef.current,
      onDetect: (e) => optionsRef.current.onDetect?.(e),
      report: (e) => optionsRef.current.report?.(e),
    });
    setGuard(g);
    return () => g.stop();
  }, []);

  return guard;
}

/** Subscribe to every detection from every guard (the global `onSkydive` registry). */
export function useOnSkydive(handler: SkydiveHandler): void {
  const ref = useRef(handler);
  ref.current = handler;
  useEffect(() => onSkydive((e) => ref.current(e)), []);
}

/** The most recent detection, as React state. */
export function useLastSkydive(): SkydiveDetectedError | null {
  const [last, setLast] = useState<SkydiveDetectedError | null>(null);
  useOnSkydive(setLast);
  return last;
}

export interface SkydiveProviderProps extends GuardOptions {
  children?: ReactNode;
}

/** Installs one app-wide guard and exposes it through {@link useSkydive}. */
export function SkydiveProvider({ children, ...options }: SkydiveProviderProps): JSX.Element {
  const guard = useSkydiveGuard(options);
  return <GuardContext.Provider value={guard}>{children}</GuardContext.Provider>;
}

/** Access the guard installed by the nearest {@link SkydiveProvider} (`null` during SSR / before mount). */
export function useSkydive(): SkydiveGuard | null {
  return useContext(GuardContext);
}

export type { GuardOptions, SkydiveDetectedError, SkydiveGuard, SkydiveHandler } from '@anti-skydive/core';
