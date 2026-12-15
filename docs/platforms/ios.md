# iOS

`packages/ios` is a Swift Package and CocoaPod for **iOS 14+**. It implements the [cross-platform contract](/guide/contract), so it uses the same names, error JSON, modes, defaults and detector formulas as the Web and Android SDKs. One backend schema and one handling policy cover every client.

It ships two modules:

| Module | Contents |
| --- | --- |
| `AntiSkydiveCore` | Pure Swift (Foundation only): `SkydiveAnalyzer`, detectors, `SkydiveDetectedError`, `AntiSkydive.onSkydive`, mode dispatch, `AsyncStream` / Combine publisher. Runs in apps, extensions, on Linux servers and in unit tests. |
| `AntiSkydive` | `SkydiveGuard` plus the UIKit and SwiftUI bindings. Re-exports `AntiSkydiveCore`, so apps only `import AntiSkydive`. |

## Getting started

### Install

**Swift Package Manager.** In Xcode, use *File → Add Package Dependencies…* with the repository URL and pick the `AntiSkydive` product. In `Package.swift`:

```swift
.package(url: "https://github.com/AnCoSONG/anti-skydive.git", from: "0.1.0"),
// ...
.product(name: "AntiSkydive", package: "anti-skydive"),
```

The manifest lives in `packages/ios`. If your tooling needs a root manifest, depend on a local checkout with `.package(path: "../anti-skydive/packages/ios")`.

**CocoaPods**

```ruby
pod 'AntiSkydive', :podspec => 'https://raw.githubusercontent.com/AnCoSONG/anti-skydive/main/packages/ios/AntiSkydive.podspec'
```

### Register the global handler and start a guard

Do both once, at launch. The handler is where your R&D team decides what a detection means, such as logging it, challenging the user, throttling, or ending the session.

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

That's it. A guard starts on creation (`autoStart: true`) and observes the whole app. With `block: true`, the offending input and every following operation are swallowed for `blockForMs` (2 s).

Input counts as superhuman when it is sustained faster than `maxSpeedup` (default **3**) times a typical human. Make it stricter for a sensitive flow with `GuardOptions(maxSpeedup: 2, source: "checkout", block: true)`; see [Speed limit](#speed-limit-maxspeedup).

### What is observed

| Native input | Sample | Notes |
| --- | --- | --- |
| Finger / Apple Pencil touch-down | `touch` (`pointerType` `"touch"` / `"pen"`) | From `UIApplication.sendEvent(_:)`. Finger moves are never recorded. |
| Touch-up inside the touched view | `click` | |
| iPadOS trackpad / mouse button down, drag | `pointerdown`, `pointermove` (`"mouse"`) | Enables `pointerTeleport` and `pointerPath`. |
| Hardware keyboard key down | `keydown` | Which key was pressed is **never** recorded. |
| `UITextField` / `UITextView` text change | `input` | Text content is never recorded. |
| `UIViewController.viewDidAppear` | `navigation` | Containers and UIKit-internal controllers are skipped. Use `.skydiveScreen("Name")` for SwiftUI-only navigation. |
| `button.sendActions(for: .touchUpInside)` outside of touch handling | `click` with `trusted: false` | A programmatic tap. Only the opt-in `syntheticEvents` detector uses `trusted`. |
| Anything else | `record(_:)` | `submit`, `custom`, purchases, API calls… |

Restrict this with `GuardOptions(observe: [.touch, .click])`.

## API

### `AntiSkydive` (global registry)

```swift
@discardableResult
static func onSkydive(_ handler: @escaping (SkydiveDetectedError) throws -> Void) -> SkydiveCancellable
static func offSkydive(_ token: SkydiveCancellable)
static func clearSkydiveHandlers()
static func emit(_ error: SkydiveDetectedError)                    // deliver to every global handler
static func dispatch(_ error:, options: DispatchOptions, sender:) throws
static var detections: AsyncStream<SkydiveDetectedError>          // every detection
static var publisher: AnyPublisher<SkydiveDetectedError, Never>   // Combine
static var log: (String) -> Void                                   // default NSLog
```

Handlers are called for every detection from every guard, in every mode, in registration order, synchronously on the detecting thread (the main thread for UIKit input). A handler that throws is caught and logged and never stops the others. `SkydiveCancellable.cancel()` unregisters a handler. Discarding the token does **not** unregister it. `SkydiveCancellable` conforms to Combine's `Cancellable`.

### `SkydiveDetectedError`

`struct SkydiveDetectedError: Error, Codable, Sendable`

| Property | Type | |
| --- | --- | --- |
| `name` | `String` | `"SkydiveDetectedError"` |
| `code` | `String` | `"SKYDIVE_DETECTED"` (`SkydiveDetectedError.errorCode`) |
| `message` | `String` | `[anti-skydive] Superhuman click input detected by "minInterval": … (~26.7x human speed)` |
| `detector`, `reason`, `score` | `String`, `String`, `Double` | From the strongest finding |
| `speedup` | `Double?` | Max over findings, e.g. `26.7` |
| `kind` | `InputKind` | |
| `source` | `String?` | `GuardOptions.source` |
| `timestamp` | `Double` | Wall-clock epoch ms |
| `findings` | `[Finding]` | Sorted by `score`, descending |
| `sample` | `InputSample?` | The triggering sample (not encoded) |

`try error.jsonData()` produces the [contract JSON](/guide/contract#error-shape), the same payload as the Web `toJSON()`. `isSkydiveError(_:)` is a convenience type check.

### `SkydiveGuard`

```swift
let skydiveGuard = SkydiveGuard(GuardOptions(...))
skydiveGuard.start() / .stop() / .running
skydiveGuard.record(.submit, target: "pay")          // -> SkydiveDetectedError?
skydiveGuard.feed(InputSample(kind: .click, t: ms))  // -> SkydiveDetectedError?
try skydiveGuard.check(.submit)                      // throws when superhuman
skydiveGuard.blocking / .lastError / .analyzer / .reset()
```

`feed` and `record` return every detection. Dispatch to handlers is rate-limited by `cooldownMs`. Off UIKit (Linux, unit tests), a guard is inert but still accepts `record` and `feed`.

### `GuardOptions`

| Option | Default | Meaning |
| --- | --- | --- |
| `mode` | `.event` | `.event`, `.throw` or `.report`, see [Modes](#modes) |
| `maxSpeedup` | `3` | Max sustained multiple of typical human speed. Every default speed threshold derives from it, see [Speed limit](#speed-limit-maxspeedup) |
| `baselineMs` | `nil` | `KindTable<Double>` overriding the per-kind human baselines |
| `threshold` | `0.8` | A finding fires when `score >= threshold` |
| `historySize` / `historyMs` | `512` / `10000` | Retained samples |
| `cooldownMs` | `1000` | Min time between two dispatched detections |
| `block` / `blockForMs` | `false` / `2000` | Swallow the offending input and all following operations (not moves) |
| `source` | `nil` | Label copied to the error |
| `detectors` / `extraDetectors` | defaults / `[]` | Replace or extend the default detectors |
| `onDetect` | `nil` | Guard-local handler, called after global handlers |
| `report` / `reportURL` / `urlSession` | `nil` | `.report` mode sinks. `reportURL` receives a JSON `POST`. |
| `fatalHandler` | logs | Receives the error in `.throw` mode from UIKit events and `record` / `feed` |
| `observe` | all signals | `Set<ObservedSignal>` |
| `autoStart` | `true` | Start on creation |
| `now` | `systemUptime * 1000` | Monotonic ms clock (same clock as `UIEvent.timestamp`) |

### Modes

Global handlers always run first, then `onDetect`, then:

| Mode | iOS behaviour |
| --- | --- |
| `.event` (default) | `NotificationCenter.default` posts `.skydiveDetected` with `userInfo["error"]` |
| `.throw` | `try skydiveGuard.check(_:)` and `try analyzer.check(_:)` throw. Detections from UIKit events and from `record` / `feed` go to `fatalHandler` (default: log, no crash). |
| `.report` | `report` closure and/or JSON `POST` to `reportURL` (fire-and-forget) |

### Speed limit: `maxSpeedup` {#speed-limit-maxspeedup}

All speed thresholds derive from one option, `maxSpeedup` (default `3`): input is superhuman when it is sustained faster than `maxSpeedup ×` a typical human doing the same operation.

| Kind | Human baseline | Min interval at 3× | `rateWindow` limit per 2 s at 3× |
| --- | --- | --- | --- |
| `touch`, `click`, `pointerdown` | 400 ms | 133 ms | 30 (absolute 15/s, does not scale) |
| `keydown`, `input` | 180 ms | 60 ms | 34 |
| `submit` | 3000 ms | 1000 ms | 2 |
| `navigation` | 1500 ms | 500 ms | 4 |

Practised power users run about 1.5–2× the typical cadence, so 3× never flags them, while agents (marketed at 10–50×) are caught early. Lower it for high-value flows, raise it for games:

```swift
.skydiveGuard(GuardOptions(maxSpeedup: 2, source: "checkout", block: true))
SkydiveGuard(GuardOptions(maxSpeedup: 6))                   // a rhythm game
SkydiveGuard(GuardOptions(baselineMs: [.keydown: 250]))     // slower typists in your audience
```

`timingRegularity`, `pointerTeleport`, `pointerPath` and `syntheticEvents` are speed-independent and ignore `maxSpeedup`. A finding's `speedup` is always `baseline / observed interval` (Fitts' law time for `fittsLaw`).

How the pointer rules apply to touches on iOS:

- Hammering the same spot (taps closer than `sameSpotPx`, 24 pt) is human and exempt from `minInterval`. Only the absolute 15 taps/s ceiling of `rateWindow` applies. Agents hopping between targets faster than 133 ms per tap are caught by `minInterval` after 4 intervals.
- `fittsLaw` skips touch (fingers don't travel like a cursor). It applies to iPadOS trackpad and mouse clicks.
- `pointerTeleport` skips touch and pen. On iPadOS, its single-event jump rule applies to mouse `pointermove`.

### `SkydiveAnalyzer` (pure engine)

```swift
let analyzer = SkydiveAnalyzer(AnalyzerOptions(maxSpeedup: 3, threshold: 0.8, source: "server"))
analyzer.feed(sample)     // -> SkydiveDetectedError?
analyzer.inspect(sample)  // -> [Finding], including those below threshold
try analyzer.check(sample)
analyzer.reset()
```

It is thread-safe (one internal lock), allocation-light, and never touches UIKit.

### Detectors

All built-in detectors carry the contract defaults; all but `PointerTeleportDetector` are structs. Per-kind values use `KindTable`, a dictionary literal with an optional `fallback` (the Web `default` key).

| Detector | Options (defaults) |
| --- | --- |
| `RateWindowDetector` | `windowMs: 2000`, `maxSpeedup: 3`, `baselineMs`, `maxEvents` (explicit limits win; derived: 15/s for touch/click/pointerdown, `ceil(windowMs / (baseline / maxSpeedup))` otherwise) |
| `MinIntervalDetector` | `maxSpeedup: 3`, `baselineMs`, `minMs` (explicit limits win; derived: `baseline / maxSpeedup`), `consecutive: 4`, `sameSpotPx: 24` |
| `FittsLawDetector` | `maxSpeedup: 3`, `aMs: 100`, `bMs: 150`, `targetWidthPx: 48`, `minDistancePx: 48`, `violations: 2`, `window: 3` (clicks only, touch is skipped) |
| `TimingRegularityDetector` | `kinds: [.click, .pointerdown, .touch, .keydown]`, `samples: 8`, `maxGapMs: 2000`, `maxCv: 0.06`, `minEntropy: 0.5` |
| `PointerTeleportDetector` | `maxSpeedPxPerMs: 8`, `minDistancePx: 40`, `jumpPx: 200`, `jumps: 2`, `jumpWindowMs: 10000` (touch and pen are exempt; stateful, a `final class`) |
| `PointerPathDetector` | `samples: 10`, `maxDeviationPx: 0.75`, `maxVelocityCv: 0.05`, `minLengthPx: 80` |
| `SyntheticEventsDetector` | Opt-in. Flags `trusted == false`. |

`Detectors.defaults(maxSpeedup:baselineMs:)` returns the first six, in this order. `Detectors.humanBaselineMs`, `Detectors.physiologicalMaxPerSecond` and `Detectors.defaultMaxSpeedup` expose the constants. `limit(for:)` on `RateWindowDetector` and `MinIntervalDetector` returns the effective threshold for a kind.

Write your own by conforming to `Detector`:

```swift
struct NoPasteDetector: Detector {
    let name = "noPaste"
    let kinds: Set<InputKind>? = [.custom]
    func inspect(_ sample: InputSample, context: DetectionContext) -> Finding? {
        sample.target == "paste" ? Finding(detector: name, reason: "pasted", score: 0.9) : nil
    }
}
```

`context.history(.click, .touch)` returns recent samples of those kinds, oldest first, including the current one. Detectors run under the analyzer lock, so they need no synchronization of their own and must not call back into the analyzer.

### SwiftUI

| Modifier | |
| --- | --- |
| `.skydiveGuard(_ options: GuardOptions = .init())` | Owns a guard for this hierarchy: starts on appear, stops on disappear, and exposes it as `@Environment(\.skydiveGuard)`. |
| `.skydiveGuard(_ guard: SkydiveGuard)` | Same, with an existing guard. |
| `.onSkydive { error in }` | Every detection, on the main thread. |
| `.skydiveScreen("Checkout")` | Records `navigation` on appear (SwiftUI navigation without a new view controller). |

### UIKit extras

- **`SkydiveWindow`**: a `UIWindow` subclass that feeds only its own events to `window.skydiveGuard`, without application-wide interception. Create that guard with `autoStart: false`.
- **`gestureRecognizer.skydiveRecord(.submit, into: skydiveGuard)`**: records an operation each time a gesture recognizes, e.g. swipe-to-confirm.

## Recipes

### Block agent-speed checkout and report it

```swift
let checkoutGuard = SkydiveGuard(GuardOptions(
    source: "checkout",
    mode: .report,
    reportURL: URL(string: "https://api.example.com/security/skydive"),
    block: true
))
```

### Assert a human before a sensitive operation

```swift
func placeOrder() async throws {
    try checkoutGuard.check(.submit, target: "place-order")  // throws SkydiveDetectedError
    try await api.placeOrder()
}
```

### Handle detections with async/await

```swift
Task {
    for await error in AntiSkydive.detections {
        await SecurityCenter.shared.challenge(reason: error.reason)
    }
}
```

### Tune thresholds

Start with `maxSpeedup`; it moves every speed threshold together:

```swift
SkydiveGuard(GuardOptions(maxSpeedup: 2))   // stricter: payments, account changes
SkydiveGuard(GuardOptions(maxSpeedup: 6))   // looser: games, power-user tools
```

For finer control, pass detectors explicitly (then pass `maxSpeedup` to each of them):

```swift
SkydiveGuard(GuardOptions(
    detectors: [
        RateWindowDetector(maxEvents: [.touch: 50, .click: 50]),   // a rhythm game
        MinIntervalDetector(maxSpeedup: 5, consecutive: 6),
        TimingRegularityDetector(maxCv: 0.04),
    ],
    threshold: 0.9
))
```

### Catch programmatic taps

```swift
SkydiveGuard(GuardOptions(extraDetectors: [SyntheticEventsDetector()]))
```

`button.sendActions(for: .touchUpInside)` called outside touch handling is recorded as an untrusted `click`. VoiceOver and Switch Control activations are never marked untrusted. Don't enable this detector in builds driven by XCUITest.

### Guard only one window

```swift
let window = SkydiveWindow(windowScene: scene)
window.skydiveGuard = SkydiveGuard(GuardOptions(source: "payment", block: true, autoStart: false))
```

### Server-side or offline analysis

`AntiSkydiveCore` builds on Linux. Replay samples collected from clients through `SkydiveAnalyzer` with the same results as on device.

## Platform notes

- **Interception.** The first started guard swizzles `UIApplication.sendEvent(_:)`, `UIControl.sendAction(_:to:for:)` / `sendActions(for:)` and `UIViewController.viewDidAppear(_:)` once, and observes text-change notifications. Stopped guards receive nothing. The swizzles are cheap pass-throughs when no guard is running.
- **Blocking.** A touch blocked at touch-down is swallowed for its whole lifetime, including moves and touch-up, so UIKit never sees half a gesture. When the detection fires only at touch-up (`click`), the touch-down was already delivered. In that case, `UIControl` actions are suppressed while blocking, but SwiftUI `Button` and gesture-recognizer actions for that last touch may still fire. Hardware key presses are blocked from key-down to key-up.
- **Privacy.** No key characters, text content or screen content are ever recorded. Samples hold timestamps, coordinates and a target label (`accessibilityIdentifier` or the view's type name).
- **Performance.** A sample costs about 13 µs in a release build on a realistic stream, and at most about 40 µs with a full 512-sample trackpad history. Finger moves are not recorded at all.
- **Threading.** `SkydiveAnalyzer`, `SkydiveGuard` and `AntiSkydive` are thread-safe. UIKit input is handled on the main thread, and handlers run on the detecting thread.
- **Accessibility.** VoiceOver, Switch Control and Full Keyboard Access users act at human speed and aren't flagged by the default detectors.
