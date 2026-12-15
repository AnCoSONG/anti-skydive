# Concepts

```
 native/DOM events ──► Guard (platform binding) ──► InputSample ──► Analyzer ──► Detectors ──► Findings
                                                                                                 │ score ≥ threshold
                                                                                                 ▼
                                                     onSkydive handlers ◄── SkydiveDetectedError ──► mode: throw | event | report
```

## Samples

Every platform binding turns native input into an `InputSample`: a `kind` (`click`, `keydown`, `pointermove`, `submit`, `navigation`, …), a monotonic timestamp `t` in ms and, for pointers, coordinates and `pointerType`. Samples are all the engine ever sees — which is why the same algorithm runs on Web, Node, iOS and Android.

## Analyzer

`createAnalyzer()` is the pure, platform-independent engine. It keeps a bounded history (`historySize` 512, `historyMs` 10 s), runs every detector whose `kinds` match the sample, and returns a `SkydiveDetectedError` when at least one finding has `score >= threshold` (default `0.8`). It never throws and never touches the DOM.

## Detectors

A detector is a tiny object:

```ts
interface Detector {
  name: string
  kinds?: InputKind[]
  inspect(sample: InputSample, ctx: DetectionContext): Finding | null
  reset?(): void
}
```

Built-ins (all enabled by default except `syntheticEvents`):

| Detector | Catches | Default |
| --- | --- | --- |
| `rateWindow` | too many operations per window | 15 clicks / 25 keys / 2 submits / 4 navigations per second |
| `minInterval` | consecutive operations faster than humanly possible | 3 intervals in a row below 60 ms (click) / 25 ms (key) |
| `timingRegularity` | metronome-like timing | 8 intervals with CV ≤ 6 % and entropy ≤ 0.5 bit |
| `pointerTeleport` | clicks far from the last pointer position with no movement | > 8 px/ms over ≥ 40 px (mouse only) |
| `pointerPath` | perfectly straight, constant-velocity paths | deviation ≤ 0.75 px, velocity CV ≤ 5 % over ≥ 80 px |
| `syntheticEvents` *(opt-in)* | `isTrusted === false` events | — |

Human references used for defaults: the click-speed world record is ~14 clicks/s (≈ 70 ms), fast typists average 80–120 ms between keys, and human timing variance is typically 20–60 %.

## Findings, score and speedup

A finding carries a `score` in `[0, 1]` and, when measurable, a `speedup` — the estimated multiple of typical human speed (e.g. 15 ms between clicks vs. a 400 ms baseline ≈ **26.7×**). The error's `detector`/`reason`/`score` come from the strongest finding; `speedup` is the maximum.

## The global error

`SkydiveDetectedError` is a real `Error` subclass with a stable `code: 'SKYDIVE_DETECTED'`, a `toJSON()` payload identical on every platform, and a cross-realm `isSkydiveError()` guard.

## Guard behaviour

- **Cooldown** — at most one dispatch per `cooldownMs` (1 s) so handlers aren't flooded; `feed()` still returns every detection.
- **Block** — with `block: true` the offending event gets `preventDefault()` + `stopImmediatePropagation()` and the guard keeps blocking discrete operations for `blockForMs` (2 s). Pointer moves are never blocked.
- **Isolation** — a throwing `onSkydive` handler is caught and logged; others still run.
