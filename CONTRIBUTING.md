# Contributing to anti-skydive

Thanks for helping keep UIs human! 🪂

## Setup

```sh
pnpm install
pnpm build      # builds packages/*
pnpm test       # vitest in every package
pnpm typecheck
pnpm docs:dev   # docs + interactive demo at http://127.0.0.1:5173/guide/demo
```

Requirements: Node ≥ 18, pnpm ≥ 9. Native SDKs: Swift 5.9+ (`packages/ios`, `swift test`), JDK 17+ (`packages/android`, `./gradlew test`).

## Repository layout

```
packages/core      anti-skydive — analyzer, detectors, global error, DOM guard (zero deps)
packages/react     @anti-skydive/react
packages/node      @anti-skydive/node
packages/ios       Swift Package
packages/android   Kotlin library
docs/              VitePress site (en + zh), interactive demo component
```

## Ground rules

- **No false positives for humans.** Any detector or default change must keep `test/detectors.test.ts › never flag a simulated human` green, and should add a test with realistic human data.
- **Keep the contract.** Behavioural changes to detectors, defaults, error shape or modes must update [`docs/guide/contract.md`](./docs/guide/contract.md) and be mirrored in the iOS and Android SDKs (or tracked in an issue).
- **Zero runtime dependencies** in `packages/core`. Keep imports side-effect free.
- **SSR-safe.** Never touch `window`/`document` at import time.

## Commits & releases

We use [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `chore:`…). Add a line to [`CHANGELOG.md`](./CHANGELOG.md) under *Unreleased* for user-facing changes.

## Reporting security issues

Please do not open public issues for bypasses that put deployed products at risk; email the maintainers instead (see `SECURITY.md`).
