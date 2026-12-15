# Introduction

**Computer-use agents** such as *Skydive* operate graphical interfaces directly: they read the screen, move the pointer, click and type. They are getting fast — Skydive runs at roughly **26× human speed**. That is great for automation, and a problem for products whose assumptions depend on a human being at the controls: rate-limited promotions, ticketing queues, games, polls, trading UIs, fraud-sensitive flows, A/B metrics.

**anti-skydive** watches the *physics* of input rather than its identity:

- **How often?** More operations in a second than any human can produce (`rateWindow`).
- **How fast in a row?** Consecutive operations below the minimum human interval (`minInterval`).
- **How regular?** Intervals with near-zero variance and entropy — humans are never metronomes (`timingRegularity`).
- **How does the pointer get there?** Clicks that land hundreds of pixels away with no movement in between (`pointerTeleport`), or perfectly straight constant-speed paths (`pointerPath`).

When a detector is confident, anti-skydive raises a single **global error**, `SkydiveDetectedError`, and delivers it to every handler registered with `onSkydive`. Your R&D team decides — centrally — whether to block, throttle, log, challenge or report.

## Design goals

- **No false positives for humans.** Defaults are set at or beyond world-record human performance and require consecutive evidence. The test suite replays thousands of simulated human actions across seeds with zero detections.
- **One error, everywhere.** The same names, error shape, modes and defaults on Web, React, Node, iOS and Android. See the [cross-platform contract](./contract).
- **Small and safe.** Zero dependencies, side-effect free imports, SSR-safe, handlers that can't crash each other.

## What it is not

anti-skydive is a **signal**, not a wall. A determined agent can be slowed down to human speed — which is often exactly the outcome you want. Combine it with server-side rate limits ([`@anti-skydive/node`](/api/node)), challenges and business rules.

Next: [Getting Started](./getting-started) · [Live demo](./demo)
