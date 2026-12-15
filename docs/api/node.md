# `@anti-skydive/node`

Server-side counterpart: per-client request timing analysis using the same engine and the same global `SkydiveDetectedError`. It catches agents that skip the UI and call your endpoints directly, and lets you correlate with client-side reports.

```sh
pnpm add @anti-skydive/core @anti-skydive/node
```

## Express middleware

```ts
import express from 'express'
import { skydiveMiddleware, onSkydive, isSkydiveError } from '@anti-skydive/node'

const app = express()

onSkydive((err) => logger.warn({ skydive: err.toJSON() }))

app.use('/api', skydiveMiddleware({
  key: (req) => req.user?.id ?? req.ip,   // who is "one operator"?
  action: 'next',                          // 'reject' (429, default) | 'next' | 'annotate'
}))

app.use((err, req, res, next) => {
  if (isSkydiveError(err)) return res.status(429).json({ error: 'too_fast', retryAfterMs: 2000 })
  next(err)
})
```

Defaults: non-GET requests count as `submit` (max 2/s, min 400 ms apart), GETs as `navigation` (max 4/s, min 250 ms apart), plus timing-regularity analysis. Pointer heuristics are disabled server-side.

## `createRequestGuard(options?)`

```ts
const guard = createRequestGuard({ maxClients: 10_000, cooldownMs: 1000, mode: 'report' })
const err = guard.check(sessionId, 'submit') // SkydiveDetectedError | null
```

| Option | Default | |
| --- | --- | --- |
| `mode` | `'report'` | `'throw'` throws from `check()` |
| `maxClients` | `10000` | LRU-bounded memory |
| `cooldownMs` | `1000` | per client |
| `detectors` | `serverDetectors()` | |
| …`AnalyzerOptions` | | |

Works in any JS runtime with `performance.now()` (Node ≥ 18, Bun, Deno, edge workers). State is in-memory per process; for multi-instance deployments use sticky sessions or feed `check()` from a shared queue.
