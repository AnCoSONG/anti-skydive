# 快速开始（Web）

## 安装

::: code-group

```sh [pnpm]
pnpm add anti-skydive
```

```sh [npm]
npm i anti-skydive
```

```sh [yarn]
yarn add anti-skydive
```

:::

npm 上的 `anti-skydive` 会重新导出 [`@anti-skydive/core`](/zh/api/)；两个包名等价，`import` 可以用 `'anti-skydive'` 或 `'@anti-skydive/core'`。

使用 React？再安装 [`@anti-skydive/react`](/api/react)。服务端请看 [`@anti-skydive/node`](/api/node)。移动端：[iOS](/zh/platforms/ios) · [Android](/zh/platforms/android)。

## 1. 安装守卫

在应用入口尽早创建一个守卫。它在 `window` 上以 **捕获阶段** 监听，因此会在你的业务代码之前看到每一次点击、按键、指针移动、输入、表单提交和 history 导航。

```ts
import { createSkydiveGuard } from '@anti-skydive/core'

const guard = createSkydiveGuard({
  mode: 'event',   // 'throw' | 'event' | 'report'
  block: true,     // 取消可疑输入（并在随后 2 秒内持续拦截）
  source: 'web-app',
})
```

在服务端（SSR）调用 `createSkydiveGuard` 会得到一个惰性守卫，不会触碰任何全局对象。

## 2. 集中处理检测结果

```ts
import { onSkydive } from '@anti-skydive/core'

const off = onSkydive((err) => {
  console.warn(err.message)
  // err.detector  -> 'minInterval'
  // err.reason    -> '3 consecutive click intervals below 60ms (median 15.0ms)'
  // err.speedup   -> 26.7（约为人类速度的倍数）
  // err.findings  -> 所有命中的检测器
  fetch('/api/security/skydive', { method: 'POST', body: JSON.stringify(err) })
})
```

`onSkydive` 是 **全局** 注册表（存放在 `globalThis` 上），因此其他 bundle、微前端或第三方库创建的守卫产生的检测结果也会送到这里。

## 3. 选择模式

| mode | 全局处理函数执行之后 |
| --- | --- |
| `event`（默认） | `window.dispatchEvent(new CustomEvent('skydive', { detail: err }))` |
| `throw` | 抛出错误 —— 从 `guard.record()`/`feed()` 抛给你的代码，或从 DOM 监听器抛到 `window.onerror` / 错误监控 |
| `report` | 调用 `report(err)`，和/或通过 `sendBeacon` 把 JSON 发送到 `reportUrl` |

## 4. 记录自定义操作

```ts
guard.record('custom', { target: 'add-to-cart' })
guard.record('navigation')
```

## 5. 调整阈值

最主要的设置是 `maxSpeedup`：允许用户比普通人快多少倍，超过就算超人速度。默认值为 `3`，所有速度阈值都由它推导。

```ts
createSkydiveGuard({ maxSpeedup: 2 }) // 更严格
```

需要精细控制时，显式传入检测器：

```ts
import { createSkydiveGuard, rateWindow, minInterval, timingRegularity, pointerTeleport } from '@anti-skydive/core'

createSkydiveGuard({
  threshold: 0.8,
  cooldownMs: 1000,
  detectors: [
    rateWindow({ maxSpeedup: 2, maxEvents: { submit: 1 } }),
    minInterval({ maxSpeedup: 2, minMs: { click: 150 } }),
    timingRegularity({ maxCv: 0.05 }),
    pointerTeleport(),
  ],
})
```

继续阅读：[核心概念](./concepts) · [API 参考](/zh/api/) · [研发侧处理方案](/zh/recipes/)
