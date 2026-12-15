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
packages/core      @anti-skydive/core — analyzer, detectors, global error, DOM guard (zero deps)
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

We use [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `chore:`…). For user-facing changes to the npm packages, add a changeset (`pnpm changeset`) and a line in [`CHANGELOG.md`](./CHANGELOG.md) under *Unreleased*.

## Benchmark

`pnpm bench` attacks `bench/target` with Playwright, raw CDP and xdotool (on an X display) across speed multipliers, with and without evasion, plus generated human traces. `pnpm bench:report` regenerates the docs tables (`docs/snippets/bench-results.*.md`). Detector changes should not increase false positives in the benchmark.

## Releasing

The npm packages `@anti-skydive/core`, `anti-skydive` (unscoped re-export), `@anti-skydive/react` and `@anti-skydive/node` are released together (a Changesets `fixed` group) by [`.github/workflows/release.yml`](./.github/workflows/release.yml) on GitHub (`AnCoSONG/anti-skydive`):

- The workflow runs only in `AnCoSONG/anti-skydive`, never in forks.
- **Only a `v*` tag publishes.** The tag must equal the version of all three packages (for example `v0.1.0`), or the job fails before publishing. Pushes to `master` never publish; they only open or update a Changesets "version packages" PR while changesets are pending.
- It publishes with `npm publish <tarball> --provenance --access public` through [`scripts/release.mjs`](./scripts/release.mjs). The script packs each package with `pnpm pack` first, so that `workspace:` ranges become real versions. Versions that are already on npm are skipped, so re-running a tag after a partial failure is safe.
- It authenticates with the `NPM_TOKEN` repository secret. Use a **granular access token** with read and write access to *all packages* and to the `@anti-skydive` org (scoped packages under that org), with "bypass 2FA" enabled. Provenance uses the workflow's OIDC token (`id-token: write`). A token limited to *selected packages* cannot create a package that does not exist yet, which is why the first publish needs *all packages*. After 0.1.0 is out, set up npm **trusted publishing** for each package (GitHub Actions, `AnCoSONG/anti-skydive`, workflow `release.yml`) and narrow or revoke the token.

**Release steps (Origin `main` is the source of truth; GitHub `master` is a mirror):**

```sh
pnpm changeset version          # bump versions + changelogs from pending changesets (skip for the first release, 0.1.0)
pnpm install && pnpm build && pnpm test
pnpm release:dry                # pnpm pack + npm publish --dry-run for every package
git commit -am "chore(release): v0.2.0"
git push origin main            # wait until the mirror has updated GitHub master
git tag v0.2.0 && git push github v0.2.0   # this tag push is what publishes
```

Don't merge the Changesets PR on GitHub: the mirror would overwrite the version bump. Run `pnpm changeset version` on Origin instead. Never publish from a laptop.

## Reporting security issues

Please do not open public issues for bypasses that put deployed products at risk; email the maintainers instead (see `SECURITY.md`).
