# anti-skydive adversarial benchmark

Attacks `target/index.html` (a checkout page protected by `createSkydiveGuard`) with real automation and reports detection rate, time-to-detect and false positives. Results are published in the docs as **Benchmark**.

```sh
pnpm install
pnpm --filter bench exec playwright install chromium
pnpm bench          # from the repo root; builds the core first
pnpm bench:report   # renders results/latest.json into docs/snippets/
```

| Variable | Default | |
| --- | --- | --- |
| `MAX_SPEEDUP` | `3` | guard limit |
| `SPEEDS` | `1.5,2,3,5,10,26,50` | agent speed multipliers vs. a typical human |
| `DRIVERS` | `playwright,cdp,xdotool` | xdotool needs `DISPLAY` and is skipped without it |
| `TRIALS` | `3` | runs per cell (evasive plans use a different seed per trial) |
| `HUMAN_SEEDS` | `3` | sessions per human profile |
| `HUMAN_DRIVER` | `cdp` | driver used to replay human sessions |
| `BENCH_FAIL_ON_FP` | — | exit 1 on any false positive |

Layout: `lib/plan.mjs` (task, agent and human motion models), `lib/drivers.mjs` (Playwright / CDP / xdotool), `run.mjs` (server, browsers, matrix), `report.mjs` (Markdown tables).

## Contributing real human traces

The human sessions are generated from motor-control statistics, not recorded. Real recordings make the false-positive numbers much more trustworthy. To contribute one, record consenting users doing the task on `target/index.html`, with timestamps and coordinates of `pointermove`, `pointerdown`, `click` and `keydown` events, but **never key values**. Submit the result as JSON in `traces/` and open a PR.
