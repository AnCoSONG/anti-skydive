# iOS

::: info 开发中
Swift Package（`packages/ios`）正在按照[跨平台契约](/guide/contract)实现。本页将包含安装方式以及 UIKit / SwiftUI 接入说明。
:::

```swift
import AntiSkydive

AntiSkydive.onSkydive { error in
    print(error.detector, error.reason, error.speedup ?? 0)
}
```
