# @anti-skydive/react

React bindings for [anti-skydive](../core).

```tsx
import { SkydiveProvider, useOnSkydive } from '@anti-skydive/react'

<SkydiveProvider mode="event" block>
  <App />
</SkydiveProvider>

useOnSkydive((err) => toast.error(`Slow down! ${err.speedup?.toFixed(0)}× human speed`))
```

Hooks: `useSkydiveGuard`, `useSkydive`, `useOnSkydive`, `useLastSkydive`. SSR-safe.

MIT
