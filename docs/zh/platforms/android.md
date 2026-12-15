# Android

`packages/android` 是一个支持 **Android 5.0+（minSdk 21）** 的 Kotlin 库，完整实现了[跨平台契约](/guide/contract)：名称、错误 JSON、模式、默认值和检测公式都与 Web、iOS SDK 一致，所以一套后端 schema、一套处理策略就能覆盖所有客户端。

包含三个构件：

| 构件 | 内容 |
| --- | --- |
| `dev.antiskydive:anti-skydive-core` | 纯 Kotlin/JVM（只依赖 `kotlinx-coroutines-core`）：`SkydiveAnalyzer`、检测器、`SkydiveDetectedException`、`AntiSkydive.onSkydive`、模式分发、`AntiSkydive.events` `Flow`。可在 App、服务端和普通 JUnit 测试中运行。 |
| `dev.antiskydive:anti-skydive-android` | `SkydiveGuard`：通过 `ActivityLifecycleCallbacks` 安装的 `Window.Callback` 拦截、注入输入信号、无障碍服务点击、`AntiSkydive.install(...)`。以 `api` 依赖暴露 core。 |
| `dev.antiskydive:anti-skydive-compose` | Jetpack Compose 的 `Modifier.skydiveGuard()`。 |

## 快速开始

### 安装

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("dev.antiskydive:anti-skydive-android:0.1.0")
    implementation("dev.antiskydive:anti-skydive-compose:0.1.0") // 可选，Jetpack Compose
}
```

::: tip 从源码构建
在构件发布到 Maven Central 之前，可以执行 `cd packages/android && ./gradlew publishToMavenLocal` 发布到本地 Maven 仓库，并在 repositories 中加入 `mavenLocal()`。也可以使用复合构建：

```kotlin
// settings.gradle.kts
includeBuild("../anti-skydive/packages/android") {
    dependencySubstitution {
        substitute(module("dev.antiskydive:anti-skydive-android")).using(project(":android"))
        substitute(module("dev.antiskydive:anti-skydive-compose")).using(project(":compose"))
    }
}
```
:::

### 安装 guard 并注册全局处理器

两件事都只需在 `Application.onCreate` 中做一次。全局处理器是研发团队统一决定"检测到之后怎么办"的地方，比如记录日志、发起挑战、限流或结束会话。

::: code-group

```kotlin [Kotlin]
import dev.antiskydive.AntiSkydive
import dev.antiskydive.SkydiveMode
import dev.antiskydive.android.install

class ShopApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AntiSkydive.install(this) {
            source = "shop"
            block = true
        }
        AntiSkydive.onSkydive { error ->
            // SkydiveDetectedException { detector, reason, score, speedup, kind, findings, toMap(), toJson() }
            Telemetry.post("/api/security/skydive", error.toJson())
        }
    }
}
```

```java [Java]
public final class ShopApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        SkydiveGuardOptions options = new SkydiveGuardOptions();
        options.setSource("shop");
        options.setBlock(true);
        SkydiveGuard.installGlobal(this, options);
        AntiSkydive.onSkydive(error -> Telemetry.post("/api/security/skydive", error.toJson()));
    }
}
```

:::

在 manifest 中注册 `Application` 类（`android:name=".ShopApp"`）就完成了：每个 Activity 的窗口从 `onCreate` 起都会被观察。开启 `block = true` 后，触发检测的那次输入以及之后 `blockForMs`（2 秒）内的所有操作都会被拦截。

### 设置速度上限：`maxSpeedup`

"多快算太快"由一个选项决定：当输入**持续**快于普通人做同样操作的 `maxSpeedup` 倍时，就判定为超人速度。默认值为 **3**。

::: code-group

```kotlin [Kotlin]
AntiSkydive.install(this) {
    maxSpeedup = 2.0                                  // 更严格，例如支付流程
    baselineMs = mapOf(InputKind.TOUCH to 600.0)      // 可选：你的用户点击比一般人慢
}
```

```java [Java]
SkydiveGuardOptions options = new SkydiveGuardOptions();
options.setMaxSpeedup(2.0);
SkydiveGuard.installGlobal(this, options);
```

:::

默认检测器的所有速度阈值都等于 `baseline / maxSpeedup`，其中按类型的人类基准值见 `Detectors.HUMAN_BASELINE_MS`：

| 类型 | 人类基准 | 3× 时的上限（默认） | 2× 时的上限 |
| --- | --- | --- | --- |
| `touch` / `click` / `pointerdown` | 400 ms | 133 ms | 200 ms |
| `keydown` / `input` | 180 ms | 60 ms | 90 ms |
| `submit` | 3000 ms | 1000 ms | 1500 ms |
| `navigation` | 1500 ms | 500 ms | 750 ms |

- **为什么是 3。** 熟练的重度用户大约是普通节奏的 1.5–2 倍，3 倍不会误伤他们。Agent 宣传的速度是 10–50 倍，即使刻意"拟人化"放慢到 3–5 倍也会被识别。高价值流程可以调低，游戏可以调高。
- **同一位置连点单独处理。** 狂点同一个按钮是人类行为，所以 `minInterval` 会豁免彼此相距不到 24 px 的点击。`rateWindow` 仍然对指针输入施加绝对上限：**每秒 15 次**（2 秒 30 次），不随 `maxSpeedup` 缩放。
- **并非只看速度。** `timingRegularity`、`pointerTeleport`、`pointerPath` 和 `syntheticEvents` 不受 `maxSpeedup` 影响。
- 每个错误上的 `speedup` 都是 `基准 / 实测间隔`，所以 `maxSpeedup = 3` 的含义就是"`speedup` 持续超过 3 时触发"。
- `maxSpeedup` 和 `baselineMs` 用于构建默认检测器。传入 `detectors` 时，请把 `maxSpeedup` 分别传给各个工厂方法。

### 观察哪些输入

| 原生输入 | 样本 | 说明 |
| --- | --- | --- |
| 手指按下（`ACTION_DOWN` / `ACTION_POINTER_DOWN`） | `touch`（`pointerType` 为 `"touch"`） | 来自 `Window.Callback.dispatchTouchEvent`。手指移动从不记录。 |
| 在触摸阈值（touch slop）内抬起 | `click` | |
| 拖动后抬起 | `scroll` | |
| 鼠标 / 手写笔按下 | `pointerdown`（`"mouse"` / `"pen"`） | 用于 `pointerTeleport`（仅鼠标）。 |
| 鼠标 / 手写笔移动与悬停 | `pointermove` | 来自 `dispatchTouchEvent` 和 `dispatchGenericMotionEvent`，用于 `pointerPath`。 |
| 鼠标滚轮（`ACTION_SCROLL`） | `scroll` | |
| 按键按下，仅首个事件（不含长按重复） | `keydown` | 来自 `dispatchKeyEvent`。**从不**记录按的是哪个键。 |
| `Activity.onResume` | `navigation` | `target` 为 Activity 的简单类名。Fragment 或 Compose 导航请调用 `record(InputKind.NAVIGATION)`。 |
| 无障碍服务执行的点击，且之前 500 ms 内没有物理输入 | 带 `accessibility-action` 信号的 `click` | 通过 decor view 上的 `AccessibilityDelegate` 获取，仅在无障碍开启时生效。 |
| `EditText` 文本变化 | `input` | 按字段开启：`editText.addTextChangedListener(guard.textWatcher("email"))`。从不记录文本内容。 |
| 其他任何操作 | `record(...)` | `submit`、`custom`、购买、API 调用…… |

触摸类样本使用 `MotionEvent.getEventTime()`，其他样本使用 `SystemClock.uptimeMillis()`，两者是同一时钟。

可以用 `observe = setOf(ObservedSignal.TOUCH, ObservedSignal.CLICK)` 限制观察范围。

### 注入输入信号

每个触摸和按键样本都会检查 Android 暴露出来的注入痕迹。只要命中 `untrustedSignals` 中的任一信号，样本就会被标记为 `trusted = false`，其 `signals` 属性列出具体命中的信号。只有需手动开启的 `syntheticEvents` 检测器会使用 `trusted`，它的 finding 会在 `details.signals` 中报告这些信号。

| 信号 | 触发条件 | 常见来源 |
| --- | --- | --- |
| `virtual-device` | 触摸事件 `deviceId <= 0`，或 `InputDevice` 是虚拟设备 | `Instrumentation`、`adb shell input`、`injectInputEvent`、代码调用 `View.dispatchTouchEvent` |
| `unregistered-device` | `deviceId` 不属于任何已注册的 `InputDevice` | 伪造的事件 |
| `unknown-tool` | `TOOL_TYPE_UNKNOWN` | 未设置 pointer properties 的 `MotionEvent.obtain(...)` |
| `unknown-source` | `SOURCE_UNKNOWN`，或指针事件的 source 不属于 pointer 类 | 手工构造的事件 |
| `generated-gesture` | 框架标志 `FLAG_IS_GENERATED_GESTURE` | `AccessibilityService.dispatchGesture` |
| `virtual-key` | 来自虚拟键盘设备、但没有 `FLAG_SOFT_KEYBOARD` 的按键 | `Instrumentation.sendKeyDownUpSync`、`adb shell input keyevent` |
| `accessibility-action` | 之前没有物理输入的点击 | `AccessibilityNodeInfo.performAction(ACTION_CLICK)`，包括通过 UI 树操控界面的 agent |
| `obscured` | `FLAG_WINDOW_IS_(PARTIALLY_)OBSCURED` | 窗口上方有悬浮层。仅作为证据，默认不会标记为不可信 |

只有设置 `accessibilityActionsUntrusted = true`（默认 `false`）时，`accessibility-action` 才会让样本变为不可信，因此 TalkBack、Switch Access 用户永远不会被 `syntheticEvents` 误判。速度类检测器对所有样本一视同仁，所以以 26 倍速操控无障碍树的 agent 依然会被抓到。

## API

### `AntiSkydive`（全局注册表）

```kotlin
object AntiSkydive {
    fun onSkydive(handler: SkydiveHandler): Unsubscribe        // 调用 unsubscribe()，或直接 off()
    fun offSkydive(handler: SkydiveHandler)
    fun clearSkydiveHandlers()
    fun emitSkydive(error: SkydiveDetectedException)          // 分发给所有全局处理器
    val events: SharedFlow<SkydiveDetectedException>          // EVENT 模式的检测结果
    var logger: SkydiveLogger                                 // install() 后为 android.util.Log
}

// dev.antiskydive.android（扩展函数；Java 使用 SkydiveGuard.installGlobal / uninstallGlobal / getCurrent）
fun AntiSkydive.install(application: Application, options: SkydiveGuardOptions = SkydiveGuardOptions()): SkydiveGuard
fun AntiSkydive.install(application: Application, configure: SkydiveGuardOptions.() -> Unit): SkydiveGuard
fun AntiSkydive.uninstall()
val AntiSkydive.guard: SkydiveGuard?
```

每一次被分发的检测，不论来自哪个 guard、处于哪种模式，都会按注册顺序、在检测所在线程（UI 输入即主线程）上同步调用处理器。抛出异常的处理器会被捕获并记录日志，不会影响其他处理器。同一个处理器实例重复注册不会生效。

`events` 是热 `SharedFlow`，没有 replay，缓冲 64 条，收集过慢时丢弃最旧的条目。像其他 Flow 一样用 `lifecycleScope` / `repeatOnLifecycle` 收集即可。

### `SkydiveDetectedException`

`class SkydiveDetectedException : RuntimeException`，并提供 `typealias SkydiveDetectedError = SkydiveDetectedException`。

| 属性 | 类型 | |
| --- | --- | --- |
| `name` | `String` | `"SkydiveDetectedError"` |
| `code` | `String` | `"SKYDIVE_DETECTED"`（`SKYDIVE_ERROR_CODE`） |
| `message` | `String` | `[anti-skydive] Superhuman click input detected by "minInterval": … (~26.7x human speed)` |
| `detector`、`reason`、`score` | `String`、`String`、`Double` | 取自得分最高的 finding |
| `speedup` | `Double?` | 所有 finding 中的最大值，例如 `26.7` |
| `kind` | `InputKind` | `kind.wire` 为契约中的字符串，例如 `"click"` |
| `source` | `String?` | `SkydiveGuardOptions.source` |
| `timestamp` | `Long` | 墙钟时间，epoch 毫秒 |
| `findings` | `List<Finding>` | 按 `score` 降序 |
| `sample` | `InputSample` | 触发检测的样本（不序列化） |

`toMap()` 以有序 map 返回[契约 JSON](/guide/contract#error-shape)，`toJson()` 无需额外依赖即可序列化，内容与 Web 的 `toJSON()` 完全相同。`isSkydiveError(value)` 也会沿 `cause` 链查找。

### `SkydiveGuard`

```kotlin
val guard = SkydiveGuard(SkydiveGuardOptions())
guard.install(application) / guard.uninstall()      // 所有 Activity
guard.attach(activity) / guard.attach(window)        // 单个窗口，例如 Dialog
guard.detach(window)
guard.start() / guard.stop() / guard.running         // stop() 后输入直接放行
guard.record(InputKind.SUBMIT, target = "pay")       // -> SkydiveDetectedException?（THROW 模式下抛出）
guard.feed(InputSample(InputKind.CLICK, t = ms))     // -> SkydiveDetectedException?（THROW 模式下抛出）
guard.feedObserved(sample)                           // 供自定义接入层使用：-> Boolean（是否拦截），从不抛出
guard.textWatcher(target = "email")                  // 记录 `input` 的 TextWatcher
guard.blocking / guard.lastError / guard.analyzer / guard.engine / guard.reset()
guard.isAttached(view)
```

`feed` 和 `record` 会返回每一次检测；分发给处理器的频率受 `cooldownMs` 限制。core 构件中的 `SkydiveGuardEngine` 是与平台无关的部分，语义与 Web guard 的 `feed()` 完全一致。

### `SkydiveGuardOptions`

可变的选项类，可配合 `install { }` DSL、`skydiveGuardOptions { }` 或 Java setter 使用。guard 创建时会对这些值做快照。

| 选项 | 默认值 | 含义 |
| --- | --- | --- |
| `mode` | `SkydiveMode.EVENT` | `EVENT`、`THROW` 或 `REPORT`，见[模式](#模式) |
| `maxSpeedup` | `3.0` | 允许持续达到的普通人速度倍数，见 [`maxSpeedup`](#设置速度上限-maxspeedup) |
| `baselineMs` | `emptyMap()` | 按类型覆盖 `Detectors.HUMAN_BASELINE_MS` 的人类基准（ms） |
| `threshold` | `0.8` | finding 的 `score >= threshold` 时触发 |
| `historySize` / `historyMs` | `512` / `10000` | 保留的样本 |
| `cooldownMs` | `1000` | 两次分发之间的最小间隔 |
| `block` / `blockForMs` | `false` / `2000` | 拦截触发检测的输入及之后的所有操作（移动除外） |
| `source` | `null` | 复制到错误上的标签 |
| `detectors` / `extraDetectors` | 默认 / `emptyList()` | 替换或扩展默认检测器 |
| `onDetect` | `null` | guard 局部处理器，在全局处理器之后调用 |
| `report` / `reportUrl` / `reportSender` | `null` / `null` / HTTP | `REPORT` 模式的输出。`reportUrl` 在后台线程收到 JSON `POST`（需要 `INTERNET` 权限）。 |
| `fatalHandler` | 记录日志 | 接收 guard 自行观察的输入（窗口、Compose）在 `THROW` 模式下产生的异常，这些地方没有调用方可以捕获 |
| `observe` | 全部信号 | `Set<ObservedSignal>` |
| `untrustedSignals` | 除 `obscured` 外全部 | 会让样本变为 `trusted = false` 的信号 |
| `accessibilityActionsUntrusted` | `false` | 同时把无障碍服务的点击标记为不可信 |
| `clock` | `SystemClock.uptimeMillis()` | 单调毫秒时钟，用于测试 |

### 模式

全局处理器总是最先执行，然后是 `onDetect`，之后：

| 模式 | Android 行为 |
| --- | --- |
| `EVENT`（默认） | 发送到 `AntiSkydive.events`（`SharedFlow<SkydiveDetectedException>`） |
| `THROW` | `feed()` / `record()` 向调用方抛出 `SkydiveDetectedException`。窗口和 Compose 输入产生的异常交给 `fatalHandler`（默认：记录日志，不崩溃）。设置 `fatalHandler = { throw it }` 可让其崩溃并进入崩溃上报。 |
| `REPORT` | 调用 `report` lambda，和/或向 `reportUrl` 发送 JSON `POST`（发后即忘，超时 5 秒） |

### `SkydiveAnalyzer`（纯引擎）

```kotlin
val analyzer = SkydiveAnalyzer(AnalyzerOptions(maxSpeedup = 3.0, threshold = 0.8, source = "server"))
analyzer.maxSpeedup       // 3.0
analyzer.feed(sample)     // -> SkydiveDetectedException?（返回而不是抛出）
analyzer.inspect(sample)  // -> List<Finding>，包括低于阈值的
analyzer.reset()
```

线程安全（一把内部锁），从不调用 Android API。

### 检测器

`Detectors` 提供内置检测器的工厂方法，默认值与契约一致。速度类检测器接收 `maxSpeedup`（默认 `Detectors.DEFAULT_MAX_SPEEDUP = 3.0`）和 `baselineMs`（合并到 `Detectors.HUMAN_BASELINE_MS` 之上）。显式的按类型上限（`maxEvents`、`minMs`）优先于推导值，`defaultMaxEvents` / `defaultMinMs` 作用于所有未单独配置的类型（对应 Web 的 `default` 键）。

| 检测器 | 选项（默认值） | 触发条件 |
| --- | --- | --- |
| `Detectors.rateWindow` | `windowMs = 2000`，`maxSpeedup = 3.0`，`baselineMs`，`maxEvents`，`defaultMaxEvents = null` | 窗口内操作数超过上限：触摸、点击、按下为 30（每秒 15 次，绝对值）；按键（34）、输入（34）、提交（2）、导航（4）在 3× 时为 `ceil(windowMs / (baseline / maxSpeedup))`。移动、滚动和自定义类型不限。 |
| `Detectors.minInterval` | `maxSpeedup = 3.0`，`baselineMs`，`minMs`，`consecutive = 4`，`sameSpotPx = 24`，`defaultMinMs = null` | 同类型最近 4 个间隔全部低于 `baseline / maxSpeedup`。相距不到 24 px 的触摸、点击和按下豁免。 |
| `Detectors.fittsLaw` | `maxSpeedup = 3.0`，`aMs = 100`，`bMs = 150`，`targetWidthPx = 48`，`minDistancePx = 48`，`violations = 2`，`window = 3` | 鼠标或手写笔在相距较远的目标间点击，快于费茨定律在 `maxSpeedup ×` 人类速度下允许的时间（最近 3 次移动中有 2 次，且包含最新一次）。跳过触摸。 |
| `Detectors.timingRegularity` | `kinds = {click, pointerdown, touch, keydown}`，`samples = 8`，`maxGapMs = 2000`，`maxCv = 0.06`，`minEntropy = 0.5` | 任意速度下节拍器般规律的间隔。 |
| `Detectors.pointerTeleport` | `maxSpeedPxPerMs = 8`，`minDistancePx = 40`，`jumpPx = 200`，`jumps = 2`，`jumpWindowMs = 10000` | 鼠标按下的位置远到手不可能移过去，或鼠标在 10 秒内两次单个事件跳动 200 px 以上（有状态；单次跳动，例如光标重新进入窗口，永不触发）。触摸和手写笔豁免。 |
| `Detectors.pointerPath` | `samples = 10`，`maxDeviationPx = 0.75`，`maxVelocityCv = 0.05`，`minLengthPx = 80` | 完全笔直、匀速的鼠标轨迹。 |
| `Detectors.syntheticEvents` | 需手动开启 | `trusted == false`；finding 会列出 Android 信号。 |

`Detectors.defaults(maxSpeedup, baselineMs)` 按上表的契约顺序返回前六个检测器的新实例。常量见 `Detectors.HUMAN_BASELINE_MS` 和 `Detectors.PHYSIOLOGICAL_MAX_PER_SECOND`。
实现 `Detector` 接口或使用 `Detector(...)` 工厂即可编写自定义检测器：

```kotlin
val noPaste = Detector("noPaste", setOf(InputKind.CUSTOM)) { sample, _ ->
    if (sample.target == "paste") Finding("noPaste", "pasted", 0.9) else null
}
AntiSkydive.install(this) { extraDetectors = listOf(noPaste) }
```

`ctx.history(InputKind.CLICK)` 按从旧到新返回该类型的近期样本，包含当前样本。检测器在 analyzer 的锁内运行，自身无需同步，也不能回调 analyzer。有状态的检测器在 `reset()` 中清理状态；不要在多个 guard 之间共享这样的实例。

### Jetpack Compose

```kotlin
fun Modifier.skydiveGuard(guard: SkydiveGuard? = null, target: String? = null): Modifier
```

- 在 guard 已经观察的窗口中（`install` 之后的每个 Activity），modifier 不会重复喂入样本，只会在 `Initial` 阶段消费被拦截手势的指针变化，使下层的 `clickable` 等检测器不会触发。
- 在其他地方，例如 Compose 的 `Dialog`、`Popup` 窗口，或没有调用 `install` 的 App，它按与窗口接入层完全相同的方式映射指针输入（`touch`、`pointerdown`、`click`、`scroll`、`pointermove`），并把 `target` 写入样本。
- `guard` 默认为全局 guard；没有全局 guard 时 modifier 不做任何事。

## 实践示例

### 拦截 agent 速度的下单并上报

```kotlin
AntiSkydive.install(this) {
    source = "checkout"
    mode = SkydiveMode.REPORT
    reportUrl = "https://api.example.com/security/skydive"
    block = true
}
```

### 敏感操作前确认是人类

```kotlin
val checkoutGuard = SkydiveGuard(skydiveGuardOptions { mode = SkydiveMode.THROW; source = "checkout" })

suspend fun placeOrder() {
    checkoutGuard.record(InputKind.SUBMIT, target = "place-order") // 抛出 SkydiveDetectedException
    api.placeOrder()
}
```

### 用协程处理检测结果

```kotlin
class SecurityActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AntiSkydive.events.collect { error -> showChallenge(error.reason) }
            }
        }
    }
}
```

### 调整阈值

先调 `maxSpeedup`：它会同时移动所有速度阈值。

```kotlin
AntiSkydive.install(this) { maxSpeedup = 2.0 }   // 下单：持续超过 2 倍人类速度即标记
AntiSkydive.install(this) { maxSpeedup = 6.0 }   // 节奏游戏
```

需要更细的控制时，自己组装检测器列表：

```kotlin
AntiSkydive.install(this) {
    detectors = listOf(
        Detectors.rateWindow(maxEvents = mapOf(InputKind.TOUCH to 40, InputKind.CLICK to 40)),
        Detectors.minInterval(maxSpeedup = 4.0, consecutive = 6),
        Detectors.timingRegularity(maxCv = 0.04),
    )
    threshold = 0.9
}
```

### 捕获注入输入

```kotlin
AntiSkydive.install(this) { extraDetectors = listOf(Detectors.syntheticEvents()) }
```

通过 `Instrumentation`、`adb shell input`、`dispatchGesture` 或手工构造的 `MotionEvent` 注入的事件，即使是人类速度也会被标记。由 Espresso、UI Automator 或 Maestro 驱动的构建不要开启该检测器，因为它们也是这样注入事件的。

### 保护对话框或单个界面

```kotlin
val dialog = AlertDialog.Builder(this).setView(view).create()
dialog.show()
AntiSkydive.guard?.attach(dialog.window!!)
```

```kotlin
// Compose：覆盖 Dialog/Popup 窗口，并为样本加标签。
Button(onClick = ::pay, modifier = Modifier.skydiveGuard(target = "pay")) { Text("Pay") }
```

### 统计输入速度

```kotlin
emailField.addTextChangedListener(AntiSkydive.guard!!.textWatcher(target = "email"))
```

### 服务端或离线分析

`anti-skydive-core` 是普通的 JVM 库。在 Kotlin 或 Java 后端用 `SkydiveAnalyzer` 回放客户端采集的样本，结果与设备上完全一致。

### 运行示例 App

`packages/android/sample` 在 `Application` 中安装 guard，提供一个"像人一样点我"按钮，以及一个 **Simulate Skydive agent** 按钮：像 agent 一样在不同位置间跳动，以 15 ms 间隔向自身窗口注入 30 次点击（约 26 倍人类速度）。可以实时切换模式和拦截开关，观察 `onSkydive` 与 `events` 的输出。

```sh
cd packages/android
./gradlew :sample:installDebug
```

## 平台说明

- **拦截方式**：`install` 注册 `ActivityLifecycleCallbacks`，在 `onActivityCreated` 中包装每个 Activity 的 `Window.Callback`。包装器会委托所有回调方法，因此无论与 AppCompat 或其他库的包装器谁先谁后都能共存。已存在的 Activity 会在下一次 `onStart` 时接入。`uninstall` 会恢复原始回调；如果其他库在之后又包装了一层，guard 的包装器会变成直接放行。非 Activity 窗口（`Dialog`、`PopupWindow`）可以用 `attach(window)` 或 Compose modifier 覆盖。
- **拦截行为**：在按下时被拦截的手势，整个生命周期（包括移动和抬起）都会被吞掉。如果检测在手势中途触发（通常是抬起时，即 `click`），视图会收到 `ACTION_CANCEL`，因此不会产生点击，也不会有视图停留在按下状态。按键从按下到抬起整体拦截。
- **隐私**：从不记录键码、文本内容或屏幕内容。样本只包含时间戳、窗口坐标、指针类型和可选的目标标签。
- **性能**：在桌面 JVM 上，混合鼠标事件流每个样本约 7 µs，触摸事件流约 8 µs（见 `PerformanceTest`）。手指移动完全不记录，窗口包装器也不会为其分配内存。手机上预计是这个数字的几倍，每次点击仍远低于 1 毫秒。
- **线程**：`SkydiveAnalyzer`、`SkydiveGuardEngine`、`SkydiveGuard.feed`/`record` 和 `AntiSkydive` 都是线程安全的。窗口输入在 UI 线程处理，处理器在检测所在线程运行。分发在引擎锁之外进行，因此处理器可以回调 guard。
- **无障碍**：TalkBack、Switch Access、Voice Access 用户以人类速度操作，不会被默认检测器标记；除非你主动开启，他们的点击也不会被标记为不可信。
- **测试你的 App**：Espresso 和 UI Automator 通过 `Instrumentation` / `UiAutomation` 注入事件，通常 `deviceId` 为 0，所以看起来就是注入的；它们以机器速度运行，UI 测试中速度检测器也可能触发。在测试构建中调用 `AntiSkydive.uninstall()` 或 `guard.stop()`，或者在测试中容忍这些检测。
- **观察不到的输入**：软键盘输入通过 `InputConnection` 而不是 `dispatchKeyEvent`，重要字段请使用 `textWatcher`。在到达窗口之前就被消费的事件（例如系统手势）对任何 App 都不可见。
