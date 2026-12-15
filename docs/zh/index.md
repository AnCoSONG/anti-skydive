---
layout: home

hero:
  name: anti-skydive
  text: 识别以 26 倍人类速度操作 UI 的智能体
  tagline: 检测来自 computer-use 智能体的超人速度点击、按键、光标瞬移与导航爆发，并抛出统一、类型完备的全局错误 SkydiveDetectedError，交由研发团队集中处理。
  image:
    src: /logo.svg
    alt: anti-skydive
  actions:
    - theme: brand
      text: 快速开始
      link: /zh/guide/getting-started
    - theme: alt
      text: 在线演示
      link: /zh/guide/demo
    - theme: alt
      text: 跨平台契约
      link: /guide/contract

features:
  - icon: ⚡
    title: 超人速度检测
    details: 滑动窗口频率、最小人类间隔、时间方差与熵、光标瞬移、机械直线轨迹 —— 默认阈值保证真人不会误触发。
  - icon: 🎯
    title: 唯一的全局错误
    details: 所有检测器、所有守卫、所有平台都抛出同一个 SkydiveDetectedError。只需注册一次 onSkydive，即可集中拦截、限流、记录、验证或上报。
  - icon: 🧩
    title: 可插拔策略
    details: 每种启发式都是一个小小的 Detector。可调阈值、按需裁剪，也可以五行代码写一个自己的。
  - icon: 🔀
    title: throw · event · report
    details: 抛给错误边界、派发 window 的 "skydive" 事件，或静默上报到后端；还可以直接取消可疑输入。
  - icon: 🪶
    title: 零依赖、可摇树、SSR 安全
    details: 核心约 5 kB（gzip），无运行时依赖，导入无副作用，服务端渲染时完全惰性。
  - icon: 📱
    title: Web、iOS、Android
    details: 已提供 React 适配与 Node 请求守卫；Swift Package 与 Kotlin 库遵循同一套契约。
---

<PlatformMatrix />

<div class="home-snippet">

```ts
import { createSkydiveGuard, onSkydive } from '@anti-skydive/core'

createSkydiveGuard({ mode: 'event', block: true })

onSkydive((err) => {
  // err: SkydiveDetectedError { detector, reason, score, speedup, kind, findings }
  analytics.track('skydive', err.toJSON())
  showCaptcha()
})
```

</div>

<style>
.home-snippet {
  max-width: 1152px;
  margin: 40px auto 64px;
  padding: 0 24px;
}
@media (min-width: 640px) { .home-snippet { padding: 0 48px; } }
@media (min-width: 960px) { .home-snippet { padding: 0 64px; } }
</style>
