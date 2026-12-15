# 常见问题

### 会误伤手速很快的玩家或重度用户吗？

默认阈值等于或超过人类世界纪录（约 14 次/秒），且要求 **连续** 证据：一次双击、按键连按或快速甩动鼠标都不会触发。测试用例在 25 个随机种子下回放模拟人类操作，检测数为零。如果你的用户极端（音游、打字测速），请调高对应阈值。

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
