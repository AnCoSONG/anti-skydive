# Getting Started (Web)

## Install

::: code-group

```sh [pnpm]
pnpm add anti-skydive
```

```sh [npm]
npm i anti-skydive
```

```sh [yarn]
yarn add anti-skydive
```

:::

The npm package `anti-skydive` re-exports [`@anti-skydive/core`](/api/); either install name works, and you can `import from 'anti-skydive'` or `from '@anti-skydive/core'`.

Using React? Also add [`@anti-skydive/react`](/api/react). On the server, see [`@anti-skydive/node`](/api/node). Mobile: [iOS](/platforms/ios) · [Android](/platforms/android).

## 1. Install a guard

Create one guard as early as possible (app entry). It listens in the **capture phase** on `window`, so it sees every click, key, pointer move, input, form submit and history navigation before your app does.

```ts
import { createSkydiveGuard } from '@anti-skydive/core'

const guard = createSkydiveGuard({
  mode: 'event',   // 'throw' | 'event' | 'report'
  block: true,     // cancel the offending input (and following ones for 2s)
  source: 'web-app',
})
```

On the server (SSR) `createSkydiveGuard` returns an inert guard — no globals touched.

## 2. Handle detections in one place

```ts
import { onSkydive } from '@anti-skydive/core'

const off = onSkydive((err) => {
  console.warn(err.message)
  // err.detector  -> 'minInterval'
  // err.reason    -> '3 consecutive click intervals below 60ms (median 15.0ms)'
  // err.speedup   -> 26.7
  // err.findings  -> every detector that fired
  fetch('/api/security/skydive', { method: 'POST', body: JSON.stringify(err) })
})
```

`onSkydive` is a **global** registry (stored on `globalThis`), so it also receives detections from guards created by other bundles, micro-frontends or libraries.

## 3. Pick a mode

| mode | what happens after global handlers |
| --- | --- |
| `event` *(default)* | `window.dispatchEvent(new CustomEvent('skydive', { detail: err }))` |
| `throw` | the error is thrown — from `guard.record()`/`feed()` to your code, or from the DOM listener to `window.onerror` / your error monitoring |
| `report` | `report(err)` is called and/or the JSON is beaconed to `reportUrl` |

```ts
window.addEventListener('skydive', (e) => showChallenge(e.detail))
```

## 4. Record your own operations

Anything can be a signal — router transitions, "add to cart" calls, game moves:

```ts
guard.record('custom', { target: 'add-to-cart' })
guard.record('navigation')
```

## 5. Tune

The main setting is `maxSpeedup`: how many times faster than a typical human someone may operate before it counts as superhuman. The default is `3`, and every speed threshold is derived from it.

```ts
createSkydiveGuard({ maxSpeedup: 2 }) // stricter
```

For fine control, pass detectors explicitly:

```ts
import { createSkydiveGuard, rateWindow, minInterval, timingRegularity, pointerTeleport } from '@anti-skydive/core'

createSkydiveGuard({
  threshold: 0.8,
  cooldownMs: 1000,
  detectors: [
    rateWindow({ maxSpeedup: 2, maxEvents: { submit: 1 } }),
    minInterval({ maxSpeedup: 2, minMs: { click: 150 } }),
    timingRegularity({ maxCv: 0.05 }),
    pointerTeleport(),
  ],
})
```

See [Concepts](./concepts) for how detection works, the [API reference](/api/) for every option, and [Recipes](/recipes/) for production handling patterns.
