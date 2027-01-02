# 硬件键路由与按键测试（T061，2027-01-02 修复）

实测：2027-01-02，AVD `milenote`（Android 14 / API 34，1080×2400，420dpi，arm64），debug 构建。
键值由 `adb shell input keyevent` 模拟，**不是物理按键**；InkPad X 真机手感/键值仍待验证。

## 目标

墨水屏设备常有音量键、翻页键（部分厂商把音量键映射成 PAGE_UP/DOWN）、五向键或早期触屏。
学习页常用单手翻面/评分，硬件键比屏幕按钮更省刷新。应用需要：

- 牌组/卡片列表/统计/设置/备份/媒体与空间等分页页面：硬件键翻页；
- 学习页：下键 = 显示答案，答案面下键 = 「良好」，上键 = 「重来」；
- 设置可选键位配置：**音量键**（默认）/ **翻页键**（PAGE_UP/DOWN、DPAD_UP/DOWN）/ **两者**；
- 不依赖焦点树（墨水屏常无触摸焦点），按键由当前页面消费，长按重复只执行一次；
- 按键测试页原样显示最近按下的物理键名，便于确认设备把键报成了什么。

## 关键坑：`onKeyDown` 收不到翻页键/方向键

T061 初版在 `MainActivity.onKeyDown` 里路由。音量键与 CAMERA 能到，但 `KEYCODE_PAGE_UP/PAGE_DOWN`、
`KEYCODE_DPAD_UP/DOWN/CENTER` 在按键测试页毫无反应（adb 已确认事件发出）：

- 原因：事件先分发给视图树，Compose 焦点系统为焦点移动消费了方向键/翻页键，Activity 的
  `onKeyDown` 只在无人消费时才被调用；
- 修复：把「动作键」路由提前到 **`Activity.dispatchKeyEvent(event)`**，在视图树之前截获；
  音量键行为和原来一致，另外现在按下/抬起/长按重复都会被消费（不再漏给系统音量面板）。

```kotlin
override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    val keyCode = event.keyCode
    val isActionKey = keyCode == KEYCODE_VOLUME_UP || keyCode == KEYCODE_VOLUME_DOWN ||
        keyCode == KEYCODE_PAGE_UP || keyCode == KEYCODE_PAGE_DOWN ||
        keyCode == KEYCODE_DPAD_UP || keyCode == KEYCODE_DPAD_DOWN ||
        keyCode == KEYCODE_DPAD_CENTER || keyCode == KEYCODE_CAMERA
    if (!isActionKey) return super.dispatchKeyEvent(event)

    // 按键测试页：原始键不进映射、也不让 Compose 焦点消费
    if (HardwareKeys.onRawKey != null) {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) HardwareKeys.handleRaw(keyCode)
        return true
    }
    // 其余按设置里的 keyProfile 过滤；翻页/方向键统一映射到 VOLUME_DOWN / VOLUME_UP 语义
    // 只有当前页面注册了对应 handler 才消费；否则回落到系统（如音量调节）
    ...
}
```

页面侧仍用 `HardwareKeys.onVolumeDown/onVolumeUp` 注册回调（对象全局，不依赖 Compose 焦点），
`DisposableEffect` 里设置并在 `onDispose` 清空。`onRawKey` 只由 `KeyTestScreen` 设置。

## 分页页面与学习页的差异

- 分页页面：下键 = 下一页、上键 = 上一页；到边界也返回 true，不漏给系统音量面板。
- 学习页 `ReviewScreen`：下键在问题面 = 显示答案，答案面 = 良好；上键在答案面 = 重来。
- 长卡按屏分页（T062）后，学习页的硬件键与屏幕按钮保持同一门控：**未到末页时按键不翻面、不评分**，
  到末页后按键才生效。`atLastPage` 由 `HtmlContent.onLastPage` 回调，换卡/翻面重置。
- `ReviewScreen` 的空卡（broken）不能用硬件键静默暂停，只显示提示，需用户点屏幕按钮。

## 按键测试页（`ui/KeyTestScreen.kt`）

- 显示当前配置名、切换配置按钮、两行提示与「最近按键：KEYCODE_xxx」；
- 把音量上/下、PAGE_UP/DOWN、DPAD 上/下/中、CAMERA 的原始键名显示出来，不执行翻页/评分；
- 26sp 下标题、配置、按钮、提示与按键名都在屏内。

## 验证（adb 模拟，AVD milenote API 34）

- 按键测试页 `input keyevent 24/25/92/93/19/20/23/27` 依次显示
  `KEYCODE_VOLUME_UP / VOLUME_DOWN / PAGE_UP / PAGE_DOWN / DPAD_UP / DPAD_DOWN / DPAD_CENTER / CAMERA`；
  修复前 92/93/19/20/23 无显示（只有 24/25/27 生效）。
- 设置页三种配置循环：`音量键 → 翻页/方向键 → 音量键 + 翻页键 → 音量键`，重启后保持（`SettingsStoreTest`
  另有配置持久化仪器测试）。
- 配置「翻页/方向键」时设置页 PAGE_DOWN/PAGE_UP 与 DPAD_DOWN/UP 翻页；配置「音量键 + 翻页键」
  时音量键与翻页键都能翻页；配置「音量键」时 PAGE_DOWN 不翻页；音量键在各配置下符合定义。
- 26sp 长卡：问题 2 页中第 1 页按音量下无动作、第 2 页按音量下显示答案；答案 5 页中第 4 页按音量上/下
  无动作、第 5 页音量下=良好（下一张）、音量上=重来；`adb logcat` 的临时诊断日志确认
  handler 收到的 `atLastPage/answerShown/submitting` 与预期一致（日志已移除，不留在代码里）。

## 已知限制 / 待真机

- 部分墨水屏把音量键在固件层报成 PAGE_UP/DOWN 或自定义键值，需在真机用按键测试页确认；
  支持的动作键集合见 `MainActivity.dispatchKeyEvent`（不含左右方向键）。
- 模拟器无法验证物理按键的触感、长按时间阈值与厂商按键映射；这些留给 InkPad X 真机。
- 只在按键测试页、设置、复习页做了逐键验证；其它分页页面复用同一 `HardwareKeys` 回调，
  未逐页按键测试。

## 可复用代码位置

- `app/src/main/java/ink/inkdeck/MainActivity.kt`：`dispatchKeyEvent`（动作键集合、键位配置过滤、
  翻页/方向键 → 音量语义映射、raw 测试页拦截、长按重复只消费）
- `app/src/main/java/ink/inkdeck/ui/HardwareKeys.kt`：全局回调 `onVolumeDown/onVolumeUp/onRawKey`
- `app/src/main/java/ink/inkdeck/ui/KeyTestScreen.kt`：原始键显示
- `app/src/main/java/ink/inkdeck/data/SettingsStore.kt`：`keyProfile` 持久化与 `cycleKeyProfile`
- `app/src/main/java/ink/inkdeck/ui/ReviewScreen.kt`：学习页按键与末页门控
- `app/src/main/java/ink/inkdeck/ui/SettingsScreen.kt`：分页页面注册翻页回调的范例
- 测试：`SettingsStoreTest`（JVM，键位配置循环与持久化）
