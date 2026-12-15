# Detectors

All factories return a `Detector`. Pass them via `detectors` (replace) or `extraDetectors` (append). Per-kind tables accept a `default` key.

## `rateWindow(options?)`

| Option | Default |
| --- | --- |
| `windowMs` | `1000` |
| `maxEvents` | `{ click: 15, pointerdown: 15, touch: 15, keydown: 25, input: 30, submit: 2, navigation: 4 }` |

Fires when the number of same-kind samples in the window exceeds the limit. Score `0.8 → 1` as the overflow grows.

## `minInterval(options?)`

| Option | Default |
| --- | --- |
| `minMs` | `{ click: 60, pointerdown: 60, touch: 60, keydown: 25, input: 20, submit: 400, navigation: 250 }` |
| `consecutive` | `3` |

Fires when the last `consecutive` same-kind intervals are **all** below `minMs`. A single double-click never fires.

## `timingRegularity(options?)`

| Option | Default |
| --- | --- |
| `kinds` | `['click', 'pointerdown', 'touch', 'keydown']` |
| `samples` | `8` |
| `maxGapMs` | `2000` |
| `maxCv` | `0.06` |
| `minEntropy` | `0.5` (bits, 10 ms bins) |

Catches agents that slow down to human speed but keep a fixed cadence.

## `pointerTeleport(options?)`

| Option | Default |
| --- | --- |
| `maxSpeedPxPerMs` | `8` |
| `minDistancePx` | `40` |

Mouse only — touch and pen are exempt.

## `pointerPath(options?)`

| Option | Default |
| --- | --- |
| `samples` | `10` |
| `maxDeviationPx` | `0.75` |
| `maxVelocityCv` | `0.05` |
| `minLengthPx` | `80` |

## `syntheticEvents()`

Opt-in. Flags `isTrusted === false` events. Test runners (Testing Library, Playwright `dispatchEvent`) produce these too — enable in production only.

## Writing your own

```ts
import type { Detector } from 'anti-skydive'

export const noInstantPaste: Detector = {
  name: 'noInstantPaste',
  kinds: ['input'],
  inspect(sample, ctx) {
    const keys = ctx.history('keydown').filter((s) => s.t > sample.t - 2000)
    return sample.target === 'card-number' && keys.length === 0
      ? { detector: 'noInstantPaste', reason: 'card number filled without typing', score: 0.9 }
      : null
  },
}

createSkydiveGuard({ extraDetectors: [noInstantPaste] })
```

Utilities exported for detector authors: `coefficientOfVariation`, `timingEntropy`, `HUMAN_BASELINE_MS`, `DEFAULT_MAX_EVENTS`, `DEFAULT_MIN_INTERVAL_MS`.
