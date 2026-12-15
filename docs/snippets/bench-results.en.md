<p class="bench-meta">Run 2026-12-15 06:40 UTC · maxSpeedup = 3 · 3 trial(s) per cell · 4 seed(s) per human profile (driven with cdp) · drivers: playwright, cdp, xdotool</p>

| Agent speed | playwright · naive | playwright · evasive | cdp · naive | cdp · evasive | xdotool · naive | xdotool · evasive |
| --- | --- | --- | --- | --- | --- | --- |
| **1.5×** <small>(at or under the limit)</small> | 🟢 100% · 2.7 s | ⚪ 0% | 🟢 100% · 2.8 s | ⚪ 0% | 🟢 100% · 2.8 s | ⚪ 0% |
| **2×** <small>(at or under the limit)</small> | 🟢 100% · 2.1 s | ⚪ 0% | 🟢 100% · 2.1 s | ⚪ 0% | 🟢 100% · 2.1 s | ⚪ 0% |
| **3×** <small>(at or under the limit)</small> | 🟢 100% · 1.4 s | 🟡 33% · 1.1 s | 🟢 100% · 1.4 s | 🟡 33% · 1.1 s | 🟢 100% · 1.4 s | ⚪ 0% |
| **5×** | 🟢 100% · 825 ms | 🟢 100% · 1.1 s | 🟢 100% · 826 ms | 🟢 100% · 1.2 s | 🟢 100% · 830 ms | 🟢 100% · 1.2 s |
| **10×** | 🟢 100% · 412 ms | 🟢 100% · 566 ms | 🟢 100% · 414 ms | 🟢 100% · 566 ms | 🟢 100% · 417 ms | 🟢 100% · 502 ms |
| **26×** | 🟢 100% · 159 ms | 🟢 100% · 98 ms | 🟢 100% · 160 ms | 🟢 100% · 96 ms | 🟢 100% · 164 ms | 🟢 100% · 99 ms |
| **50×** | 🟢 100% · 83 ms | 🟢 100% · 99 ms | 🟢 100% · 84 ms | 🟢 100% · 99 ms | 🟢 100% · 88 ms | 🟢 100% · 92 ms |

**First detector (all agent runs that were detected)**

| Detector | naive | evasive |
| --- | --- | --- |
| `fittsLaw` | 0 | 14 |
| `pointerTeleport` | 63 | 24 |

| Human profile | Runs | False positives | Fired by |
| --- | --- | --- | --- |
| typical | 4 | 🟢 0 | — |
| power-user | 4 | 🟢 0 | — |
| fast-typist | 4 | 🟢 0 | — |
| spam-clicker | 4 | 🟢 0 | — |
| elderly | 4 | 🟢 0 | — |
