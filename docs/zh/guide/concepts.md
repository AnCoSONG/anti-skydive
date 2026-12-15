# 核心概念

```
 原生/DOM 事件 ──► Guard（平台绑定）──► InputSample ──► Analyzer ──► Detectors ──► Findings
                                                                                     │ score ≥ threshold
                                                                                     ▼
                                     onSkydive 处理函数 ◄── SkydiveDetectedError ──► mode: throw | event | report
```

## 样本（Sample）

各平台绑定会把原生输入转换为 `InputSample`：`kind`（`click`、`keydown`、`pointermove`、`submit`、`navigation` 等）、单调时间戳 `t`（毫秒），以及指针坐标和 `pointerType`。引擎只看样本，因此同一算法可以运行在 Web、Node、iOS 和 Android 上。

## 分析器（Analyzer）

`createAnalyzer()` 是纯粹、平台无关的引擎。它维护有界历史（最多 512 条、10 秒），对每个样本运行匹配的检测器；只要有一个 finding 的 `score >= threshold`（默认 `0.8`），就返回 `SkydiveDetectedError`。它从不抛出异常，也从不访问 DOM。

## 检测器（Detector）

| 检测器 | 识别 | 默认值 |
| --- | --- | --- |
| `rateWindow` | 窗口内操作过多 | 每秒 15 次点击 / 25 次按键 / 2 次提交 / 4 次导航 |
| `minInterval` | 连续操作快于人类极限 | 连续 3 个间隔低于 60 ms（点击）/ 25 ms（按键） |
| `timingRegularity` | 节拍器式的规律时间 | 8 个间隔的变异系数 ≤ 6% 且熵 ≤ 0.5 bit |
| `pointerTeleport` | 无移动的远距离点击（光标瞬移） | > 8 px/ms 且 ≥ 40 px（仅鼠标） |
| `pointerPath` | 完美直线、匀速轨迹 | 偏差 ≤ 0.75 px，速度变异系数 ≤ 5%，长度 ≥ 80 px |
| `syntheticEvents`（需手动开启） | `isTrusted === false` 的事件 | — |

参考的人类数据：点击速度世界纪录约 14 次/秒（≈ 70 ms），快速打字者按键间隔平均 80–120 ms，人类时间间隔的变异系数通常为 20–60%。

## 评分与加速倍数

每个 finding 包含 `[0, 1]` 区间的 `score`，以及可测量时的 `speedup`（相对人类典型速度的倍数，例如点击间隔 15 ms 对比 400 ms 基线 ≈ **26.7 倍**）。错误的 `detector`/`reason`/`score` 取自最强的 finding，`speedup` 取最大值。

## 守卫行为

- **冷却**：每 `cooldownMs`（1 秒）最多分发一次，避免处理函数被刷屏；`feed()` 仍会返回每一次检测。
- **拦截**：`block: true` 时，可疑事件会被 `preventDefault()` + `stopImmediatePropagation()`，并在 `blockForMs`（2 秒）内持续拦截离散操作；指针移动永不拦截。
- **隔离**：某个 `onSkydive` 处理函数抛错会被捕获并记录，不影响其他处理函数。
