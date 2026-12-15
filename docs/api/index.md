# Core API — `@anti-skydive/core`

```ts
import {
  createSkydiveGuard, createAnalyzer,
  onSkydive, offSkydive, clearSkydiveHandlers, emitSkydive, dispatchSkydive,
  SkydiveDetectedError, isSkydiveError, SKYDIVE_ERROR_CODE, SKYDIVE_EVENT,
  rateWindow, minInterval, fittsLaw, timingRegularity, pointerTeleport, pointerPath, syntheticEvents, defaultDetectors,
  DEFAULT_MAX_SPEEDUP, HUMAN_BASELINE_MS, PHYSIOLOGICAL_MAX_PER_SECOND,
} from '@anti-skydive/core'
```

## `createSkydiveGuard(options?)`

Attaches capture-phase listeners and routes detections. Returns a `SkydiveGuard`.

| Option | Type | Default | Description |
| --- | --- | --- | --- |
| `mode` | `'throw' \| 'event' \| 'report'` | `'event'` | What happens after global handlers run |
| `block` | `boolean` | `false` | Cancel the offending event and subsequent discrete input for `blockForMs` |
| `blockForMs` | `number` | `2000` | |
| `cooldownMs` | `number` | `1000` | Min time between dispatched detections |
| `target` | `EventTarget` | `window` | Where to listen |
| `observe` | `ObservedSignal[]` | all | `click`, `pointerdown`, `pointermove`, `keydown`, `input`, `submit`, `navigation`, `touch` |
| `onDetect` | `(err) => void` | — | Guard-local handler (after global ones) |
| `report` | `(err) => void` | — | Called in `report` mode |
| `reportUrl` | `string` | — | In `report` mode, `sendBeacon` the JSON here |
| `source` | `string` | — | Label copied to `err.source` |
| `autoStart` | `boolean` | `true` | |
| `now` | `() => number` | `performance.now` | Clock (tests) |
| …`AnalyzerOptions` | | | see below |

```ts
interface SkydiveGuard {
  start(): void
  stop(): void
  record(kind: InputKind, extra?: Partial<InputSample>): SkydiveDetectedError | null
  feed(sample: InputSample, event?: Event): SkydiveDetectedError | null
  reset(): void
  readonly analyzer: Analyzer
  readonly running: boolean
  readonly blocking: boolean
  readonly lastError: SkydiveDetectedError | null
}
```

`navigation` observation wraps `history.pushState`/`replaceState` (restored on `stop()`) and listens to `popstate`/`hashchange`. With `block: true`, blocked `pushState` calls are skipped.

## `createAnalyzer(options?)`

The pure engine, usable anywhere (workers, Node, React Native, tests).

| Option | Default | |
| --- | --- | --- |
| `maxSpeedup` | `3` | Max sustained multiple of typical human speed; all default speed thresholds derive from it |
| `baselineMs` | `HUMAN_BASELINE_MS` | Per-kind typical human interval (ms) |
| `detectors` | `defaultDetectors({ maxSpeedup, baselineMs })` | Replace the detector list |
| `extraDetectors` | — | Append to defaults |
| `threshold` | `0.8` | Fire when any `finding.score >= threshold` |
| `historySize` | `512` | |
| `historyMs` | `10000` | |
| `source` | — | |

```ts
interface Analyzer {
  feed(sample: InputSample): SkydiveDetectedError | null // never throws
  inspect(sample: InputSample): Finding[]                // all findings, below threshold too
  reset(): void
}
```

## Global handlers

```ts
onSkydive(handler: (err: SkydiveDetectedError) => void): () => void
offSkydive(handler): void
clearSkydiveHandlers(): void
emitSkydive(err): void                       // deliver to all handlers
dispatchSkydive(err, { mode, onDetect, report, reportUrl }): void  // handlers + mode
```

## `SkydiveDetectedError`

```ts
class SkydiveDetectedError extends Error {
  name: 'SkydiveDetectedError'
  code: 'SKYDIVE_DETECTED'
  detector: string          // strongest finding
  reason: string
  score: number
  speedup?: number          // ≈ multiple of human speed
  kind: InputKind
  sample: InputSample
  findings: Finding[]       // sorted by score desc
  source?: string
  timestamp: number         // epoch ms
  toJSON(): object
}
isSkydiveError(x: unknown): x is SkydiveDetectedError // cross-realm safe
```

## Types

```ts
type InputKind = 'click' | 'pointerdown' | 'pointermove' | 'keydown' | 'input'
               | 'submit' | 'navigation' | 'scroll' | 'touch' | 'custom'

interface InputSample { kind: InputKind; t: number; x?: number; y?: number;
                        pointerType?: string; trusted?: boolean; target?: string }

interface Finding { detector: string; reason: string; score: number;
                    speedup?: number; details?: Record<string, unknown> }
```

See [Detectors](./detectors) for every strategy and its options.
