# Cross-platform contract

Every anti-skydive SDK (Web, iOS, Android) implements the **same concepts, names, defaults and algorithm**, so an R&D team can write one handling policy and one backend report schema for all clients.

The reference implementation is the Web core (`packages/core/src`). When in doubt, it wins.

## Names

| Concept | Web (TypeScript) | iOS (Swift) | Android (Kotlin) |
| --- | --- | --- | --- |
| Global error | `SkydiveDetectedError` (extends `Error`) | `SkydiveDetectedError` (`struct`, `Error`) | `SkydiveDetectedException` (extends `RuntimeException`), typealias `SkydiveDetectedError` |
| Register global handler | `onSkydive(handler) → unsubscribe` | `AntiSkydive.onSkydive { error in } → Cancellable` | `AntiSkydive.onSkydive { error -> } → Unsubscribe` |
| Remove handlers | `offSkydive(h)`, `clearSkydiveHandlers()` | `AntiSkydive.clearSkydiveHandlers()` | `AntiSkydive.clearSkydiveHandlers()` |
| Pure engine | `createAnalyzer(options)` | `SkydiveAnalyzer(options)` | `SkydiveAnalyzer(options)` |
| Platform binding | `createSkydiveGuard(options)` (DOM) | `SkydiveGuard` (UIKit `UIWindow` / SwiftUI modifier `.skydiveGuard()`) | `SkydiveGuard` (`Window.Callback` wrapper) |
| Sample | `InputSample` | `InputSample` | `InputSample` |
| Detector | `Detector` interface | `Detector` protocol | `Detector` interface |
| Finding | `Finding` | `Finding` | `Finding` |
| Mode | `'throw' \| 'event' \| 'report'` | `enum SkydiveMode { throw, event, report }` | `enum class SkydiveMode { THROW, EVENT, REPORT }` |

## Input kinds

`click`, `pointerdown`, `pointermove`, `keydown`, `input`, `submit`, `navigation`, `scroll`, `touch`, `custom`.

Native mapping: a tap is `touch` (on touch-down) and `click` (on touch-up inside); hardware keys are `keydown`; screen transitions are `navigation`; text changes are `input`.

## Sample shape

```ts
interface InputSample {
  kind: InputKind
  t: number            // monotonic milliseconds (performance.now / CACurrentMediaTime*1000 / SystemClock.uptimeMillis)
  x?: number; y?: number
  pointerType?: 'mouse' | 'touch' | 'pen'
  trusted?: boolean    // false = synthetic / injected
  target?: string
}
```

## Error shape

The error's JSON form is identical on every platform (`toJSON()` / `toMap()` / `Codable`):

```json
{
  "name": "SkydiveDetectedError",
  "code": "SKYDIVE_DETECTED",
  "message": "[anti-skydive] Superhuman click input detected by \"minInterval\": ...",
  "detector": "minInterval",
  "reason": "3 consecutive click intervals below 60ms (median 15.0ms)",
  "score": 0.97,
  "speedup": 26.7,
  "kind": "click",
  "source": "checkout",
  "timestamp": 1765771200000,
  "findings": [{ "detector": "minInterval", "reason": "...", "score": 0.97, "speedup": 26.7, "details": {} }]
}
```

- `detector` / `reason` / `score` come from the strongest finding (findings sorted by `score` desc).
- `speedup` is the **max** `speedup` over findings, or absent.
- `timestamp` is wall-clock epoch ms.

## Modes

Global handlers are **always** called first, in registration order; a throwing handler is caught and logged and never stops the others. Then the guard-local `onDetect` runs, then:

| Mode | Web | iOS | Android |
| --- | --- | --- | --- |
| `event` (default) | `window` `CustomEvent('skydive', { detail: error })` | `NotificationCenter` `.skydiveDetected` (`userInfo["error"]`) | `LocalBroadcast`-free: `AntiSkydive.events` `SharedFlow<SkydiveDetectedException>` |
| `throw` | error is thrown (from `feed()`/`record()`, or uncaught from the DOM listener → `window.onerror`) | `try analyzer.check(...)` throws / guard calls `fatalHandler` (default: no crash, logs) | exception thrown from `feed()`/`record()` |
| `report` | `report(error)` callback and/or `navigator.sendBeacon(reportUrl, json)` | `report` closure and/or POST `reportURL` | `report` lambda and/or POST `reportUrl` |

## Guard options & defaults

| Option | Default | Meaning |
| --- | --- | --- |
| `mode` | `event` | see above |
| `threshold` | `0.8` | a finding fires when `score >= threshold` |
| `historySize` | `512` | max samples kept |
| `historyMs` | `10000` | samples older than this are dropped |
| `cooldownMs` | `1000` | min time between two dispatched detections (detection still returned) |
| `block` | `false` | cancel the offending event and all following operations (not moves) for `blockForMs` |
| `blockForMs` | `2000` | |
| `source` | — | label copied to the error |
| `detectors` | defaults below | replaces defaults |
| `extraDetectors` | — | appended to defaults |

## Default detectors (algorithm)

Detectors receive the current sample and a context whose `history(kind?)` returns recent samples **including** the current one, oldest first. A detector only runs for its `kinds` (if set).

1. **`rateWindow`** `{ windowMs: 1000, maxEvents }` — count samples of the same kind with `t > now - windowMs`. If `count > max`: `score = clamp01(0.8 + (count/max - 1) * 0.4)`, `speedup = baseline / (windowMs / count)`.
   `maxEvents`: click 15, pointerdown 15, touch 15, keydown 25, input 30, submit 2, navigation 4.
2. **`minInterval`** `{ minMs, consecutive: 3 }` — take the last `consecutive` intervals of the same kind; if **all** are `< min`: `score = clamp01(0.85 + (1 - median/min) * 0.15)`, `speedup = baseline / median`.
   `minMs`: click 60, pointerdown 60, touch 60, keydown 25, input 20, submit 400, navigation 250.
3. **`timingRegularity`** `{ kinds: [click, pointerdown, touch, keydown], samples: 8, maxGapMs: 2000, maxCv: 0.06, minEntropy: 0.5 }` — last 8 intervals, all `<= maxGapMs`; if coefficient of variation (sample stddev / mean) `<= maxCv` **and** Shannon entropy of intervals in 10 ms bins `<= minEntropy` bits: `score = clamp01(0.8 + (1 - cv/maxCv) * 0.2)`.
4. **`pointerTeleport`** `{ maxSpeedPxPerMs: 8, minDistancePx: 40 }` — on `click`/`pointerdown` with coordinates and a non-touch/pen pointer: find the previous positioned non-touch sample among `pointermove/pointerdown/click`; `d = distance`, `dt = max(t - prev.t, 0.5)`; if `d >= minDistancePx` and `d/dt > maxSpeed`: `score = clamp01(0.85 + (speed/maxSpeed - 1) * 0.05)`. Touch is exempt (mobile SDKs typically disable it).
5. **`pointerPath`** `{ samples: 10, maxDeviationPx: 0.75, maxVelocityCv: 0.05, minLengthPx: 80 }` — last 10 non-touch moves; if the chord length `>= minLengthPx`, every point is within `maxDeviationPx` of the chord and per-step velocity CV `<= maxVelocityCv`: `score = 0.85`.
6. **`syntheticEvents`** (opt-in) — `trusted === false` ⇒ `score = 1`.

Human baselines for `speedup` (ms): click/pointerdown/touch 400, keydown/input 180, submit 3000, navigation 1500, default 400.

## Conformance vectors

Each SDK should pass these (the Web suite does, see `packages/core/test`):

- Clicks at `t = 0, 10, 20, 30` with `minInterval` only → detection on the 4th, `speedup ≈ 40`.
- Clicks every 300 ms (9 samples) with `timingRegularity` only → detection on the 9th.
- Clicks at `0, 45, 700, 1300, 1345, 2100` with `minInterval` → no detection.
- `pointermove (10,10) @0` then mouse `click (800,500) @5` with `pointerTeleport` → detection; same with `pointerType: touch` → none.
- 6 clicks at `0..500` step 100 with `rateWindow({ maxEvents: { click: 5 } })` → detection on the 6th only.
