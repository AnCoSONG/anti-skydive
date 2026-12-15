# Android

::: info 开发中
Kotlin 库（`packages/android`）正在按照[跨平台契约](/guide/contract)实现。本页将包含 Gradle 配置与 `Window.Callback` 接入说明。
:::

```kotlin
AntiSkydive.onSkydive { error ->
    Log.w("skydive", "${error.detector}: ${error.reason}")
}
```
