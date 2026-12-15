export type {
  DetectionContext,
  Detector,
  Finding,
  InputKind,
  InputSample,
  SkydiveMode,
} from './types';
export { SkydiveDetectedError, isSkydiveError, SKYDIVE_ERROR_CODE, type SkydiveErrorInit } from './error';
export { onSkydive, offSkydive, clearSkydiveHandlers, emitSkydive, SKYDIVE_EVENT, type SkydiveHandler } from './global';
export { dispatchSkydive, type DispatchOptions } from './dispatch';
export { createAnalyzer, type Analyzer, type AnalyzerOptions } from './analyzer';
export { createSkydiveGuard, type GuardOptions, type ObservedSignal, type SkydiveGuard } from './guard';
export {
  rateWindow,
  minInterval,
  fittsLaw,
  timingRegularity,
  pointerTeleport,
  pointerPath,
  syntheticEvents,
  defaultDetectors,
  HUMAN_BASELINE_MS,
  DEFAULT_MAX_SPEEDUP,
  PHYSIOLOGICAL_MAX_PER_SECOND,
  type PerKind,
  type SpeedOptions,
  type FittsLawOptions,
  type RateWindowOptions,
  type MinIntervalOptions,
  type TimingRegularityOptions,
  type PointerTeleportOptions,
  type PointerPathOptions,
} from './detectors';
export { coefficientOfVariation, timingEntropy } from './stats';

declare global {
  interface WindowEventMap {
    skydive: CustomEvent<import('./error').SkydiveDetectedError>;
  }
}
