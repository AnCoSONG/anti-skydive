# FAQ

### Will it flag fast humans, gamers or power users?

Defaults sit at or beyond world-record human performance (≈ 14 clicks/s) and require **consecutive** evidence: one double-click, a key rollover or a quick flick never fires. The test suite replays simulated human sessions over 25 random seeds with zero detections. If your audience is extreme (rhythm games, speed-typing tests), raise the per-kind limits.

### Can't an agent just slow down?

Yes — and that is usually the goal: the agent then operates at human speed, which neutralises the advantage your product cares about. `timingRegularity`, `pointerTeleport` and `pointerPath` additionally catch agents that slow down but keep machine-like timing or pointer behaviour.

### Does it detect Playwright / Puppeteer / Selenium?

Only by behaviour. Tools driving the browser through CDP produce *trusted* events; anti-skydive flags them when they are superhuman. Enable `syntheticEvents()` to also flag script-dispatched (`isTrusted === false`) events.

### What about accessibility tools, password managers and autofill?

Screen readers and switch access are slower than humans, not faster. Autofill fills many fields at once but fires `input`, not a burst of clicks; the `input` limits (30/s, 20 ms) tolerate it. If you see false positives, exclude `input` via `observe`.

### Does it collect personal data?

No. It looks at timestamps, event kinds and pointer coordinates in memory, keeps at most 10 s of history and never sends anything unless you configure `report`/`reportUrl`. Key *values* are never read.

### Performance?

Each event costs a few array operations over a bounded history (≤ 512 samples). `pointermove` listeners are passive. The core is zero-dependency, side-effect free and tree-shakeable.

### Why a single global error instead of callbacks per detector?

So the R&D team has exactly one integration point. Detectors, guards, micro-frontends and native SDKs all converge on `SkydiveDetectedError` + `onSkydive`, with an identical JSON shape for backend analytics.

### Is server-side detection supported?

Yes — [`@anti-skydive/node`](/api/node) analyses per-client request timing with the same engine.

### iOS / Android?

See [iOS](/platforms/ios) and [Android](/platforms/android); both follow the [cross-platform contract](/guide/contract).
