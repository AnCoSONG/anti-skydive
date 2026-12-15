<p align="center">
  <img src="docs/public/wordmark.svg" alt="anti-skydive" width="420">
</p>

<p align="center">
  <b>Catch UIs being driven at 26× human speed.</b><br>
  Detect superhuman clicks, keystrokes, pointer teleports and navigation bursts from computer-use agents,<br>
  and raise <b>one global, well-typed <code>SkydiveDetectedError</code></b> that your team handles in one place.
</p>

<p align="center">
  <a href="https://github.com/AnCoSONG/anti-skydive/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/AnCoSONG/anti-skydive/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://ancosong.github.io/anti-skydive/"><img alt="docs" src="https://img.shields.io/badge/docs-vitepress-646cff?logo=vitepress&logoColor=white"></a>
  <a href="https://www.npmjs.com/package/anti-skydive"><img alt="npm" src="https://img.shields.io/badge/npm-anti--skydive-cb3837?logo=npm"></a>
  <img alt="zero dependencies" src="https://img.shields.io/badge/dependencies-0-success">
  <img alt="size" src="https://img.shields.io/badge/gzip-~5%20kB-blue">
  <img alt="TypeScript" src="https://img.shields.io/badge/TypeScript-strict-3178c6?logo=typescript&logoColor=white">
  <img alt="platforms" src="https://img.shields.io/badge/platforms-Web%20%7C%20iOS%20%7C%20Android-8b5cf6">
  <a href="./LICENSE"><img alt="MIT" src="https://img.shields.io/badge/license-MIT-yellow"></a>
</p>

<p align="center">
  <a href="https://ancosong.github.io/anti-skydive/"><b>Documentation</b></a> ·
  <a href="https://ancosong.github.io/anti-skydive/guide/demo"><b>Live demo</b></a> ·
  <a href="./docs/guide/getting-started.md">Getting Started</a> ·
  <a href="./docs/guide/concepts.md">Concepts</a> ·
  <a href="./docs/api/index.md">API</a> ·
  <a href="./docs/recipes/index.md">Recipes</a> ·
  <a href="./docs/guide/contract.md">Cross-platform contract</a> ·
  <a href="./docs/zh/index.md">中文</a>
</p>

---

## Why

Computer-use agents such as **Skydive** read your screen, move the pointer, click and type — at roughly **26× human speed**. If your product assumes a human at the controls (drops, ticketing, games, polls, trading, fraud-sensitive flows), you need to know when that assumption breaks.

anti-skydive watches the *physics* of input — rate, interval, regularity, pointer trajectory — and turns "this is not humanly possible" into a single error your R&D team can **block, throttle, log, challenge or report** centrally.

## Quick start

```sh
pnpm add anti-skydive
```

(`anti-skydive` re-exports `@anti-skydive/core`; use either name.)

```ts
import { createSkydiveGuard, onSkydive } from 'anti-skydive'

createSkydiveGuard({ mode: 'event', block: true })

onSkydive((err) => {
  // SkydiveDetectedError { detector, reason, score, speedup, kind, findings, toJSON() }
  console.warn(err.message) // [anti-skydive] Superhuman click input detected by "minInterval": … (~26.7x human speed)
  fetch('/api/security/skydive', { method: 'POST', body: JSON.stringify(err) })
})
```

## API at a glance

| | |
| --- | --- |
| `createSkydiveGuard(options)` | Capture-phase DOM listener (click, pointer, key, input, submit, history). SSR-safe. Optional `block`. |
| `onSkydive(handler)` | Global handler registry shared by every guard and bundle. Returns `unsubscribe`. |
| `SkydiveDetectedError` | The one error: `code: 'SKYDIVE_DETECTED'`, `detector`, `reason`, `score`, `speedup`, `findings`, `toJSON()`. |
| `mode: 'throw' \| 'event' \| 'report'` | Throw to `window.onerror` / caller, dispatch `window` `skydive` event, or `report`/`sendBeacon`. |
| `rateWindow` · `minInterval` · `timingRegularity` · `pointerTeleport` · `pointerPath` · `syntheticEvents` | Pluggable detectors with tunable thresholds; write your own in five lines. |

## Packages

| Package | Description |
| --- | --- |
| [`@anti-skydive/core`](./packages/core) | Framework-agnostic core: analyzer, detectors, global error, DOM guard. Zero deps. |
| [`@anti-skydive/react`](./packages/react) | `<SkydiveProvider>`, `useSkydiveGuard`, `useOnSkydive`, `useLastSkydive`. |
| [`@anti-skydive/node`](./packages/node) | Per-client request-rate analysis + Express/Connect middleware. |
| [`packages/ios`](./packages/ios) | Swift Package / CocoaPods (iOS 14+): pure-Swift core, UIKit `sendEvent` interception, SwiftUI `.skydiveGuard()`. [Docs](./docs/platforms/ios.md) |
| [`packages/android`](./packages/android) | Kotlin / Gradle (minSdk 21): pure-Kotlin core, `Window.Callback` interception, injected-input signals, Compose `Modifier.skydiveGuard()`, `Flow` events. [Docs](./docs/platforms/android.md) |

All platforms implement the same [cross-platform contract](./docs/guide/contract.md): names, error JSON, modes, defaults and detector formulas.

## How it detects

One number sets what "superhuman" means: **`maxSpeedup`** (default **3×** a typical human). Every speed threshold is derived from it, so the library is not tuned to catch only marketing-level speeds like 26×.

| Detector | Catches | Default (at `maxSpeedup: 3`) |
| --- | --- | --- |
| `rateWindow` | sustained rate above the limit | per 2 s: 34 keys · 2 submits · 4 navigations (pointer kinds: physiological 15/s) |
| `minInterval` | consecutive operations faster than `baseline / maxSpeedup` | click 133 ms · key 60 ms · submit 1 s |
| `fittsLaw` | target-to-target clicks faster than Fitts' law allows | `(250 + 150·log2(D/48+1)) ms / maxSpeedup` |
| `timingRegularity` | metronome timing at any speed | CV ≤ 6 % and entropy ≤ 0.5 bit over 8 intervals |
| `pointerTeleport` | pointer jumps (`page.click`, CDP, xdotool) | 2 single-event jumps ≥ 200 px, or presses > 8 px/ms away |
| `pointerPath` | linear-interpolated approach paths | within 1 px of straight-line, constant-velocity motion |
| `syntheticEvents` | `isTrusted === false` (opt-in) | — |

The [adversarial benchmark](https://ancosong.github.io/anti-skydive/guide/benchmark) attacks a protected page with Playwright, raw CDP and xdotool from 1.5× to 50×, with and without human-mimicking evasion, plus generated human traces for false positives. It runs in CI.

## Demo & docs

```sh
pnpm install
pnpm demo          # VitePress docs with the interactive human-vs-Skydive demo at /guide/demo
pnpm test          # vitest across packages
pnpm build
```

## Contributing

PRs welcome — see [CONTRIBUTING.md](./CONTRIBUTING.md). Please follow the [Code of Conduct](./CODE_OF_CONDUCT.md).

## License

[MIT](./LICENSE) © 2026 anti-skydive contributors
