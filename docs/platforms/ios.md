# iOS

::: info Work in progress
The Swift Package (`packages/ios`) is being written against the [cross-platform contract](/guide/contract). This page will contain installation, UIKit and SwiftUI setup.
:::

```swift
import AntiSkydive

AntiSkydive.onSkydive { error in
    print(error.detector, error.reason, error.speedup ?? 0)
}
```
