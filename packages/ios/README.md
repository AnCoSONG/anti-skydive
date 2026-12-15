# AntiSkydive for iOS

Swift Package and CocoaPod (iOS 14+) implementing the anti-skydive [cross-platform contract](../../docs/guide/contract.md): detect superhuman, agent-speed operations and raise one global `SkydiveDetectedError`.

Full documentation: [docs/platforms/ios.md](../../docs/platforms/ios.md) ([中文](../../docs/zh/platforms/ios.md)).

```swift
import AntiSkydive

AntiSkydive.onSkydive { error in
    print(error.detector, error.reason, error.speedup ?? 0) // minInterval … 26.7
}

let appGuard = SkydiveGuard(GuardOptions(source: "app", block: true))
// Stricter for a sensitive flow: flag input sustained faster than 2x a typical human (default 3x).
let checkoutGuard = SkydiveGuard(GuardOptions(maxSpeedup: 2, source: "checkout", block: true))
```

## Layout

| Path | What |
| --- | --- |
| `Sources/AntiSkydiveCore` | Pure Swift (Foundation only): `SkydiveAnalyzer`, detectors, `SkydiveDetectedError`, `AntiSkydive.onSkydive`, dispatch, `AsyncStream` / Combine publisher. Builds on Linux. |
| `Sources/AntiSkydive` | `SkydiveGuard`; UIKit (`UIApplication.sendEvent`, `UIControl`, `UIViewController`, text, `SkydiveWindow`, gesture hooks) and SwiftUI (`.skydiveGuard()`, `.onSkydive`, `.skydiveScreen`) behind `#if canImport(UIKit) && os(iOS)`. Re-exports the core. |
| `Tests/` | XCTest: contract conformance vectors, Web detector suite port, guard semantics, concurrency. |
| `Examples/SkydiveSimulator` | `swift run --package-path Examples/SkydiveSimulator`: replays a human vs. a 26x agent session. |
| `Examples/AntiSkydiveDemo` | SwiftUI demo app (`xcodegen` project). |
| `AntiSkydive.podspec` | CocoaPods spec (paths relative to the repository root). |

## Develop

```sh
cd packages/ios
swift test                    # Linux or macOS: core + guard logic
swift run --package-path Examples/SkydiveSimulator
# UIKit / SwiftUI layer (macOS + Xcode):
xcodebuild test -scheme AntiSkydive-Package -destination 'platform=iOS Simulator,name=iPhone 16'
```
