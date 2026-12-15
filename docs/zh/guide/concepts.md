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

## 速度上限：`maxSpeedup`

“超人”的定义由一个选项决定：**`maxSpeedup`**（默认 **3**）。当输入*持续*快于普通人做同样操作速度的 `maxSpeedup` 倍时，就会被标记。所有速度阈值都由它推导，所以调参只需改一个数字：

```ts
createSkydiveGuard({ maxSpeedup: 2 })   // 更严格：高价值流程
createSkydiveGuard({ maxSpeedup: 5 })   // 更宽松：游戏、专业工具
```

默认取 3 的理由：熟练的高手用户大约是普通节奏的 1.5–2 倍。3 倍留出了余量，不会误伤他们，同时能在远低于 26 倍这类宣传数字时就抓住智能体。[基准测试](./benchmark)显示了效果：模仿人类动作的智能体从约 5 倍起能被稳定检出，朴素自动化在任何速度下都会被检出。

普通人基线（`HUMAN_BASELINE_MS`，可用 `baselineMs` 覆盖）：点击 400 ms、按键 180 ms、提交 3 s、导航 1.5 s。在 3 倍下对应的最小间隔为 133 / 60 / 1000 / 500 ms。在*同一位置*狂点按钮是正常的人类行为，因此只受每秒 15 次的绝对生理上限约束，这个上限不随 `maxSpeedup` 变化。

| 检测器 | 识别 | 默认值（`maxSpeedup: 3`） |
| --- | --- | --- |
| `rateWindow` | 持续频率超过上限 | 每 2 秒：34 次按键、2 次提交、4 次导航；指针类 30 次（生理上限） |
| `minInterval` | 连续操作快于 `基线 / maxSpeedup` | 连续 4 次（按键 6 次）；同一位置的重复点击豁免 |
| `fittsLaw` | 目标间点击快于 Fitts 定律允许的速度 | 最近 3 次移动中有 2 次快于 `(250 + 150·log2(D/48+1)) ms / maxSpeedup` |
| `timingRegularity` | 节拍器式的规律时间（与速度无关） | 8 个间隔的变异系数 ≤ 6% 且熵 ≤ 0.5 bit |
| `pointerTeleport` | 光标未经移动就发生跳跃 | 按下位置以 > 8 px/ms 的速度远离上一位置，或 10 秒内出现 2 次单事件 ≥ 200 px 的跳跃（仅鼠标） |
| `pointerPath` | 线性插值的接近轨迹 | 按下前的整段接近轨迹与匀速直线运动的偏差都在 1 px 以内 |
| `syntheticEvents`（需手动开启） | `isTrusted === false` 的事件 | — |

## 评分与加速倍数

每个 finding 包含 `[0, 1]` 区间的 `score`，以及可测量时的 `speedup`（相对人类典型速度的倍数，例如点击间隔 15 ms 对比 400 ms 基线 ≈ **26.7 倍**）。错误的 `detector`/`reason`/`score` 取自最强的 finding，`speedup` 取最大值。

## 守卫行为

- **冷却**：每 `cooldownMs`（1 秒）最多分发一次，避免处理函数被刷屏；`feed()` 仍会返回每一次检测。
- **拦截**：`block: true` 时，可疑事件会被 `preventDefault()` + `stopImmediatePropagation()`，并在 `blockForMs`（2 秒）内持续拦截离散操作；指针移动永不拦截。
- **隔离**：某个 `onSkydive` 处理函数抛错会被捕获并记录，不影响其他处理函数。
