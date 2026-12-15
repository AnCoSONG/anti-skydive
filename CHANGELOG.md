# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project adheres to [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added

- `maxSpeedup` option (default `3`) and `baselineMs`: one number derives every speed threshold (`baseline / maxSpeedup`).
- `fittsLaw` detector: distance-aware click-to-click timing.
- `pointerTeleport` now also detects repeated single-event pointer jumps (Playwright `page.click`, CDP, xdotool).
- Adversarial benchmark (`bench/`) with Playwright, CDP and xdotool drivers, run in CI and published in the docs.
- Release workflow (Changesets + `npm publish --provenance`).

### Changed

- `minInterval` thresholds are derived from `maxSpeedup`; it now needs 4 consecutive intervals (6 for keys), and same-spot pointer repeats are exempt.
- `rateWindow` uses a 2 s window; key, submit and navigation limits are derived from `maxSpeedup`; pointer kinds keep an absolute 15/s ceiling.
- `pointerPath` checks the whole approach path before each press against straight-line, constant-velocity motion.

## [0.1.0] - 2026-12-15

### Added

- `anti-skydive` core: `createAnalyzer`, `createSkydiveGuard`, global `SkydiveDetectedError`, `onSkydive` / `offSkydive` / `clearSkydiveHandlers`, `throw` / `event` / `report` modes, `block` + `cooldownMs`.
- Detectors: `rateWindow`, `minInterval`, `timingRegularity`, `pointerTeleport`, `pointerPath`, `syntheticEvents` (opt-in).
- `@anti-skydive/react`: `SkydiveProvider`, `useSkydiveGuard`, `useSkydive`, `useOnSkydive`, `useLastSkydive`.
- `@anti-skydive/node`: `createRequestGuard`, `skydiveMiddleware`.
- VitePress documentation (English + 简体中文) with an interactive human-vs-Skydive demo and a cross-platform contract for native SDKs.
