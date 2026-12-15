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

We use [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `chore:`…). For user-facing changes to the npm packages, add a changeset (`pnpm changeset`) and a line in [`CHANGELOG.md`](./CHANGELOG.md) under *Unreleased*.

## Benchmark

`pnpm bench` attacks `bench/target` with Playwright, raw CDP and xdotool (on an X display) across speed multipliers, with and without evasion, plus generated human traces. `pnpm bench:report` regenerates the docs tables (`docs/snippets/bench-results.*.md`). Detector changes should not increase false positives in the benchmark.

## Releasing

The npm packages `anti-skydive`, `@anti-skydive/react` and `@anti-skydive/node` are released together (a Changesets `fixed` group) by [`.github/workflows/release.yml`](./.github/workflows/release.yml) on GitHub (`AnCoSONG/anti-skydive`):

- The workflow runs only in `AnCoSONG/anti-skydive`, never in forks. It runs only on the default branch (`master`, mirrored from Origin `main`) or on a `v*` tag.
- It publishes with `npm publish <tarball> --provenance --access public` through [`scripts/release.mjs`](./scripts/release.mjs). The script packs each package with `pnpm pack` first, so that `workspace:` ranges become real versions. Versions that are already on npm are skipped.
- It authenticates with the `NPM_TOKEN` repository secret (an npm *automation* token with publish rights for `anti-skydive` and the `@anti-skydive` scope). Provenance uses the workflow's OIDC token (`id-token: write`).

**Flow A: release PR (Changesets).**

1. Add changesets in your PRs (`pnpm changeset`).
2. On every push to `master`, the workflow opens or updates a **“chore(release): version packages”** PR that bumps versions and writes the changelogs.
3. Merging that PR pushes to `master` with no pending changesets, so the workflow publishes to npm and creates the git tags and GitHub releases.

Because `master` is mirrored from Origin `main`, merge the release PR on GitHub and then pull it back into Origin (`git pull github master`) before the next mirror push. Otherwise the mirror overwrites the version bump. Flow B avoids this.

**Flow B: version locally, then tag (recommended while Origin is the source of truth).**

```sh
pnpm changeset version          # bump versions + changelogs from pending changesets
pnpm install && pnpm build && pnpm test
pnpm release:dry                # pnpm pack + npm publish --dry-run for every package
git commit -am "chore(release): v0.2.0" && git tag v0.2.0
git push origin main --follow-tags   # the mirror pushes master and the tag to GitHub; the tag triggers the publish
```

If the mirror does not forward tags, push the tag to GitHub directly: `git push github v0.2.0`.

Before tagging, check the package contents with `npm pack --dry-run` inside a package, or with `pnpm release:dry` for all three. Never publish from a laptop.

## Reporting security issues

Please do not open public issues for bypasses that put deployed products at risk; email the maintainers instead (see `SECURITY.md`).
