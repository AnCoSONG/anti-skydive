# Benchmark

An adversarial benchmark that attacks a protected checkout page with **real automation**: no in-page simulator and no synthetic `dispatchEvent`. Every event below is a *trusted* browser event. The benchmark runs in CI (`bench/`, `pnpm bench`) and this page is regenerated from its output.

## Method

**Target.** `bench/target/index.html` is a checkout page with six product buttons spread over 1200×760 px, a coupon field and an order button. It is protected by `createSkydiveGuard({ maxSpeedup: 3 })` with default detectors.

**Task.** Click 12 products in a fixed order, click the coupon field, type `SKYDIVE-26X` and place the order. That is 14 clicks and 11 keystrokes.

**Attackers.** All three drive real Chromium:

| Driver | How input is produced |
| --- | --- |
| `playwright` | Playwright `page.mouse.move/down/up` and `page.keyboard.press` |
| `cdp` | raw Chrome DevTools Protocol `Input.dispatchMouseEvent` / `Input.dispatchKeyEvent` |
| `xdotool` | OS-level XTEST injection on a real X display into a headed browser. To the page this looks the same as a USB mouse and keyboard. |

**Speed.** *1×* is the **typical human** doing the same task: about 475 ms of decision time per click, then a Fitts' law movement (215 ms + 175 ms/bit), then a 100 ms press; about 230 ms per keystroke. An agent at *N×* divides all of these by *N*. We test 1.5, 2, 3, 5, 10, 26 (Skydive's marketing number) and 50×.

**Evasion.** Every speed runs twice:

- **naive**: what automation does by default. The pointer jumps to the target in one step, and the cadence is fixed.
- **evasive**: a human-mimicking agent. Every interval gets log-normal jitter (CV 0.35), the pointer follows curved minimum-jerk paths with tremor and overshoot, press durations vary, and the click lands at a random point inside the target.

**Humans (false positives).** We have no recorded human traces yet. The human sessions are *generated* from published motor-control statistics and replayed with the trusted CDP driver: Fitts' law timing, minimum-jerk curved paths with tremor, log-normal keystroke intervals with fast digraphs. There are five profiles:

- `typical`
- `power-user` (about 2× faster decisions and movements)
- `fast-typist` (about 140 wpm, 85 ms mean between keys)
- `spam-clicker` (hammers one button about 10 times per second)
- `elderly`

Contributions of real, consented recordings are very welcome; see `bench/README.md`.

## Results

🟢 always detected · 🟡 sometimes · 🔴 never detected although above the limit · ⚪ not detected and at or under the `maxSpeedup` limit, which is the intended behaviour

<!--@include: ../snippets/bench-results.en.md-->

## Reading the results honestly

- **Naive automation is caught at every speed, even 1.5×.** One-step pointer jumps (Playwright `page.click`, CDP, `xdotool mousemove`) trip `pointerTeleport` on the second jump, whatever the cadence. This finding is about the *shape* of the input, not its speed.
- **An evasive agent below about 3× is not detected, by design.** With `maxSpeedup: 3`, an agent that mimics human motion and stays under 3× typical speed is treated as human. If you need to catch slower agents, lower `maxSpeedup` (for example to 2). That raises the risk of flagging fast power users; the `power-user` profile runs at about 2×.
- **Between 3× and 5× is a grey zone.** In the latest run, evasive agents at exactly 3× were caught in about a third of Playwright and CDP sessions and in none of the xdotool sessions. Pointer timing is judged per movement with Fitts' law, so whether one session trips depends on its jitter and its target distances. From about 5× on, evasive agents are reliably caught (usually by `fittsLaw`, and by `pointerTeleport` once paths get too fast to be continuous).
- **Keyboard-only flows are weaker.** Keystroke timing is judged by `minInterval` (6 keys in a row faster than `180 ms / maxSpeedup`) and `rateWindow`. A jittered agent typing at 3–4× can pass. Very fast human typists (130+ wpm) can occasionally trip it at the default limit. For typing-heavy apps, raise the key baseline with `baselineMs: { keydown: 220 }` or raise `maxSpeedup`.
- **Touch is not benchmarked here.** `fittsLaw` and `pointerTeleport` skip touch input, so on touch screens detection relies on rate and interval limits and on timing regularity.
- **The human traces are synthetic.** A false-positive rate measured on model-generated humans is only as good as the model. Treat the false-positive table as a regression guard, not a guarantee.
- **What cannot be caught:** an agent that operates at human speed with human-like motion. That is the boundary of any behaviour-based detector, and usually the outcome you want: the agent has lost its speed advantage.

## Run it yourself

```sh
pnpm install
pnpm --filter bench exec playwright install chromium
DISPLAY=:0 pnpm bench   # xdotool needs an X display; it is skipped without one
pnpm bench:report       # regenerates the tables on this page
```

Environment variables: `MAX_SPEEDUP`, `SPEEDS` (for example `2,5,26`), `DRIVERS` (`playwright,cdp,xdotool`), `TRIALS`, `HUMAN_SEEDS`, `BENCH_FAIL_ON_FP=1` (fail the run on any false positive). In CI the benchmark runs under `xvfb-run` with all three drivers.
