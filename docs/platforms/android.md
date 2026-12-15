# Android

`packages/android` is a Kotlin library for **Android 5.0+ (minSdk 21)**. It implements the [cross-platform contract](/guide/contract), so it uses the same names, error JSON, modes, defaults and detector formulas as the Web and iOS SDKs. One backend schema and one handling policy cover every client.

It ships three artifacts:

| Artifact | Contents |
| --- | --- |
| `dev.antiskydive:anti-skydive-core` | Pure Kotlin/JVM (only `kotlinx-coroutines-core`): `SkydiveAnalyzer`, detectors, `SkydiveDetectedException`, `AntiSkydive.onSkydive`, mode dispatch, the `AntiSkydive.events` `Flow`. Runs in apps, on servers and in plain JUnit tests. |
| `dev.antiskydive:anti-skydive-android` | `SkydiveGuard`: `Window.Callback` interception installed through `ActivityLifecycleCallbacks`, injected-input signals, accessibility-service clicks, `AntiSkydive.install(...)`. Exposes the core as an `api` dependency. |
| `dev.antiskydive:anti-skydive-compose` | `Modifier.skydiveGuard()` for Jetpack Compose. |

## Getting started

### Install

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("dev.antiskydive:anti-skydive-android:0.1.0")
    implementation("dev.antiskydive:anti-skydive-compose:0.1.0") // optional, Jetpack Compose
}
```

::: tip Building from source
Until the artifacts are on Maven Central, publish them to your local Maven repository with `cd packages/android && ./gradlew publishToMavenLocal` and add `mavenLocal()` to your repositories. Alternatively, use a composite build:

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

### Install the guard and register the global handler

Do both once, in `Application.onCreate`. The handler is where your R&D team decides what a detection means, such as logging it, challenging the user, throttling, or ending the session.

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

Register the `Application` class in your manifest (`android:name=".ShopApp"`). That's it: every activity's window is observed from its `onCreate`. With `block = true`, the offending input and every following operation are swallowed for `blockForMs` (2 s).

### Set the speed limit: `maxSpeedup`

One option decides how fast is too fast. Input counts as superhuman when it is **sustained** faster than `maxSpeedup ×` a typical human doing the same operation. The default is **3**.

::: code-group

```kotlin [Kotlin]
AntiSkydive.install(this) {
    maxSpeedup = 2.0                                  // stricter, e.g. for a payment flow
    baselineMs = mapOf(InputKind.TOUCH to 600.0)      // optional: your users tap slower than typical
}
```

```java [Java]
SkydiveGuardOptions options = new SkydiveGuardOptions();
options.setMaxSpeedup(2.0);
SkydiveGuard.installGlobal(this, options);
```

:::

Every speed threshold of the default detectors is `baseline / maxSpeedup`, using the per-kind human baselines in `Detectors.HUMAN_BASELINE_MS`:

| Kind | Human baseline | Limit at 3× (default) | Limit at 2× |
| --- | --- | --- | --- |
| `touch` / `click` / `pointerdown` | 400 ms | 133 ms | 200 ms |
| `keydown` / `input` | 180 ms | 60 ms | 90 ms |
| `submit` | 3000 ms | 1000 ms | 1500 ms |
| `navigation` | 1500 ms | 500 ms | 750 ms |

- **Why 3.** Practised power users run at about 1.5–2× the typical cadence, so 3× never flags them. Agents are marketed at 10–50×, and even a "humanised" agent slowed down to 3–5× is caught. Lower it for high-value flows, and raise it for games.
- **Same-spot spam is separate.** Hammering one button is human, so `minInterval` exempts taps within 24 px of each other. `rateWindow` still caps pointer input at an absolute **15 taps per second** (30 per 2 s), which does not scale with `maxSpeedup`.
- **Not everything is speed.** `timingRegularity`, `pointerTeleport`, `pointerPath` and `syntheticEvents` ignore `maxSpeedup`.
- `speedup` on every error is `baseline / observed interval`, so `maxSpeedup = 3` means "fire when `speedup` is sustained above 3".
- `maxSpeedup` and `baselineMs` build the default detectors. When you pass `detectors`, give `maxSpeedup` to each factory instead.

### What is observed

| Native input | Sample | Notes |
| --- | --- | --- |
| Finger touch-down (`ACTION_DOWN` / `ACTION_POINTER_DOWN`) | `touch` (`pointerType` `"touch"`) | From `Window.Callback.dispatchTouchEvent`. Finger moves are never recorded. |
| Touch-up within the touch slop | `click` | |
| Touch-up after a drag | `scroll` | |
| Mouse / stylus button down | `pointerdown` (`"mouse"` / `"pen"`) | Enables `pointerTeleport` (mouse only). |
| Mouse / stylus move and hover | `pointermove` | From `dispatchTouchEvent` and `dispatchGenericMotionEvent`. Enables `pointerPath`. |
| Mouse wheel (`ACTION_SCROLL`) | `scroll` | |
| Key down, first event only (no auto-repeat) | `keydown` | From `dispatchKeyEvent`. Which key was pressed is **never** recorded. |
| `Activity.onResume` | `navigation` | `target` is the activity's simple class name. Use `record(InputKind.NAVIGATION)` for fragment or Compose navigation. |
| Click performed by an accessibility service with no physical input in the previous 500 ms | `click` with signal `accessibility-action` | Seen through an `AccessibilityDelegate` on the decor view, only while accessibility is enabled. |
| `EditText` changes | `input` | Opt-in per field: `editText.addTextChangedListener(guard.textWatcher("email"))`. Text content is never recorded. |
| Anything else | `record(...)` | `submit`, `custom`, purchases, API calls… |

Motion samples use `MotionEvent.getEventTime()`; everything else uses `SystemClock.uptimeMillis()`, the same clock.

Restrict this with `observe = setOf(ObservedSignal.TOUCH, ObservedSignal.CLICK)`.

### Injected-input signals

Each motion and key sample is checked for the injection traces Android exposes. A sample with any signal in `untrustedSignals` gets `trusted = false`, and its `signals` property lists what was found. Only the opt-in `syntheticEvents` detector uses `trusted`, and its finding reports `details.signals`.

| Signal | Raised when | Typical source |
| --- | --- | --- |
| `virtual-device` | Motion event with `deviceId <= 0`, or the `InputDevice` is virtual | `Instrumentation`, `adb shell input`, `injectInputEvent`, `View.dispatchTouchEvent` from code |
| `unregistered-device` | No registered `InputDevice` owns the `deviceId` | Forged events |
| `unknown-tool` | `TOOL_TYPE_UNKNOWN` | `MotionEvent.obtain(...)` without pointer properties |
| `unknown-source` | `SOURCE_UNKNOWN`, or a pointer event whose source is not of the pointer class | Hand-built events |
| `generated-gesture` | Framework flag `FLAG_IS_GENERATED_GESTURE` | `AccessibilityService.dispatchGesture` |
| `virtual-key` | Key from the virtual keyboard device without `FLAG_SOFT_KEYBOARD` | `Instrumentation.sendKeyDownUpSync`, `adb shell input keyevent` |
| `accessibility-action` | Click with no physical input before it | `AccessibilityNodeInfo.performAction(ACTION_CLICK)`, including agents driving the UI tree |
| `obscured` | `FLAG_WINDOW_IS_(PARTIALLY_)OBSCURED` | An overlay above your window. Evidence only, never untrusted by default |

`accessibility-action` makes a sample untrusted only when `accessibilityActionsUntrusted = true` (default `false`), so TalkBack and Switch Access users are never flagged by `syntheticEvents`. The speed detectors apply to every sample the same way, so an agent driving the accessibility tree at 26x is still caught.

## API

### `AntiSkydive` (global registry)

```kotlin
object AntiSkydive {
    fun onSkydive(handler: SkydiveHandler): Unsubscribe        // call unsubscribe(), or invoke it: off()
    fun offSkydive(handler: SkydiveHandler)
    fun clearSkydiveHandlers()
    fun emitSkydive(error: SkydiveDetectedException)          // deliver to every global handler
    val events: SharedFlow<SkydiveDetectedException>          // EVENT-mode detections
    var logger: SkydiveLogger                                 // android.util.Log after install()
}

// dev.antiskydive.android (extensions; Java: SkydiveGuard.installGlobal / uninstallGlobal / getCurrent)
fun AntiSkydive.install(application: Application, options: SkydiveGuardOptions = SkydiveGuardOptions()): SkydiveGuard
fun AntiSkydive.install(application: Application, configure: SkydiveGuardOptions.() -> Unit): SkydiveGuard
fun AntiSkydive.uninstall()
val AntiSkydive.guard: SkydiveGuard?
```

Handlers are called for every dispatched detection from every guard, in every mode, in registration order, synchronously on the detecting thread (the main thread for UI input). A handler that throws is caught and logged and never stops the others. Registering the same handler instance twice has no effect.

`events` is a hot `SharedFlow` with no replay and a 64-item buffer that drops the oldest items for slow collectors. Collect it with `lifecycleScope` / `repeatOnLifecycle` like any other flow.

### `SkydiveDetectedException`

`class SkydiveDetectedException : RuntimeException`, with `typealias SkydiveDetectedError = SkydiveDetectedException`.

| Property | Type | |
| --- | --- | --- |
| `name` | `String` | `"SkydiveDetectedError"` |
| `code` | `String` | `"SKYDIVE_DETECTED"` (`SKYDIVE_ERROR_CODE`) |
| `message` | `String` | `[anti-skydive] Superhuman click input detected by "minInterval": … (~26.7x human speed)` |
| `detector`, `reason`, `score` | `String`, `String`, `Double` | From the strongest finding |
| `speedup` | `Double?` | Max over findings, e.g. `26.7` |
| `kind` | `InputKind` | `kind.wire` is the contract string, e.g. `"click"` |
| `source` | `String?` | `SkydiveGuardOptions.source` |
| `timestamp` | `Long` | Wall-clock epoch ms |
| `findings` | `List<Finding>` | Sorted by `score`, descending |
| `sample` | `InputSample` | The triggering sample (not serialized) |

`toMap()` returns the [contract JSON](/guide/contract#error-shape) as an ordered map, and `toJson()` serializes it without extra dependencies. This is the same payload as the Web `toJSON()`. `isSkydiveError(value)` also finds the exception in `cause` chains.

### `SkydiveGuard`

```kotlin
val guard = SkydiveGuard(SkydiveGuardOptions())
guard.install(application) / guard.uninstall()      // all activities
guard.attach(activity) / guard.attach(window)        // a single window, e.g. a Dialog
guard.detach(window)
guard.start() / guard.stop() / guard.running         // stop() = pass-through
guard.record(InputKind.SUBMIT, target = "pay")       // -> SkydiveDetectedException? (throws in THROW mode)
guard.feed(InputSample(InputKind.CLICK, t = ms))     // -> SkydiveDetectedException? (throws in THROW mode)
guard.feedObserved(sample)                           // for custom bindings: -> Boolean (block?), never throws
guard.textWatcher(target = "email")                  // TextWatcher recording `input`
guard.blocking / guard.lastError / guard.analyzer / guard.engine / guard.reset()
guard.isAttached(view)
```

`feed` and `record` return every detection. Dispatch to handlers is rate-limited by `cooldownMs`. `SkydiveGuardEngine` (in the core artifact) is the platform-independent half, with the exact semantics of the Web guard's `feed()`.

### `SkydiveGuardOptions`

A mutable options class, used with the `install { }` DSL, `skydiveGuardOptions { }`, or Java setters. A guard snapshots the values when it is created.

| Option | Default | Meaning |
| --- | --- | --- |
| `mode` | `SkydiveMode.EVENT` | `EVENT`, `THROW` or `REPORT`, see [Modes](#modes) |
| `maxSpeedup` | `3.0` | Max sustained multiple of typical human speed. See [`maxSpeedup`](#set-the-speed-limit-maxspeedup) |
| `baselineMs` | `emptyMap()` | Per-kind human baselines (ms) overriding `Detectors.HUMAN_BASELINE_MS` |
| `threshold` | `0.8` | A finding fires when `score >= threshold` |
| `historySize` / `historyMs` | `512` / `10000` | Retained samples |
| `cooldownMs` | `1000` | Min time between two dispatched detections |
| `block` / `blockForMs` | `false` / `2000` | Swallow the offending input and all following operations (not moves) |
| `source` | `null` | Label copied to the error |
| `detectors` / `extraDetectors` | defaults / `emptyList()` | Replace or extend the default detectors |
| `onDetect` | `null` | Guard-local handler, called after global handlers |
| `report` / `reportUrl` / `reportSender` | `null` / `null` / HTTP | `REPORT` mode sinks. `reportUrl` receives a JSON `POST` on a background thread (needs the `INTERNET` permission). |
| `fatalHandler` | logs | Receives `THROW`-mode exceptions from input the guard observes itself (windows, Compose), where nobody could catch them |
| `observe` | all signals | `Set<ObservedSignal>` |
| `untrustedSignals` | all except `obscured` | Signals that make a sample `trusted = false` |
| `accessibilityActionsUntrusted` | `false` | Also mark accessibility-service clicks untrusted |
| `clock` | `SystemClock.uptimeMillis()` | Monotonic ms clock, for tests |

### Modes

Global handlers always run first, then `onDetect`, then:

| Mode | Android behaviour |
| --- | --- |
| `EVENT` (default) | Emitted on `AntiSkydive.events` (`SharedFlow<SkydiveDetectedException>`) |
| `THROW` | `feed()` / `record()` throw `SkydiveDetectedException` to their caller. For window and Compose input, the exception goes to `fatalHandler` (default: log, no crash). Set `fatalHandler = { throw it }` to crash into your crash reporter. |
| `REPORT` | `report` lambda and/or JSON `POST` to `reportUrl` (fire-and-forget, 5 s timeouts) |

### `SkydiveAnalyzer` (pure engine)

```kotlin
val analyzer = SkydiveAnalyzer(AnalyzerOptions(maxSpeedup = 3.0, threshold = 0.8, source = "server"))
analyzer.maxSpeedup       // 3.0
analyzer.feed(sample)     // -> SkydiveDetectedException? (returned, never thrown)
analyzer.inspect(sample)  // -> List<Finding>, including those below threshold
analyzer.reset()
```

It is thread-safe (one internal lock) and never touches Android APIs.

### Detectors

`Detectors` holds the built-in factories with the contract defaults. Speed detectors take `maxSpeedup` (default `Detectors.DEFAULT_MAX_SPEEDUP = 3.0`) and `baselineMs`, merged over `Detectors.HUMAN_BASELINE_MS`. Explicit per-kind limits (`maxEvents`, `minMs`) win over derived ones, and `defaultMaxEvents` / `defaultMinMs` apply to every kind without an entry (the Web `default` key).

| Detector | Options (defaults) | Fires when |
| --- | --- | --- |
| `Detectors.rateWindow` | `windowMs = 2000`, `maxSpeedup = 3.0`, `baselineMs`, `maxEvents`, `defaultMaxEvents = null` | More operations in the window than the limit: 30 for taps, clicks and presses (15/s, absolute); `ceil(windowMs / (baseline / maxSpeedup))` for keys (34), input (34), submit (2) and navigation (4) at 3×. Moves, scrolls and custom kinds are unlimited. |
| `Detectors.minInterval` | `maxSpeedup = 3.0`, `baselineMs`, `minMs`, `consecutive = 4`, `sameSpotPx = 24`, `defaultMinMs = null` | The last 4 intervals of a kind are all below `baseline / maxSpeedup`. Taps, clicks and presses less than 24 px apart are exempt. |
| `Detectors.fittsLaw` | `maxSpeedup = 3.0`, `aMs = 100`, `bMs = 150`, `targetWidthPx = 48`, `minDistancePx = 48`, `violations = 2`, `window = 3` | Mouse or stylus clicks jump between far-apart targets faster than Fitts' law allows at `maxSpeedup ×` human (2 of the last 3 moves, including the latest). Touch is skipped. |
| `Detectors.timingRegularity` | `kinds = {click, pointerdown, touch, keydown}`, `samples = 8`, `maxGapMs = 2000`, `maxCv = 0.06`, `minEntropy = 0.5` | Metronome-regular intervals at any speed. |
| `Detectors.pointerTeleport` | `maxSpeedPxPerMs = 8`, `minDistancePx = 40`, `jumpPx = 200`, `jumps = 2`, `jumpWindowMs = 10000` | A mouse press lands far away faster than a hand moves, or the mouse jumps 200 px or more in a single event twice within 10 s (stateful; a single jump, like the cursor re-entering, never fires). Touch and pen are exempt. |
| `Detectors.pointerPath` | `samples = 10`, `maxDeviationPx = 0.75`, `maxVelocityCv = 0.05`, `minLengthPx = 80` | A perfectly straight, constant-speed mouse path. |
| `Detectors.syntheticEvents` | Opt-in | `trusted == false`; the finding lists the Android signals. |

`Detectors.defaults(maxSpeedup, baselineMs)` returns fresh instances of the first six, in the contract order above. `Detectors.HUMAN_BASELINE_MS` and `Detectors.PHYSIOLOGICAL_MAX_PER_SECOND` hold the constants.

Write your own by implementing `Detector`, or with the `Detector(...)` factory:

```kotlin
val noPaste = Detector("noPaste", setOf(InputKind.CUSTOM)) { sample, _ ->
    if (sample.target == "paste") Finding("noPaste", "pasted", 0.9) else null
}
AntiSkydive.install(this) { extraDetectors = listOf(noPaste) }
```

`ctx.history(InputKind.CLICK)` returns recent samples of that kind, oldest first, including the current one. Detectors run under the analyzer lock, so they need no synchronization of their own and must not call back into the analyzer. A detector that keeps state clears it in `reset()`; don't share such an instance between guards.

### Jetpack Compose

```kotlin
fun Modifier.skydiveGuard(guard: SkydiveGuard? = null, target: String? = null): Modifier
```

- In windows the guard already observes (every activity after `install`), the modifier doesn't feed samples twice. It only consumes the pointer changes of a blocked gesture in the `Initial` pass, so `clickable` and other detectors below never fire.
- Elsewhere, such as Compose `Dialog` and `Popup` windows or apps that don't call `install`, it maps pointer input exactly like the window binding (`touch`, `pointerdown`, `click`, `scroll`, `pointermove`) and labels samples with `target`.
- `guard` defaults to the global guard. Without one, the modifier does nothing.

## Recipes

### Block agent-speed checkout and report it

```kotlin
AntiSkydive.install(this) {
    source = "checkout"
    mode = SkydiveMode.REPORT
    reportUrl = "https://api.example.com/security/skydive"
    block = true
}
```

### Assert a human before a sensitive operation

```kotlin
val checkoutGuard = SkydiveGuard(skydiveGuardOptions { mode = SkydiveMode.THROW; source = "checkout" })

suspend fun placeOrder() {
    checkoutGuard.record(InputKind.SUBMIT, target = "place-order") // throws SkydiveDetectedException
    api.placeOrder()
}
```

### Handle detections with coroutines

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

### Tune thresholds

Start with `maxSpeedup`: it moves every speed threshold together.

```kotlin
AntiSkydive.install(this) { maxSpeedup = 2.0 }   // checkout: flag anything sustained above 2x human
AntiSkydive.install(this) { maxSpeedup = 6.0 }   // a rhythm game
```

For finer control, build the detector list yourself:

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

### Catch injected input

```kotlin
AntiSkydive.install(this) { extraDetectors = listOf(Detectors.syntheticEvents()) }
```

Events injected with `Instrumentation`, `adb shell input`, `dispatchGesture` or hand-built `MotionEvent`s are flagged even at human speed. Don't enable this detector in builds driven by Espresso, UI Automator or Maestro, because they inject events the same way.

### Guard a dialog or a single screen

```kotlin
val dialog = AlertDialog.Builder(this).setView(view).create()
dialog.show()
AntiSkydive.guard?.attach(dialog.window!!)
```

```kotlin
// Compose: covers Dialog/Popup windows and labels samples.
Button(onClick = ::pay, modifier = Modifier.skydiveGuard(target = "pay")) { Text("Pay") }
```

### Count typing speed

```kotlin
emailField.addTextChangedListener(AntiSkydive.guard!!.textWatcher(target = "email"))
```

### Server-side or offline analysis

`anti-skydive-core` is a plain JVM library. Replay samples collected from clients through `SkydiveAnalyzer` on a Kotlin or Java backend with the same results as on device.

### Try the sample

`packages/android/sample` installs the guard in its `Application`, shows a "tap me" button, and has a **Simulate Skydive agent** button that injects 30 taps at 15 ms spacing (about 26x human speed), hopping between spots like an agent, into its own window. Switch modes and blocking live and watch `onSkydive` and `events` output.

```sh
cd packages/android
./gradlew :sample:installDebug
```

## Platform notes

- **Interception.** `install` registers `ActivityLifecycleCallbacks` and wraps each activity's `Window.Callback` in `onActivityCreated`. The wrapper delegates every callback method, so it composes with AppCompat's and other libraries' wrappers in either order. Activities that already exist are attached at their next `onStart`. `uninstall` restores the original callbacks. If another library wrapped the callback afterwards, the guard's wrapper becomes a pass-through instead. Windows that aren't activities (`Dialog`, `PopupWindow`) are covered with `attach(window)` or the Compose modifier.
- **Blocking.** A gesture blocked at touch-down is swallowed for its whole lifetime, including moves and touch-up. When the detection fires mid-gesture (usually at touch-up, which is the `click`), the views receive `ACTION_CANCEL`, so no click happens and no view is left pressed. Key presses are blocked from key-down to key-up.
- **Privacy.** No key codes, text content or screen content are ever recorded. Samples hold timestamps, window coordinates, pointer type and an optional target label.
- **Performance.** On a desktop JVM a sample costs about 7 µs for a mixed mouse stream and 8 µs for a touch stream (see `PerformanceTest`). Finger moves are not recorded at all, and the window wrapper does no allocation for them. Expect a small multiple of that on a phone, which is still well below a millisecond per tap.
- **Threading.** `SkydiveAnalyzer`, `SkydiveGuardEngine`, `SkydiveGuard.feed`/`record` and `AntiSkydive` are thread-safe. Window input is handled on the UI thread, and handlers run on the detecting thread. Dispatch happens outside the engine lock, so handlers may call back into the guard.
- **Accessibility.** TalkBack, Switch Access and Voice Access users act at human speed and aren't flagged by the default detectors. Their clicks are never marked untrusted unless you opt in.
- **Testing your app.** Espresso and UI Automator inject events through `Instrumentation` / `UiAutomation`, typically with `deviceId 0`, so they look injected. They run at machine speed, so the speed detectors may fire in UI tests too. Call `AntiSkydive.uninstall()` or `guard.stop()` in test builds, or tolerate detections there.
- **Not observed.** Soft-keyboard typing goes through `InputConnection`, not `dispatchKeyEvent`. Use `textWatcher` for fields that matter. Events consumed before reaching the window, such as system gestures, are invisible to any app.
