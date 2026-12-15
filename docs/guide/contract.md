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
| `maxSpeedup` | `3` | max sustained multiple of typical human speed; all speed thresholds derive from it |
| `baselineMs` | see below | per-kind human baselines (ms) |
| `threshold` | `0.8` | a finding fires when `score >= threshold` |
| `historySize` | `512` | max samples kept |
| `historyMs` | `10000` | samples older than this are dropped |
| `cooldownMs` | `1000` | min time between two dispatched detections (detection still returned) |
| `block` | `false` | cancel the offending event and all following operations (not moves) for `blockForMs` |
| `blockForMs` | `2000` | |
| `source` | — | label copied to the error |
| `detectors` | defaults below | replaces defaults |
| `extraDetectors` | — | appended to defaults |

## Speed limit: `maxSpeedup`

All speed thresholds derive from **one** option, `maxSpeedup` (default **3**): input is superhuman when it is *sustained* faster than `maxSpeedup ×` a typical human doing the same operation.

- Human baselines `HUMAN_BASELINE_MS` (typical interval between two deliberate operations): click / pointerdown / touch **400**, keydown / input **180**, submit **3000**, navigation **1500**, default 400. Overridable via `baselineMs`.
- Derived min interval: `minMs(kind) = baseline(kind) / maxSpeedup` → at 3×: click 133, key 60, input 60, submit 1000, navigation 500 ms.
- Rationale for 3: practised power users run ~1.5–2× the typical cadence; 3× leaves headroom so they are never flagged while agents (marketed at 10–50×) are caught early. Lower it (e.g. 2) for high-value flows, raise it for games.
- Physiological ceiling `PHYSIOLOGICAL_MAX_PER_SECOND` for repetitive same-spot pointer input (spam-clicking): click / pointerdown / touch **15/s**. Absolute — does **not** scale with `maxSpeedup`.
- Speed-independent detectors (`timingRegularity`, `pointerTeleport`, `pointerPath`, `syntheticEvents`) ignore `maxSpeedup`.
- `speedup` on findings is always `baseline / observedInterval` (or human time / observed time for Fitts).

## Default detectors (algorithm)

Detectors receive the current sample and a context whose `history(kind?)` returns recent samples **including** the current one, oldest first. A detector only runs for its `kinds` (if set). Default list (order matters only for tie-breaking): `rateWindow, minInterval, fittsLaw, timingRegularity, pointerTeleport, pointerPath`.

1. **`rateWindow`** `{ windowMs: 2000, maxSpeedup, baselineMs, maxEvents? }` — limit per kind: explicit `maxEvents[kind]` if given; else for click/pointerdown/touch `ceil(PHYSIOLOGICAL_MAX_PER_SECOND × windowMs / 1000)` (= 30); else for keydown/input/submit/navigation `max(1, ceil(windowMs / (baseline / maxSpeedup)))` (at 3×: key 34, input 34, submit 2, navigation 4); pointermove/scroll/custom: no limit. Count same-kind samples with `t > now − windowMs`; if `count > limit`: `score = clamp01(0.8 + (count/limit − 1) × 0.4)`, `speedup = baseline / (windowMs / count)`.
2. **`minInterval`** `{ maxSpeedup, baselineMs, minMs?, consecutive: { keydown: 6, input: 6, default: 4 }, sameSpotPx: 24 }` — limit = explicit `minMs[kind]` or `baseline / maxSpeedup` (none for pointermove/scroll/custom). Take the last `consecutive[kind] + 1` same-kind samples. For click/pointerdown/touch, if any adjacent pair has coordinates and is closer than `sameSpotPx`, return no finding (same-spot repeats are human). If **all** `consecutive` intervals are `< limit`: `score = clamp01(0.85 + (1 − median/limit) × 0.15)`, `speedup = baseline / median`.
3. **`fittsLaw`** *(new)* `{ maxSpeedup, aMs: 250, bMs: 150, targetWidthPx: 48, minDistancePx: 48, violations: 2, window: 3 }` — kinds `[click]`, mouse/pen only (skip touch), needs coordinates. Take the last `window + 1` positioned clicks. For each adjacent pair with `D ≥ minDistancePx`: `human = aMs + bMs × log2(D / targetWidthPx + 1)`, `dt = max(t₂ − t₁, 1)`; violation if `dt < human / maxSpeedup` (ratio `human / dt`). Fire only if `violations ≥ 2` **and** the latest pair is a violation: `speedup = median(ratios)`, `score = clamp01(0.82 + min(speedup/maxSpeedup − 1, 1) × 0.15)`.
4. **`timingRegularity`** `{ kinds: [click, pointerdown, touch, keydown], samples: 8, maxGapMs: 2000, maxCv: 0.06, minEntropy: 0.5 }` — last 8 intervals, all `<= maxGapMs`; if coefficient of variation (sample stddev / mean) `<= maxCv` **and** Shannon entropy of intervals in 10 ms bins `<= minEntropy` bits: `score = clamp01(0.8 + (1 − cv/maxCv) × 0.2)`.
5. **`pointerTeleport`** `{ maxSpeedPxPerMs: 8, minDistancePx: 40, jumpPx: 200, jumps: 2, jumpWindowMs: 10000 }` — kinds `[click, pointerdown, pointermove]`, needs coordinates, skip touch/pen. `prev` = previous positioned non-touch/pen sample among pointermove/pointerdown/click; `d`, `dt = max(t − prev.t, 0.5)`, `speed = d/dt`. If `d ≥ jumpPx`, record a jump at `t` (keep jumps within `jumpWindowMs`; the detector is stateful, `reset()` clears). Then: (a) for click/pointerdown, if `d ≥ minDistancePx` and `speed > maxSpeed` → `score = clamp01(0.85 + (speed/maxSpeed − 1) × 0.05)`; else (b) if `d ≥ jumpPx` and recorded jumps `≥ jumps` → `score = 0.88`. A single jump (cursor re-entering the page) never fires.
6. **`pointerPath`** `{ minMoves: 6, maxDeviationPx: 1, minLengthPx: 120, maxApproachMs: 3000 }`. Runs on non-touch `pointerdown`. Take the `pointermove` samples after the previous press and within `maxApproachMs` before this one, plus the press itself. If there are at least `minMoves` moves and the chord from first to last point is at least `minLengthPx`, compute each point's expected position by linear interpolation **in time** between the first and last point. If every point is within `maxDeviationPx` of its expected position, return `score = 0.85`. In other words, the approach was a straight, constant-velocity line.
7. **`syntheticEvents`** (opt-in) — `trusted === false` ⇒ `score = 1`.

## Conformance vectors

Each SDK should pass these (the Web suite does, see `packages/core/test`). Default options unless stated.

- Clicks without coordinates at `t = 0, 10, 20, 30, 40` with `minInterval` only → detection on the 5th, `speedup ≈ 40`.
- Keys every 100 ms (8 samples), `minInterval` → none; same with `maxSpeedup: 1.5` → detection; keys every 50 ms → detection.
- 10 clicks at the same point `(100,100)` every 90 ms, `minInterval` → none.
- 12 mouse moves from `(0,0)@0` to `(220,0)@183` in equal steps, then `pointerdown` at `(240,0)@200`, `pointerPath` → detection; the same path with ±3 px sideways jitter → none.
- Mouse clicks at `(50,50)@0, (600,400)@120, (50,400)@240, (600,50)@360`, `fittsLaw` → none on the 2nd, detection on the 3rd; same points every 450 ms → none.
- Clicks every 300 ms (9 samples) with `timingRegularity` only → detection on the 9th.
- `pointermove (10,10) @0` then mouse `click (800,500) @5` with `pointerTeleport` → detection; same with `pointerType: touch` → none.
- `pointermove (10,10)@0`, `pointermove (500,300)@500` → none, `click (500,300)@520` → none, `pointermove (60,420)@1100` → detection (2nd jump).
- 6 clicks at `0..500` step 100 with `rateWindow({ windowMs: 1000, maxEvents: { click: 5 } })` → detection on the 6th only.
