# Detectors

All factories return a `Detector`. Pass them via `detectors` (replace) or `extraDetectors` (append). Per-kind tables accept a `default` key. Speed-based detectors accept `maxSpeedup` (default `3`) and `baselineMs`. When you use the defaults, the analyzer passes its own `maxSpeedup` to them.

Human baselines `HUMAN_BASELINE_MS` (ms): click / pointerdown / touch 400 · keydown / input 180 · submit 3000 · navigation 1500.

## `rateWindow(options?)`

| Option | Default |
| --- | --- |
| `windowMs` | `2000` |
| `maxSpeedup`, `baselineMs` | `3`, baselines |
| `maxEvents` | derived: `ceil(windowMs / (baseline / maxSpeedup))` for keydown/input/submit/navigation; `15/s × window` for click/pointerdown/touch (physiological, not scaled) |

## `minInterval(options?)`

| Option | Default |
| --- | --- |
| `maxSpeedup`, `baselineMs` | `3`, baselines → min interval `baseline / maxSpeedup` |
| `minMs` | explicit per-kind override |
| `consecutive` | `{ keydown: 6, input: 6, default: 4 }` |
| `sameSpotPx` | `24`: pointer repeats closer than this are human spam-clicks and are exempt |

## `fittsLaw(options?)`

Click-to-click time against distance. A typical human needs about `aMs + bMs · log2(D / W + 1)` to reach a target `D` px away (Fitts' law). The detector fires when 2 of the last 3 moves (including the latest) are faster than that divided by `maxSpeedup`.

| Option | Default |
| --- | --- |
| `maxSpeedup` | `3` |
| `aMs`, `bMs` | `250`, `150` |
| `targetWidthPx` | `48` |
| `minDistancePx` | `48` |
| `violations`, `window` | `2`, `3` |

## `timingRegularity(options?)`

Speed-independent: it catches agents that slow down but keep a fixed cadence.

| Option | Default |
| --- | --- |
| `kinds` | `['click', 'pointerdown', 'touch', 'keydown']` |
| `samples` | `8` |
| `maxGapMs` | `2000` |
| `maxCv` | `0.06` |
| `minEntropy` | `0.5` (bits, 10 ms bins) |

## `pointerTeleport(options?)`

| Option | Default |
| --- | --- |
| `maxSpeedPxPerMs` | `8`: a press this fast away from the last position |
| `minDistancePx` | `40` |
| `jumpPx` | `200`: a single pointer event displaced this far is a "jump" |
| `jumps`, `jumpWindowMs` | `2`, `10000`. One jump (the cursor re-entering the page) never fires. |

Mouse only: touch and pen are exempt. This is what catches `page.click()`, raw CDP clicks and `xdotool mousemove`.

## `pointerPath(options?)`

On each press, the whole approach path (moves since the previous press, at most `maxApproachMs` old) is compared with straight-line, constant-velocity motion.

| Option | Default |
| --- | --- |
| `minMoves` | `6` |
| `maxDeviationPx` | `1` |
| `minLengthPx` | `120` |
| `maxApproachMs` | `3000` |

## `syntheticEvents()`

Opt-in. Flags `isTrusted === false` events. Test runners (Testing Library, `dispatchEvent`) produce these too, so enable it in production only.

## Writing your own

```ts
import type { Detector } from '@anti-skydive/core'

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

Utilities exported for detector authors: `coefficientOfVariation`, `timingEntropy`, `HUMAN_BASELINE_MS`, `PHYSIOLOGICAL_MAX_PER_SECOND`, `DEFAULT_MAX_SPEEDUP`.
