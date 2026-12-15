# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project adheres to [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.1.4] - 2025-12-16

### Fixed

- **npm publish:** after each upload, wait until the version is visible on the registry (release run 49621089753 reported success but only `@anti-skydive/core@0.1.3` landed; `anti-skydive` stayed on 0.1.2). Re-publish **`anti-skydive@0.1.4`** with the full README on `latest`.

## [0.1.3] - 2025-12-16

### Changed

- **`anti-skydive` npm README:** full project introduction (what/why, install, quick start, platforms, links to docs, demo, and repository), with a short note that the package re-exports `@anti-skydive/core`.

## [0.1.2] - 2025-12-16

### Added

- Unscoped npm package **`anti-skydive`**: re-exports `@anti-skydive/core` (install `npm i anti-skydive` or `npm i @anti-skydive/core`).

## [0.1.1] - 2025-12-16

### Changed

- **BREAKING (npm):** the core package is published as **`@anti-skydive/core`** instead of the unscoped name `anti-skydive` (npm granular tokens could not create the unscoped package). Install with `npm i @anti-skydive/core`. `@anti-skydive/react` and `@anti-skydive/node` **0.1.1** declare a peer on `@anti-skydive/core` (replace 0.1.0 on npm, which expected the missing unscoped peer).

## [0.1.0] - 2026-12-15

### Added

- `anti-skydive` core: `createAnalyzer`, `createSkydiveGuard`, global `SkydiveDetectedError`, `onSkydive` / `offSkydive` / `clearSkydiveHandlers`, `throw` / `event` / `report` modes, `block` + `cooldownMs`.
- Detectors: `rateWindow`, `minInterval`, `timingRegularity`, `pointerTeleport`, `pointerPath`, `syntheticEvents` (opt-in).
- `@anti-skydive/react`: `SkydiveProvider`, `useSkydiveGuard`, `useSkydive`, `useOnSkydive`, `useLastSkydive`.
- `@anti-skydive/node`: `createRequestGuard`, `skydiveMiddleware`.
- VitePress documentation (English + 简体中文) with an interactive human-vs-Skydive demo and a cross-platform contract for native SDKs.
