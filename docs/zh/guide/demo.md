# 交互演示

下面的结算卡片由一个真实的 `createSkydiveGuard` 保护（作用域限定在卡片内）。点击 **模拟人类**，会回放带弧度的自然光标轨迹和人类节奏 —— 不会触发任何检测。点击 **模拟 Skydive（26 倍速）**，会回放一个智能体：光标瞬移、每约 15 ms 一次点击、每 7 ms 输入一个字符。切换 **mode** 和 **block** 看看不同模式的行为。

<ClientOnly>
  <SkydiveDemo />
</ClientOnly>

你会看到：

- **onSkydive →** 开头的日志来自唯一一个通过 `onSkydive()` 注册的全局处理函数。
- `event` 模式下守卫还会在 `window` 上派发 `skydive` 事件；`throw` 模式下错误到达 `window.onerror`；`report` 模式下调用 `report` 回调。
- 开启 **block** 后，可疑点击不会到达业务代码（对比 *放行* 与 *拦截* 计数）。

你也可以亲手狂点按钮 —— 偶尔双击没问题，持续每秒 20 次就不行了。
