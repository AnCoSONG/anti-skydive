# Recipes: handling skydives (R&D playbook)

Detection is the easy part; the product decision is yours. Every recipe below plugs into the single `onSkydive` handler, so policy lives in one file.

## Central policy module

```ts
// src/security/skydive-policy.ts
import { createSkydiveGuard, onSkydive, type SkydiveDetectedError } from '@anti-skydive/core'

export function installSkydivePolicy() {
  createSkydiveGuard({ mode: 'event', block: true, source: 'web' })

  onSkydive((err) => {
    report(err)
    if (err.kind === 'submit' || (err.speedup ?? 0) > 10) challenge(err)
    else throttle(err)
  })
}
```

## Block

`block: true` cancels the offending event and every following click/key/submit for `blockForMs`. Nothing else to write.

```ts
createSkydiveGuard({ block: true, blockForMs: 3000 })
```

## Throttle (slow the agent to human speed)

```ts
let penaltyUntil = 0
onSkydive(() => (penaltyUntil = Date.now() + 5000))

export async function guardedAction<T>(fn: () => Promise<T>) {
  const wait = penaltyUntil - Date.now()
  if (wait > 0) await new Promise((r) => setTimeout(r, wait))
  return fn()
}
```

## Log / observe

```ts
onSkydive((err) => {
  console.warn('[skydive]', err.detector, err.reason)
  datadogRum.addAction('skydive', err.toJSON())
  Sentry.captureException(err, { level: 'warning', tags: { detector: err.detector } })
})
```

`SkydiveDetectedError` has a stable `name` and `code`, so you can group/alert on it in any error tracker.

## Challenge (CAPTCHA / re-auth / confirm dialog)

```ts
onSkydive(async (err) => {
  if (err.kind !== 'submit' && err.kind !== 'click') return
  const ok = await openChallengeModal() // your CAPTCHA / passkey / "are you human?" step
  if (!ok) location.assign('/blocked')
})
```

## Report to the backend

```ts
createSkydiveGuard({ mode: 'report', reportUrl: '/api/security/skydive' })
```

Server side, verify independently with [`@anti-skydive/node`](/api/node) — never trust only the client.

## Route into error boundaries / global error monitoring

```ts
createSkydiveGuard({ mode: 'throw' }) // uncaught → window.onerror → your monitoring
window.addEventListener('error', (e) => {
  if (isSkydiveError(e.error)) { e.preventDefault(); showBanner() }
})
```

## Allow-list legitimate automation

```ts
const allowed = navigator.webdriver && import.meta.env.MODE === 'test'
if (!allowed) createSkydiveGuard({ mode: 'event' })
```

Or keep the guard but skip handling for trusted operators: `onSkydive((err) => { if (user.isInternalBot) return; … })`.

## Scope to a sensitive area

```ts
createSkydiveGuard({ target: document.querySelector('#checkout')!, block: true })
```

## Feature-flag the thresholds

```ts
createSkydiveGuard({
  threshold: flags.skydiveThreshold ?? 0.8,
  detectors: flags.skydiveStrict ? [...defaultDetectors(), syntheticEvents()] : defaultDetectors(),
})
```
