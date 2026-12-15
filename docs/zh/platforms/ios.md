# iOS

`packages/ios` 是一个支持 **iOS 14+** 的 Swift Package / CocoaPod，完整实现了[跨平台契约](/guide/contract)：名称、错误 JSON、模式、默认值和检测公式都与 Web、Android SDK 一致，所以一套后端 schema、一套处理策略就能覆盖所有客户端。

包含两个模块：

| 模块 | 内容 |
| --- | --- |
| `AntiSkydiveCore` | 纯 Swift（只依赖 Foundation）：`SkydiveAnalyzer`、检测器、`SkydiveDetectedError`、`AntiSkydive.onSkydive`、模式分发、`AsyncStream` / Combine publisher。可在 App、App Extension、Linux 服务端和单元测试中运行。 |
| `AntiSkydive` | `SkydiveGuard` 以及 UIKit / SwiftUI 接入层，并重新导出 `AntiSkydiveCore`，App 只需 `import AntiSkydive`。 |

## 快速开始

### 安装

**Swift Package Manager**：在 Xcode 中通过 *File → Add Package Dependencies…* 填入仓库地址，选择 `AntiSkydive` product。也可以写在 `Package.swift` 里：

```swift
.package(url: "https://github.com/AnCoSONG/anti-skydive.git", from: "0.1.0"),
// ...
.product(name: "AntiSkydive", package: "anti-skydive"),
```

Package 清单位于 `packages/ios`。如果你的工具链要求清单在仓库根目录，可以依赖本地 checkout：`.package(path: "../anti-skydive/packages/ios")`。

**CocoaPods**

```ruby
pod 'AntiSkydive', :podspec => 'https://raw.githubusercontent.com/AnCoSONG/anti-skydive/main/packages/ios/AntiSkydive.podspec'
```

### 注册全局处理器并启动 guard

两件事都只需在启动时做一次。全局处理器是研发团队统一决定"检测到之后怎么办"的地方，比如记录日志、发起挑战、限流或结束会话。

::: code-group

```swift [SwiftUI]
import AntiSkydive
import SwiftUI

@main
struct ShopApp: App {
    init() {
        AntiSkydive.onSkydive { error in
            // SkydiveDetectedError { detector, reason, score, speedup, kind, findings, ... }
            Telemetry.post("/api/security/skydive", body: try error.jsonData())
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .skydiveGuard(GuardOptions(source: "shop", block: true))
        }
    }
}
```

```swift [UIKit]
import AntiSkydive
import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {
    let skydiveGuard = SkydiveGuard(GuardOptions(source: "shop", block: true))

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        AntiSkydive.onSkydive { error in
            Telemetry.post("/api/security/skydive", body: try error.jsonData())
        }
        return true
    }
}
```

:::

这样就完成了。guard 创建后会立即启动（`autoStart: true`），观察整个 App 的输入。开启 `block: true` 后，触发检测的那次输入以及之后 `blockForMs`（2 秒）内的所有操作都会被拦截。

当输入持续快于典型人类速度的 `maxSpeedup` 倍（默认 **3** 倍）时，就会被判定为超人速度。敏感流程可以收紧：`GuardOptions(maxSpeedup: 2, source: "checkout", block: true)`，详见[速度上限](#speed-limit-maxspeedup)。

### 观察哪些输入

| 原生输入 | 样本 | 说明 |
| --- | --- | --- |
| 手指 / Apple Pencil 按下 | `touch`（`pointerType` 为 `"touch"` / `"pen"`） | 来自 `UIApplication.sendEvent(_:)`。手指移动从不记录。 |
| 在被触摸的视图内抬起 | `click` | |
| iPadOS 触控板 / 鼠标按下、拖动 | `pointerdown`、`pointermove`（`"mouse"`） | 用于 `pointerTeleport`、`pointerPath`。 |
| 硬件键盘按键按下 | `keydown` | **从不**记录按的是哪个键。 |
| `UITextField` / `UITextView` 文本变化 | `input` | 从不记录文本内容。 |
| `UIViewController.viewDidAppear` | `navigation` | 跳过容器控制器和 UIKit 内部控制器。纯 SwiftUI 导航请用 `.skydiveScreen("Name")`。 |
| 在触摸处理之外调用 `button.sendActions(for: .touchUpInside)` | `click`，`trusted: false` | 程序触发的点击。只有可选启用的 `syntheticEvents` 检测器会使用 `trusted`。 |
| 其他操作 | `record(_:)` | `submit`、`custom`、支付、API 调用… |

可以用 `GuardOptions(observe: [.touch, .click])` 缩小观察范围。

## API

### `AntiSkydive`（全局注册表）

```swift
@discardableResult
static func onSkydive(_ handler: @escaping (SkydiveDetectedError) throws -> Void) -> SkydiveCancellable
static func offSkydive(_ token: SkydiveCancellable)
static func clearSkydiveHandlers()
static func emit(_ error: SkydiveDetectedError)                    // 投递给所有全局处理器
static func dispatch(_ error:, options: DispatchOptions, sender:) throws
static var detections: AsyncStream<SkydiveDetectedError>          // 所有检测结果
static var publisher: AnyPublisher<SkydiveDetectedError, Never>   // Combine
static var log: (String) -> Void                                   // 默认 NSLog
```

无论来自哪个 guard、哪种模式，每次检测都会按注册顺序调用全局处理器，调用在检测发生的线程上同步进行（UIKit 输入即主线程）。某个处理器抛错时会被捕获并记录日志，不会影响其他处理器。`SkydiveCancellable.cancel()` 用于注销处理器；丢弃 token **不会**注销。`SkydiveCancellable` 遵循 Combine 的 `Cancellable`。

### `SkydiveDetectedError`

`struct SkydiveDetectedError: Error, Codable, Sendable`

| 属性 | 类型 | |
| --- | --- | --- |
| `name` | `String` | `"SkydiveDetectedError"` |
| `code` | `String` | `"SKYDIVE_DETECTED"`（`SkydiveDetectedError.errorCode`） |
| `message` | `String` | `[anti-skydive] Superhuman click input detected by "minInterval": … (~26.7x human speed)` |
| `detector`、`reason`、`score` | `String`、`String`、`Double` | 取自得分最高的 finding |
| `speedup` | `Double?` | 所有 finding 中的最大值，例如 `26.7` |
| `kind` | `InputKind` | |
| `source` | `String?` | 即 `GuardOptions.source` |
| `timestamp` | `Double` | 墙钟时间，epoch 毫秒 |
| `findings` | `[Finding]` | 按 `score` 降序排列 |
| `sample` | `InputSample?` | 触发检测的样本（不参与编码） |

`try error.jsonData()` 生成[契约 JSON](/guide/contract)，与 Web 的 `toJSON()` 完全一致。`isSkydiveError(_:)` 是一个便捷的类型判断函数。

### `SkydiveGuard`

```swift
let skydiveGuard = SkydiveGuard(GuardOptions(...))
skydiveGuard.start() / .stop() / .running
skydiveGuard.record(.submit, target: "pay")          // -> SkydiveDetectedError?
skydiveGuard.feed(InputSample(kind: .click, t: ms))  // -> SkydiveDetectedError?
try skydiveGuard.check(.submit)                      // 超人速度时抛出
skydiveGuard.blocking / .lastError / .analyzer / .reset()
```

`feed` 和 `record` 会返回每一次检测结果；向处理器的分发则受 `cooldownMs` 限流。在没有 UIKit 的环境（Linux、单元测试）中，guard 不会观察任何输入，但依然接受 `record` 和 `feed`。

### `GuardOptions`

| 选项 | 默认值 | 含义 |
| --- | --- | --- |
| `mode` | `.event` | `.event`、`.throw` 或 `.report`，见[模式](#模式) |
| `maxSpeedup` | `3` | 允许持续达到的典型人类速度倍数，所有默认速度阈值都由它推导，见[速度上限](#speed-limit-maxspeedup) |
| `baselineMs` | `nil` | `KindTable<Double>`，覆盖各 kind 的人类基线 |
| `threshold` | `0.8` | `score >= threshold` 时触发 |
| `historySize` / `historyMs` | `512` / `10000` | 保留的样本数量 / 时长 |
| `cooldownMs` | `1000` | 两次分发之间的最小间隔 |
| `block` / `blockForMs` | `false` / `2000` | 拦截触发检测的输入及之后的所有操作（移动除外） |
| `source` | `nil` | 写入错误的标签 |
| `detectors` / `extraDetectors` | 默认 / `[]` | 替换或扩展默认检测器 |
| `onDetect` | `nil` | 仅属于该 guard 的处理器，在全局处理器之后调用 |
| `report` / `reportURL` / `urlSession` | `nil` | `.report` 模式的输出；`reportURL` 会收到 JSON `POST` |
| `fatalHandler` | 记录日志 | `.throw` 模式下，来自 UIKit 事件和 `record` / `feed` 的错误交给它处理 |
| `observe` | 全部信号 | `Set<ObservedSignal>` |
| `autoStart` | `true` | 创建后立即启动 |
| `now` | `systemUptime * 1000` | 单调毫秒时钟（与 `UIEvent.timestamp` 同一时钟） |

### 模式

全局处理器总是最先运行，然后是 `onDetect`，接着按模式处理：

| 模式 | iOS 行为 |
| --- | --- |
| `.event`（默认） | `NotificationCenter.default` 发送 `.skydiveDetected`，`userInfo["error"]` 中是错误对象 |
| `.throw` | `try skydiveGuard.check(_:)` 和 `try analyzer.check(_:)` 会抛出；来自 UIKit 事件和 `record` / `feed` 的检测交给 `fatalHandler`（默认只记录日志，不会崩溃） |
| `.report` | 调用 `report` 闭包，和/或向 `reportURL` 发送 JSON `POST`（发出即不管结果） |

### 速度上限：`maxSpeedup` {#speed-limit-maxspeedup}

所有速度阈值都由同一个选项 `maxSpeedup`（默认 `3`）推导：当输入持续快于典型人类做同样操作的 `maxSpeedup` 倍时，判定为超人速度。

| Kind | 人类基线 | 3 倍下的最小间隔 | 3 倍下 `rateWindow` 每 2 秒上限 |
| --- | --- | --- | --- |
| `touch`、`click`、`pointerdown` | 400 ms | 133 ms | 30（绝对上限 15 次/秒，不随倍数变化） |
| `keydown`、`input` | 180 ms | 60 ms | 34 |
| `submit` | 3000 ms | 1000 ms | 2 |
| `navigation` | 1500 ms | 500 ms | 4 |

熟练用户的速度大约是典型节奏的 1.5–2 倍，3 倍不会误伤他们；而宣传速度在 10–50 倍的代理会很早被发现。高价值流程可以调低，游戏可以调高：

```swift
.skydiveGuard(GuardOptions(maxSpeedup: 2, source: "checkout", block: true))
SkydiveGuard(GuardOptions(maxSpeedup: 6))                   // 节奏类游戏
SkydiveGuard(GuardOptions(baselineMs: [.keydown: 250]))     // 用户群打字偏慢
```

`timingRegularity`、`pointerTeleport`、`pointerPath` 和 `syntheticEvents` 与速度无关，不受 `maxSpeedup` 影响。finding 的 `speedup` 始终是 `基线 / 实际间隔`（`fittsLaw` 为 Fitts 定律时间 / 实际时间）。

在 iOS 上，指针规则对触摸的映射如下：

- 反复点同一个位置（两次点击相距小于 `sameSpotPx`，即 24 pt）属于人类行为，不受 `minInterval` 约束，只适用 `rateWindow` 每秒 15 次的绝对上限。代理在不同目标之间以快于 133 ms 的间隔跳点，连续 4 个间隔后会被 `minInterval` 发现。
- `fittsLaw` 跳过 touch（手指不像光标那样移动），只作用于 iPadOS 触控板和鼠标点击。
- `pointerTeleport` 跳过 touch 和 pen；在 iPadOS 上，它的单事件跳跃规则作用于鼠标 `pointermove`。

### `SkydiveAnalyzer`（纯引擎）

```swift
let analyzer = SkydiveAnalyzer(AnalyzerOptions(maxSpeedup: 3, threshold: 0.8, source: "server"))
analyzer.feed(sample)     // -> SkydiveDetectedError?
analyzer.inspect(sample)  // -> [Finding]，包括低于阈值的
try analyzer.check(sample)
analyzer.reset()
```

线程安全（内部一把锁），分配很少，并且从不接触 UIKit。

### 检测器

内置检测器的默认值与契约一致；除 `PointerTeleportDetector` 外都是 struct。按 kind 区分的参数使用 `KindTable`：一个字典字面量，外加可选的 `fallback`（相当于 Web 的 `default` 键）。

| 检测器 | 选项（默认值） |
| --- | --- |
| `RateWindowDetector` | `windowMs: 2000`，`maxSpeedup: 3`，`baselineMs`，`maxEvents`（显式值优先；推导值：touch/click/pointerdown 为 15 次/秒，其他为 `ceil(windowMs / (baseline / maxSpeedup))`） |
| `MinIntervalDetector` | `maxSpeedup: 3`，`baselineMs`，`minMs`（显式值优先；推导值：`baseline / maxSpeedup`），`consecutive: 4`，`sameSpotPx: 24` |
| `FittsLawDetector` | `maxSpeedup: 3`，`aMs: 100`，`bMs: 150`，`targetWidthPx: 48`，`minDistancePx: 48`，`violations: 2`，`window: 3`（只看 click，跳过 touch） |
| `TimingRegularityDetector` | `kinds: [.click, .pointerdown, .touch, .keydown]`，`samples: 8`，`maxGapMs: 2000`，`maxCv: 0.06`，`minEntropy: 0.5` |
| `PointerTeleportDetector` | `maxSpeedPxPerMs: 8`，`minDistancePx: 40`，`jumpPx: 200`，`jumps: 2`，`jumpWindowMs: 10000`（touch 和 pen 豁免；有状态，是 `final class`） |
| `PointerPathDetector` | `samples: 10`，`maxDeviationPx: 0.75`，`maxVelocityCv: 0.05`，`minLengthPx: 80` |
| `SyntheticEventsDetector` | 需手动启用，标记 `trusted == false` 的样本 |

`Detectors.defaults(maxSpeedup:baselineMs:)` 按上表顺序返回前六个。`Detectors.humanBaselineMs`、`Detectors.physiologicalMaxPerSecond` 和 `Detectors.defaultMaxSpeedup` 提供相应常量。`RateWindowDetector` 和 `MinIntervalDetector` 的 `limit(for:)` 返回某个 kind 实际生效的阈值。

遵循 `Detector` 协议即可编写自定义检测器：

```swift
struct NoPasteDetector: Detector {
    let name = "noPaste"
    let kinds: Set<InputKind>? = [.custom]
    func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        sample.target == "paste" ? Finding(detector: name, reason: "pasted", score: 0.9) : nil
    }
}
```

`context.history(.click, .touch)` 按时间从旧到新返回这些 kind 的近期样本，包含当前样本。检测器在 analyzer 的锁内运行，因此自身无需额外同步，但不能回调 analyzer。

### SwiftUI

| 修饰符 | |
| --- | --- |
| `.skydiveGuard(_ options: GuardOptions = .init())` | 为该视图层级创建并持有一个 guard：出现时启动、消失时停止，并通过 `@Environment(\.skydiveGuard)` 提供给子视图。 |
| `.skydiveGuard(_ guard: SkydiveGuard)` | 同上，但使用已有的 guard。 |
| `.onSkydive { error in }` | 在主线程接收所有检测。 |
| `.skydiveScreen("Checkout")` | 出现时记录一次 `navigation`（适用于不会新建 view controller 的 SwiftUI 导航）。 |

### UIKit 补充

- **`SkydiveWindow`**：`UIWindow` 子类，只把自己窗口的事件交给 `window.skydiveGuard`，不做全局拦截。这个 guard 需要以 `autoStart: false` 创建。
- **`gestureRecognizer.skydiveRecord(.submit, into: skydiveGuard)`**：手势每次识别成功时记录一次操作，比如滑动确认。

## 实践示例

### 拦截代理速度的下单并上报

```swift
let checkoutGuard = SkydiveGuard(GuardOptions(
    source: "checkout",
    mode: .report,
    reportURL: URL(string: "https://api.example.com/security/skydive"),
    block: true
))
```

### 敏感操作前确认是真人

```swift
func placeOrder() async throws {
    try checkoutGuard.check(.submit, target: "place-order")  // 会抛出 SkydiveDetectedError
    try await api.placeOrder()
}
```

### 用 async/await 处理检测

```swift
Task {
    for await error in AntiSkydive.detections {
        await SecurityCenter.shared.challenge(reason: error.reason)
    }
}
```

### 调整阈值

先调 `maxSpeedup`，它会同时移动所有速度阈值：

```swift
SkydiveGuard(GuardOptions(maxSpeedup: 2))   // 更严格：支付、账户变更
SkydiveGuard(GuardOptions(maxSpeedup: 6))   // 更宽松：游戏、专业工具
```

需要更细的控制时，显式传入检测器（此时要分别给每个检测器传 `maxSpeedup`）：

```swift
SkydiveGuard(GuardOptions(
    detectors: [
        RateWindowDetector(maxEvents: [.touch: 50, .click: 50]),   // 节奏类游戏
        MinIntervalDetector(maxSpeedup: 5, consecutive: 6),
        TimingRegularityDetector(maxCv: 0.04),
    ],
    threshold: 0.9
))
```

### 识别程序触发的点击

```swift
SkydiveGuard(GuardOptions(extraDetectors: [SyntheticEventsDetector()]))
```

在触摸处理之外调用 `button.sendActions(for: .touchUpInside)` 会被记录为 untrusted `click`。VoiceOver 和切换控制触发的操作永远不会被标记为 untrusted。由 XCUITest 驱动的构建不要启用这个检测器。

### 只保护一个窗口

```swift
let window = SkydiveWindow(windowScene: scene)
window.skydiveGuard = SkydiveGuard(GuardOptions(source: "payment", block: true, autoStart: false))
```

### 服务端或离线分析

`AntiSkydiveCore` 可以在 Linux 上编译。把客户端采集的样本交给 `SkydiveAnalyzer` 重放，结果与设备上一致。

## 平台说明

- **拦截方式**：第一个启动的 guard 会对 `UIApplication.sendEvent(_:)`、`UIControl.sendAction(_:to:for:)` / `sendActions(for:)` 和 `UIViewController.viewDidAppear(_:)` 做一次 method swizzling，并监听文本变化通知。已停止的 guard 不再接收任何输入；没有 guard 运行时，这些 swizzle 只是开销很小的直接转发。
- **拦截语义**：在按下时被拦截的触摸，其整个生命周期（包括移动和抬起）都会被吞掉，UIKit 不会看到半个手势。如果检测在抬起（`click`）时才触发，按下事件已经送达；此时拦截期间会抑制 `UIControl` 的 action，但这最后一次触摸上的 SwiftUI `Button` 和手势识别器的 action 仍可能触发。硬件按键从按下到抬起整体拦截。
- **隐私**：从不记录按键字符、文本内容或屏幕内容。样本只包含时间戳、坐标和目标标签（`accessibilityIdentifier` 或视图类型名）。
- **性能**：在真实输入流上，release 构建中每个样本约 13 µs；触控板历史记录满 512 个样本时最多约 40 µs。手指移动完全不记录。
- **线程**：`SkydiveAnalyzer`、`SkydiveGuard` 和 `AntiSkydive` 都是线程安全的。UIKit 输入在主线程处理，处理器在检测发生的线程上运行。
- **无障碍**：VoiceOver、切换控制和全键盘控制用户以正常人类速度操作，默认检测器不会误判他们。
