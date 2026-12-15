# API 概览

完整 API 参考目前以英文维护：[Core](/api/) · [Detectors](/api/detectors) · [React](/api/react) · [Node](/api/node)。下面是最常用的部分。

## 五个核心 API

| API | 作用 |
| --- | --- |
| `createSkydiveGuard(options)` | 在 DOM 上以捕获阶段监听输入，检测到超人操作时按 `mode` 处理，可选 `block` 拦截 |
| `onSkydive(handler)` | 注册全局处理函数，返回取消订阅函数；所有守卫、所有 bundle 共享 |
| `SkydiveDetectedError` | 唯一的全局错误：`code: 'SKYDIVE_DETECTED'`、`detector`、`reason`、`score`、`speedup`、`findings`、`toJSON()` |
| `createAnalyzer(options)` | 纯引擎，不依赖 DOM，可用于 Worker / Node / 测试 |
| `rateWindow` / `minInterval` / `fittsLaw` / `timingRegularity` / `pointerTeleport` / `pointerPath` / `syntheticEvents` | 内置检测器，可调参数、可替换、可扩展 |

## 常用选项

| 选项 | 默认值 | 说明 |
| --- | --- | --- |
| `maxSpeedup` | `3` | 允许的持续速度相对普通人的最大倍数，所有默认速度阈值都由它推导 |
| `mode` | `'event'` | `'throw'` 抛出 / `'event'` 派发 window 事件 / `'report'` 上报 |
| `block` | `false` | 取消可疑事件，并在 `blockForMs`（2000）内持续拦截 |
| `cooldownMs` | `1000` | 两次分发之间的最小间隔 |
| `threshold` | `0.8` | finding 分数达到该值即触发 |
| `target` | `window` | 监听范围 |
| `reportUrl` | — | `report` 模式下通过 `sendBeacon` 上报 |

## React

```tsx
import { SkydiveProvider, useOnSkydive } from '@anti-skydive/react'

<SkydiveProvider mode="event" block>
  <App />
</SkydiveProvider>
```

## Node

```ts
import { skydiveMiddleware } from '@anti-skydive/node'
app.use('/api', skydiveMiddleware({ action: 'next' }))
```
