# @anti-skydive/node

Server-side [anti-skydive](../core): per-client request timing analysis with the same global `SkydiveDetectedError`.

```ts
import { skydiveMiddleware } from '@anti-skydive/node'

app.use('/api', skydiveMiddleware({ key: (req) => req.user?.id ?? req.ip, action: 'reject' }))
```

Or use `createRequestGuard().check(clientKey, 'submit')` in any runtime.

MIT
