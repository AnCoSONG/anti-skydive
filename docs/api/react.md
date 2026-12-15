# `@anti-skydive/react`

```sh
pnpm add @anti-skydive/core @anti-skydive/react
```

## `<SkydiveProvider>`

Installs one app-wide guard (on mount, client-only) and exposes it via context. Accepts every [`GuardOptions`](/api/#createskydiveguard-options).

```tsx
import { SkydiveProvider, useOnSkydive } from '@anti-skydive/react'

export function App() {
  return (
    <SkydiveProvider mode="event" block>
      <SkydiveAlarm />
      <Routes />
    </SkydiveProvider>
  )
}

function SkydiveAlarm() {
  useOnSkydive((err) => toast.error(`Slow down! (${err.speedup?.toFixed(0)}× human speed)`))
  return null
}
```

## Hooks

| Hook | Returns | |
| --- | --- | --- |
| `useSkydiveGuard(options?)` | `SkydiveGuard \| null` | Creates a guard for the component's lifetime (options read on mount; callbacks always fresh) |
| `useSkydive()` | `SkydiveGuard \| null` | The provider's guard |
| `useOnSkydive(handler)` | `void` | Subscribe to the global `onSkydive` registry |
| `useLastSkydive()` | `SkydiveDetectedError \| null` | Latest detection as state |

## Error boundaries (`mode: 'throw'`)

Errors thrown from DOM listeners don't reach React error boundaries. To route detections into a boundary, rethrow during render:

```tsx
function SkydiveTripwire() {
  const err = useLastSkydive()
  if (err) throw err // caught by the nearest <ErrorBoundary>
  return null
}
```

## SSR / Next.js

Nothing runs on the server; the guard is created in `useEffect`. In the App Router, put the provider in a `'use client'` component.
