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

## The speed limit: `maxSpeedup`

One option decides what "superhuman" means: **`maxSpeedup`** (default **3**). Input is flagged when it is *sustained* faster than `maxSpeedup ×` a typical human doing the same operation. Every speed threshold is derived from it, so tuning is one number, not a dozen:

```ts
createSkydiveGuard({ maxSpeedup: 2 })   // stricter: high-value flows
createSkydiveGuard({ maxSpeedup: 5 })   // looser: games, power tools
```

Why 3 by default: practised power users run at about 1.5–2× the typical cadence. 3× leaves headroom so they are not flagged, and agents are caught long before marketing-level speeds such as 26×. The [benchmark](./benchmark) shows the effect: an agent mimicking human motion is reliably detected from about 5×, and naive automation at any speed.

Typical-human baselines (`HUMAN_BASELINE_MS`, overridable with `baselineMs`): click 400 ms, key 180 ms, submit 3 s, navigation 1.5 s. At 3× that gives minimum intervals of 133 / 60 / 1000 / 500 ms. Spam-clicking the *same* spot is legitimately human, so it is only capped by an absolute physiological ceiling of 15/s, which does not scale with `maxSpeedup`.

Built-ins (all enabled by default except `syntheticEvents`):

| Detector | Catches | Default (at `maxSpeedup: 3`) |
| --- | --- | --- |
| `rateWindow` | sustained rate above the limit | per 2 s: 34 keys, 2 submits, 4 navigations; pointer kinds 30 (physiological) |
| `minInterval` | consecutive operations faster than `baseline / maxSpeedup` | 4 in a row (6 for keys); same-spot pointer repeats exempt |
| `fittsLaw` | target-to-target clicks faster than Fitts' law allows | 2 of the last 3 moves faster than `(250 + 150·log2(D/48+1)) ms / maxSpeedup` |
| `timingRegularity` | metronome-like timing, at any speed | 8 intervals with CV ≤ 6 % and entropy ≤ 0.5 bit |
| `pointerTeleport` | pointer jumps without moving in between | press > 8 px/ms away, or 2 single-event jumps ≥ 200 px within 10 s (mouse only) |
| `pointerPath` | linear-interpolated approach paths | whole approach to a press within 1 px of straight-line, constant-velocity motion |
| `syntheticEvents` *(opt-in)* | `isTrusted === false` events | — |

## Findings, score and speedup

A finding carries a `score` in `[0, 1]` and, when measurable, a `speedup` — the estimated multiple of typical human speed (e.g. 15 ms between clicks vs. a 400 ms baseline ≈ **26.7×**). The error's `detector`/`reason`/`score` come from the strongest finding; `speedup` is the maximum.

## The global error

`SkydiveDetectedError` is a real `Error` subclass with a stable `code: 'SKYDIVE_DETECTED'`, a `toJSON()` payload identical on every platform, and a cross-realm `isSkydiveError()` guard.

## Guard behaviour

- **Cooldown** — at most one dispatch per `cooldownMs` (1 s) so handlers aren't flooded; `feed()` still returns every detection.
- **Block** — with `block: true` the offending event gets `preventDefault()` + `stopImmediatePropagation()` and the guard keeps blocking discrete operations for `blockForMs` (2 s). Pointer moves are never blocked.
- **Isolation** — a throwing `onSkydive` handler is caught and logged; others still run.
