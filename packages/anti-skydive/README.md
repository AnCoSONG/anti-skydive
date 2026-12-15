# anti-skydive

**Catch UIs being driven at 26× human speed.** Detect superhuman clicks, keystrokes, pointer teleports and navigation bursts from computer-use agents, and raise **one global, well-typed `SkydiveDetectedError`** that your team handles in one place.

> **npm note:** This package re-exports [`@anti-skydive/core`](https://www.npmjs.com/package/@anti-skydive/core) — same exports and TypeScript types. Install either `anti-skydive` or `@anti-skydive/core`.

[![CI](https://github.com/AnCoSONG/anti-skydive/actions/workflows/ci.yml/badge.svg)](https://github.com/AnCoSONG/anti-skydive/actions/workflows/ci.yml)
[![docs](https://img.shields.io/badge/docs-vitepress-646cff?logo=vitepress&logoColor=white)](https://ancosong.github.io/anti-skydive/)
[![npm](https://img.shields.io/badge/npm-anti--skydive-cb3837?logo=npm)](https://www.npmjs.com/package/anti-skydive)
[![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178c6?logo=typescript&logoColor=white)](https://www.npmjs.com/package/anti-skydive)
[![platforms](https://img.shields.io/badge/platforms-Web%20%7C%20iOS%20%7C%20Android-8b5cf6)](https://ancosong.github.io/anti-skydive/guide/contract)
[![license](https://img.shields.io/badge/license-MIT-yellow)](https://github.com/AnCoSONG/anti-skydive/blob/main/LICENSE)

**[Documentation](https://ancosong.github.io/anti-skydive/)** · **[Live demo](https://ancosong.github.io/anti-skydive/guide/demo)** · **[Getting started](https://ancosong.github.io/anti-skydive/guide/getting-started)** · **[API](https://ancosong.github.io/anti-skydive/api/)** · **[Cross-platform contract](https://ancosong.github.io/anti-skydive/guide/contract)** · **[中文](https://ancosong.github.io/anti-skydive/zh/)** · **[GitHub](https://github.com/AnCoSONG/anti-skydive)**

---

## Why

Computer-use agents read your screen, move the pointer, click and type — often far faster than a human. If your product assumes a person at the controls (drops, ticketing, games, polls, trading, fraud-sensitive flows), you need to know when that assumption breaks.

anti-skydive watches the *physics* of input — rate, interval, regularity, pointer trajectory — and turns “this is not humanly possible” into a single error your R&D team can **block, throttle, log, challenge or report** centrally.

## Install

```sh
npm i anti-skydive
# or: pnpm add anti-skydive / yarn add anti-skydive
```

React: `npm i anti-skydive @anti-skydive/react` · Node: `npm i anti-skydive @anti-skydive/node`

## Quick start

```ts
import { createSkydiveGuard, onSkydive } from 'anti-skydive'

createSkydiveGuard({ mode: 'event', block: true })

onSkydive((err) => {
  // SkydiveDetectedError { detector, reason, score, speedup, kind, findings, toJSON() }
  console.warn(err.message)
  fetch('/api/security/skydive', { method: 'POST', body: JSON.stringify(err) })
})
```

## API at a glance

| | |
| --- | --- |
| `createSkydiveGuard(options)` | Capture-phase DOM listener (click, pointer, key, input, submit, history). SSR-safe. Optional `block`. |
| `onSkydive(handler)` | Global handler registry shared by every guard and bundle. Returns `unsubscribe`. |
| `SkydiveDetectedError` | The one error: `code: 'SKYDIVE_DETECTED'`, `detector`, `reason`, `score`, `speedup`, `findings`, `toJSON()`. |
| `mode: 'throw' \| 'event' \| 'report'` | Throw to `window.onerror` / caller, dispatch `window` `skydive` event, or `report` / `sendBeacon`. |
| Detectors | `rateWindow`, `minInterval`, `fittsLaw`, `timingRegularity`, `pointerTeleport`, `pointerPath`, `syntheticEvents` (opt-in) — tunable via `maxSpeedup` (default **3×** typical human speed). |

Full reference: [API docs](https://ancosong.github.io/anti-skydive/api/)

## Packages & platforms

| | |
| --- | --- |
| **`anti-skydive` / `@anti-skydive/core`** | Framework-agnostic Web core: analyzer, detectors, global error, DOM guard. |
| [`@anti-skydive/react`](https://www.npmjs.com/package/@anti-skydive/react) | `<SkydiveProvider>`, `useSkydiveGuard`, `useOnSkydive`, `useLastSkydive`. |
| [`@anti-skydive/node`](https://www.npmjs.com/package/@anti-skydive/node) | Per-client request-rate analysis + Express/Connect middleware. |
| **iOS · Android** | Swift Package / Kotlin libraries with the same [cross-platform contract](https://ancosong.github.io/anti-skydive/guide/contract). See [iOS](https://ancosong.github.io/anti-skydive/platforms/ios) · [Android](https://ancosong.github.io/anti-skydive/platforms/android). |

## Links

- **Docs:** https://ancosong.github.io/anti-skydive/
- **Interactive demo:** https://ancosong.github.io/anti-skydive/guide/demo
- **Benchmark (adversarial):** https://ancosong.github.io/anti-skydive/guide/benchmark
- **Repository:** https://github.com/AnCoSONG/anti-skydive
- **Issues:** https://github.com/AnCoSONG/anti-skydive/issues

## License

[MIT](https://github.com/AnCoSONG/anti-skydive/blob/main/LICENSE) © 2026 anti-skydive contributors