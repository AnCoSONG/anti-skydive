# FAQ

### Will it flag fast humans, gamers or power users?

The default limit is `maxSpeedup: 3`, three times a typical human, and every rule needs sustained or repeated evidence. Spam-clicking the same button, a double-click, a key rollover or a quick flick does not fire. In the [benchmark](/guide/benchmark), the generated `power-user` (about 2×), `spam-clicker` and `elderly` profiles produce no detections. Very fast typists (130+ wpm) are the known edge case. For extreme audiences (rhythm games, typing tests), raise `maxSpeedup` or the per-kind `baselineMs`.

### How is "human speed" defined, and is it tuned for 26×?

No. Each kind of operation has a typical-human baseline: click 400 ms, key 180 ms, submit 3 s, navigation 1.5 s. Pointer travel is judged with Fitts' law. Anything sustained faster than `maxSpeedup ×` that baseline is flagged, so the threshold is 3× by default, not 26×. The [benchmark](/guide/benchmark) reports detection from 1.5× to 50×.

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
