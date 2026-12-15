# @anti-skydive/core

Detect superhuman, agent-speed UI operations in the browser and raise one global, well-typed `SkydiveDetectedError`.

```sh
npm i @anti-skydive/core
```

```ts
import { createSkydiveGuard, onSkydive } from '@anti-skydive/core'

createSkydiveGuard({ mode: 'event', block: true })
onSkydive((err) => console.warn(err.detector, err.reason, err.speedup))
```

Zero dependencies · tree-shakeable · SSR-safe. Full docs: see the repository `docs/` folder.

MIT
