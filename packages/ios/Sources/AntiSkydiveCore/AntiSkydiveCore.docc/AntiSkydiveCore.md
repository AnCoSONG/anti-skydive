# ``AntiSkydiveCore``

The platform-independent anti-skydive engine: analyzer, detectors, the global error and the global handler registry.

## Overview

`AntiSkydiveCore` is pure Swift (Foundation only). It runs in apps, app extensions, on Linux servers and in unit tests, and implements the same algorithm, defaults and error JSON as the Web and Android SDKs (see the cross-platform contract in `docs/guide/contract.md`).

```swift
import AntiSkydiveCore

AntiSkydive.onSkydive { error in
    print(error.detector, error.reason, error.speedup ?? 0)
}

// Input sustained faster than 3x a typical human is superhuman (`maxSpeedup`, default 3).
let analyzer = SkydiveAnalyzer(AnalyzerOptions(maxSpeedup: 3))
for t in stride(from: 0.0, through: 40, by: 10) {
    if let error = analyzer.feed(InputSample(kind: .click, t: t)) {
        try AntiSkydive.dispatch(error, options: DispatchOptions(mode: .event))
    }
}
```

Apps normally import the `AntiSkydive` product instead, which re-exports this module and adds `SkydiveGuard` with UIKit and SwiftUI bindings.

## Topics

### Global error and handlers

- ``SkydiveDetectedError``
- ``AntiSkydive``
- ``SkydiveHandler``
- ``SkydiveCancellable``
- ``SkydiveMode``
- ``DispatchOptions``

### Engine

- ``SkydiveAnalyzer``
- ``AnalyzerOptions``
- ``InputSample``
- ``InputKind``
- ``KindTable``

### Detectors

- ``Detector``
- ``DetectionContext``
- ``Finding``
- ``Detectors``
- ``RateWindowDetector``
- ``MinIntervalDetector``
- ``FittsLawDetector``
- ``TimingRegularityDetector``
- ``PointerTeleportDetector``
- ``PointerPathDetector``
- ``SyntheticEventsDetector``
- ``SkydiveStats``
- ``JSONValue``
