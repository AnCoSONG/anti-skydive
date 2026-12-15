export type InputKind =
  | 'click'
  | 'pointerdown'
  | 'pointermove'
  | 'keydown'
  | 'input'
  | 'submit'
  | 'navigation'
  | 'scroll'
  | 'touch'
  | 'custom';

/** A single normalized input observation. Platform bindings convert native events into samples. */
export interface InputSample {
  kind: InputKind;
  /** Monotonic timestamp in milliseconds. */
  t: number;
  x?: number;
  y?: number;
  pointerType?: 'mouse' | 'touch' | 'pen' | string;
  /** `false` when the platform reports a synthetic (script-dispatched) event. */
  trusted?: boolean;
  /** Optional free-form label of the target (selector, route, view id...). */
  target?: string;
}

export interface Finding {
  /** Name of the detector that produced the finding. */
  detector: string;
  /** Human readable explanation. */
  reason: string;
  /** Confidence in [0, 1]. A detection fires when `score >= threshold`. */
  score: number;
  /** Estimated multiple of human speed, when measurable (e.g. `26` for 26x). */
  speedup?: number;
  details?: Record<string, unknown>;
}

export interface DetectionContext {
  /** Recent samples (oldest first), optionally filtered by kind. Includes the current sample. */
  history(kind?: InputKind | readonly InputKind[]): readonly InputSample[];
  readonly now: number;
}

/** A pluggable detection strategy. Detectors must be pure with respect to the context. */
export interface Detector {
  readonly name: string;
  /** Kinds this detector cares about. Omit to receive every sample. */
  readonly kinds?: readonly InputKind[];
  inspect(sample: InputSample, ctx: DetectionContext): Finding | null;
  reset?(): void;
}

export type SkydiveMode = 'throw' | 'event' | 'report';
