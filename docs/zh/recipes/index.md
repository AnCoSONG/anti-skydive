# 研发侧处理方案

检测只是第一步，产品决策由你来定。下面每个方案都接入同一个 `onSkydive` 处理函数，所以策略集中在一个文件里。

## 集中策略模块

```ts
// src/security/skydive-policy.ts
import { createSkydiveGuard, onSkydive } from '@anti-skydive/core'

export function installSkydivePolicy() {
  createSkydiveGuard({ mode: 'event', block: true, source: 'web' })

  onSkydive((err) => {
    report(err)
    if (err.kind === 'submit' || (err.speedup ?? 0) > 10) challenge(err)
    else throttle(err)
  })
}
```

## 拦截

`block: true` 会取消可疑事件，并在 `blockForMs` 内拦截后续点击 / 按键 / 提交，无需额外代码。

## 限流（把智能体降到人类速度）

```ts
let penaltyUntil = 0
onSkydive(() => (penaltyUntil = Date.now() + 5000))

export async function guardedAction<T>(fn: () => Promise<T>) {
  const wait = penaltyUntil - Date.now()
  if (wait > 0) await new Promise((r) => setTimeout(r, wait))
  return fn()
}
```

## 记录 / 监控

```ts
onSkydive((err) => {
  Sentry.captureException(err, { level: 'warning', tags: { detector: err.detector } })
})
```

`SkydiveDetectedError` 拥有稳定的 `name` 和 `code`，便于在任意错误监控平台中分组和告警。

## 人机验证

```ts
onSkydive(async (err) => {
  if (err.kind !== 'submit' && err.kind !== 'click') return
  const ok = await openChallengeModal() // 验证码 / Passkey / “你是人类吗？”
  if (!ok) location.assign('/blocked')
})
```

## 上报后端

```ts
createSkydiveGuard({ mode: 'report', reportUrl: '/api/security/skydive' })
```

服务端请用 [`@anti-skydive/node`](/api/node) 独立校验 —— 永远不要只信任客户端。

## 接入全局错误监控

```ts
createSkydiveGuard({ mode: 'throw' }) // 未捕获 → window.onerror → 你的监控系统
```

## 白名单（合法自动化）

```ts
const allowed = navigator.webdriver && import.meta.env.MODE === 'test'
if (!allowed) createSkydiveGuard({ mode: 'event' })
```

## 只保护敏感区域

```ts
createSkydiveGuard({ target: document.querySelector('#checkout')!, block: true })
```
