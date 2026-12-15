# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project adheres to [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.1.0] - 2026-12-15

### Added

- `anti-skydive` core: `createAnalyzer`, `createSkydiveGuard`, global `SkydiveDetectedError`, `onSkydive` / `offSkydive` / `clearSkydiveHandlers`, `throw` / `event` / `report` modes, `block` + `cooldownMs`.
- Detectors: `rateWindow`, `minInterval`, `timingRegularity`, `pointerTeleport`, `pointerPath`, `syntheticEvents` (opt-in).
- `@anti-skydive/react`: `SkydiveProvider`, `useSkydiveGuard`, `useSkydive`, `useOnSkydive`, `useLastSkydive`.
- `@anti-skydive/node`: `createRequestGuard`, `skydiveMiddleware`.
- VitePress documentation (English + 简体中文) with an interactive human-vs-Skydive demo and a cross-platform contract for native SDKs.
