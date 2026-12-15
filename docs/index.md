---
layout: home

hero:
  name: anti-skydive
  text: Catch UIs being driven at 26× human speed.
  tagline: Detect superhuman clicks, keystrokes, pointer teleports and navigation bursts from computer-use agents — and raise one global, well-typed SkydiveDetectedError your team handles in one place.
  image:
    src: /logo.svg
    alt: anti-skydive
  actions:
    - theme: brand
      text: Get Started
      link: /guide/getting-started
    - theme: alt
      text: Try the live demo
      link: /guide/demo
    - theme: alt
      text: Cross-platform contract
      link: /guide/contract

features:
  - icon: ⚡
    title: Superhuman-speed detection
    details: Sliding-window rates, minimum human intervals, timing-variance & entropy, pointer teleports and robotic straight-line paths — tuned so real humans never trip it.
  - icon: 🎯
    title: One global error
    details: Every detector, every guard, every platform raises the same SkydiveDetectedError. Register onSkydive once and block, throttle, log, challenge or report centrally.
  - icon: 🧩
    title: Pluggable strategies
    details: Each heuristic is a tiny Detector. Tune thresholds, drop the ones you don't want, or ship your own in five lines.
  - icon: 🔀
    title: throw · event · report
    details: Throw into your error boundary, emit a window "skydive" event, or quietly beacon to your backend. Optionally cancel the offending input.
  - icon: 🪶
    title: Zero deps, tree-shakeable, SSR-safe
    details: ~5 kB gzipped core, no runtime dependencies, no side effects on import, inert on the server.
  - icon: 📱
    title: Web, iOS, Android
    details: React adapter and Node request guard today; Swift Package and Kotlin library following the same contract.
---

<PlatformMatrix />

<div class="home-snippet">

```ts
import { createSkydiveGuard, onSkydive } from '@anti-skydive/core'

createSkydiveGuard({ mode: 'event', block: true })

onSkydive((err) => {
  // err: SkydiveDetectedError { detector, reason, score, speedup, kind, findings }
  analytics.track('skydive', err.toJSON())
  showCaptcha()
})
```

</div>

<style>
.home-snippet {
  max-width: 1152px;
  margin: 40px auto 64px;
  padding: 0 24px;
}
@media (min-width: 640px) { .home-snippet { padding: 0 48px; } }
@media (min-width: 960px) { .home-snippet { padding: 0 64px; } }
</style>
