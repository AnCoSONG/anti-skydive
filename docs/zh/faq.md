# 常见问题

### 会误伤手速很快的玩家或重度用户吗？

默认上限是 `maxSpeedup: 3`，即普通人速度的 3 倍，并且每条规则都要求持续或重复的证据。在同一个按钮上狂点、双击、按键连按或快速甩动鼠标都不会触发。在[基准测试](/zh/guide/benchmark)中，生成的 `power-user`（约 2 倍）、`spam-clicker` 和 `elderly` 画像都没有被检出。打字极快的人（130 wpm 以上）是已知的边界情况。面向极端用户（音游、打字测速）时，请调高 `maxSpeedup` 或对应的 `baselineMs`。

### “人类速度”如何定义？是专门针对 26 倍调的吗？

不是。每种操作都有普通人基线：点击 400 ms、按键 180 ms、提交 3 s、导航 1.5 s；指针移动用 Fitts 定律判断。持续快于基线 `maxSpeedup` 倍的输入会被标记，所以默认阈值是 3 倍，而不是 26 倍。[基准测试](/zh/guide/benchmark)报告了从 1.5 倍到 50 倍的检出情况。

### 智能体降速不就绕过了吗？

是的 —— 而这通常正是目标：智能体被迫以人类速度运行，产品关心的优势也就消失了。此外，`timingRegularity`、`pointerTeleport` 和 `pointerPath` 能识别降速后仍保留机器特征的智能体。

### 能检测 Playwright / Puppeteer / Selenium 吗？

只能通过行为。通过 CDP 驱动浏览器产生的是 *可信* 事件，当它们超出人类速度时会被识别。开启 `syntheticEvents()` 还可识别脚本派发（`isTrusted === false`）的事件。

### 会收集个人数据吗？

不会。它只在内存中读取时间戳、事件类型和指针坐标，最多保留 10 秒历史，除非配置了 `report`/`reportUrl` 否则不会发送任何数据；也从不读取按键内容。

### 为什么只用一个全局错误？

让研发团队只有一个接入点。所有检测器、守卫、微前端和原生 SDK 最终都汇聚到 `SkydiveDetectedError` + `onSkydive`，后端分析也使用一致的 JSON 结构。

### 支持 iOS / Android 吗？

请看 [iOS](/zh/platforms/ios) 和 [Android](/zh/platforms/android)，两者都遵循[跨平台契约](/guide/contract)。
