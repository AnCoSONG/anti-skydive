# Android

::: info Work in progress
The Kotlin library (`packages/android`) is being written against the [cross-platform contract](/guide/contract). This page will contain Gradle setup and `Window.Callback` integration.
:::

```kotlin
AntiSkydive.onSkydive { error ->
    Log.w("skydive", "${error.detector}: ${error.reason}")
}
```
