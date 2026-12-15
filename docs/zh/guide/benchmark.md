# 基准测试

这是一个对抗性基准测试：用**真实的自动化工具**攻击受保护的结算页面，不使用页内模拟器，也不调用合成的 `dispatchEvent`。下表中的每一个事件都是浏览器*可信*事件。基准在 CI 中运行（`bench/`，`pnpm bench`），本页根据它的输出重新生成。

## 方法

**目标页面。** `bench/target/index.html` 是一个结算页：6 个商品按钮分布在 1200×760 px 范围内，另有一个优惠码输入框和一个下单按钮。页面由 `createSkydiveGuard({ maxSpeedup: 3 })` 保护，使用默认检测器。

**任务。** 按固定顺序点击 12 个商品，点击优惠码输入框，输入 `SKYDIVE-26X`，然后下单。共 14 次点击、11 次按键。

**攻击者。** 三种驱动都操作真实的 Chromium：

| 驱动 | 输入方式 |
| --- | --- |
| `playwright` | Playwright 的 `page.mouse.move/down/up` 和 `page.keyboard.press` |
| `cdp` | 直接调用 Chrome DevTools Protocol 的 `Input.dispatchMouseEvent` / `Input.dispatchKeyEvent` |
| `xdotool` | 在真实 X 显示器上通过 XTEST 在系统层注入，目标是有界面的浏览器。对页面来说，这和 USB 鼠标、键盘没有区别。 |

**速度。** *1×* 指**普通人**完成同样任务的速度：每次点击约 475 ms 决策时间，然后是 Fitts 定律给出的移动时间（215 ms + 175 ms/bit），再加 100 ms 按压；每次按键约 230 ms。*N×* 的智能体把以上所有时间都除以 *N*。测试档位为 1.5、2、3、5、10、26（Skydive 宣传的数字）和 50×。

**规避。** 每个速度各跑两种：

- **朴素**：自动化工具的默认行为。指针一步跳到目标，节奏固定。
- **规避**：模仿人类的智能体。每个间隔加对数正态抖动（变异系数 0.35），指针沿带震颤和过冲的弯曲最小加加速度轨迹移动，按压时长随机，点击落在目标内的随机位置。

**人类（误报）。** 我们目前还没有真实录制的人类轨迹。人类会话是根据已发表的运动控制统计数据*生成*的，并用可信的 CDP 驱动回放：Fitts 定律计时、带震颤的最小加加速度弯曲轨迹、对数正态按键间隔（包含快速连键）。共 5 个画像：

- `typical`（普通人）
- `power-user`（决策和移动都快约 2 倍）
- `fast-typist`（约 140 wpm，平均按键间隔 85 ms）
- `spam-clicker`（每秒约 10 次狂点同一个按钮）
- `elderly`（老年用户）

非常欢迎贡献经过授权的真实录制数据，见 `bench/README.md`。

## 结果

🟢 总能检出 · 🟡 有时检出 · 🔴 超过阈值却从未检出 · ⚪ 未检出且速度不高于 `maxSpeedup` 阈值，这是预期行为

<!--@include: ../../snippets/bench-results.zh.md-->

## 如实解读

- **朴素自动化在任何速度下都会被抓到，1.5× 也不例外。** 一步跳跃的指针（Playwright `page.click`、CDP、`xdotool mousemove`）在第二次跳跃时触发 `pointerTeleport`，与节奏无关。这一结论来自输入的*形态*，而不是速度。
- **低于约 3× 的规避型智能体按设计不会被检出。** 在 `maxSpeedup: 3` 下，模仿人类动作且速度低于普通人 3 倍的智能体会被视为人类。如果需要抓更慢的智能体，可以降低 `maxSpeedup`（例如设为 2）。代价是误伤高手用户的风险上升：`power-user` 画像的速度约为 2×。
- **3× 到 5× 之间是灰色地带。** 在最近一次运行中，恰好 3× 的规避型智能体在 Playwright 和 CDP 会话中约有三分之一被检出，在 xdotool 会话中没有被检出。指针时间按每次移动用 Fitts 定律判断，所以某次会话是否触发取决于它的抖动和目标距离。从约 5× 起，规避型智能体能被稳定检出（通常由 `fittsLaw` 触发；轨迹快到无法连续时，`pointerTeleport` 也会触发）。
- **纯键盘流程较弱。** 按键时间由 `minInterval`（连续 6 次按键快于 `180 ms / maxSpeedup`）和 `rateWindow` 判断。带抖动、以 3–4× 速度打字的智能体可能漏检。打字极快的人（130 wpm 以上）在默认阈值下偶尔会触发。对打字密集的应用，可以用 `baselineMs: { keydown: 220 }` 提高按键基线，或调高 `maxSpeedup`。
- **本基准没有覆盖触屏。** `fittsLaw` 和 `pointerTeleport` 会跳过触屏输入，所以在触屏上，检测依赖频率和间隔限制以及时间规律性。
- **人类轨迹是合成的。** 在模型生成的人类上测得的误报率，只能和模型本身一样可靠。请把误报表当作回归防线，而不是保证。
- **无法检测的情况：** 以人类速度、用类人动作操作的智能体。这是所有基于行为的检测的边界，而且通常正是你想要的结果：智能体已经失去了速度优势。

## 自己运行

```sh
pnpm install
pnpm --filter bench exec playwright install chromium
DISPLAY=:0 pnpm bench   # xdotool 需要 X 显示器，没有时会自动跳过
pnpm bench:report       # 重新生成本页表格
```

环境变量：`MAX_SPEEDUP`、`SPEEDS`（例如 `2,5,26`）、`DRIVERS`（`playwright,cdp,xdotool`）、`TRIALS`、`HUMAN_SEEDS`、`BENCH_FAIL_ON_FP=1`（出现任何误报时让运行失败）。CI 中基准在 `xvfb-run` 下运行，使用全部三种驱动。
