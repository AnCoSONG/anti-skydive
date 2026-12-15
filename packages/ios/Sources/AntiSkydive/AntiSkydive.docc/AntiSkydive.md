# ``AntiSkydive``

Detect superhuman, agent-speed operations in iOS apps and raise one global `SkydiveDetectedError`.

## Overview

Computer-use agents such as Skydive tap, type and navigate at roughly 26x human speed. `AntiSkydive` watches the physics of input (rate, interval, timing regularity, pointer trajectory) and turns "no human can do this" into a single error that your team handles centrally.

```swift
import AntiSkydive

@main
struct MyApp: App {
    init() {
        AntiSkydive.onSkydive { error in
            Telemetry.send(try error.jsonData())
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView().skydiveGuard(GuardOptions(source: "app", block: true))
        }
    }
}
```

A ``SkydiveGuard`` intercepts `UIApplication.sendEvent(_:)` (finger and Pencil touches, iPadOS trackpad, hardware keys), programmatic `UIControl` taps, view-controller appearances and text changes. Key characters and text content are never recorded.

This module re-exports `AntiSkydiveCore` (analyzer, detectors, `SkydiveDetectedError`, `AntiSkydive.onSkydive`).

## Topics

### Guard

- ``SkydiveGuard``
- ``GuardOptions``
- ``ObservedSignal``

### UIKit

- ``SkydiveWindow``
