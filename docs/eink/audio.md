# 音频自动播放、顺序播放与重播（T042）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，1080×2400，arm64），26sp；通过 logcat
`SoundPlayer` 日志核对播放次数。**InkPad X 真机音频未验证（本次未连接），待补。**

## 交互

- 进入复习页问题面 / 切到答案面时，若该面 HTML 含 `[sound:]` 且「自动播放音频」打开，
  调 `SoundPlayer.playSequence` 播放该侧全部音频一次；切换卡片或切换面前先 `stop()` 上一段，
  不会重复触发（UI 用 `LaunchedEffect(cardId, answerShown, audioAutoplay)` 而不是每次重组都播）。
- 自动播放默认开启；设置第 2 页有「自动播放音频：开/关」按钮（48dp，无开关动画），
  `SettingsStore.audioAutoplay` 写入 `inkdeck_settings.audio_autoplay`，重启后保持。
- 卡片正文顶部（`HtmlContent`）在有音频时显示「重播音频」按钮（`InkOutlineButton`，≥48dp），
  点击后按卡片内 `[sound:]` 出现顺序重播全部音频；正文内的每个 ▶ 仍可单独播放该段。
- 同一时间只有一个 `MediaPlayer`；多段音频连续播放，整段序列只申请一个短暂音频焦点
  （`AUDIOFOCUS_GAIN_TRANSIENT`），最后一段结束、重新播放、切换卡片或离开页面时释放。
  `ReviewScreen` / `CardDetailScreen` 在 `DisposableEffect` 离开时调用 `SoundPlayer.stop()`。
- 媒体缺失或 `MediaPlayer` 失败：不弹 Toast/不阻塞，正文顶部显示静态文案「无法播放音频：文件名」；
  无音频的卡片不占空间。

## 关键实现

- `ui/MediaViews.kt`：`SoundPlayer.playSequence(context, files, missingName)`（队列 + token 防旧回调）、
  `playSounds`（文件名→媒体文件，记录第一个缺失名）、`AudioReplayBar`、`AudioPlaybackStatus`、
  `AudioPlaybackState`（IDLE/PLAYING/FAILED）。
- `ui/html/HtmlContent.kt`：从 HTML 提取 `htmlSounds`，在正文顶部插入重播条。
- `data/SettingsStore.kt`：`audioAutoplay`、`updateAudioAutoplay`（构造可注入 prefs 名，便于测试）。
- 屏幕接入：`ReviewScreen`、`CardDetailScreen`（含搜索结果的整卡浏览）。

## 验证

- 模拟器，自动播放开（sample 牌组 `hog` 卡片问题面带一段 `[sound:]`）：
  - 切到该卡片问题面：logcat 出现一条 `play sequence count=1`；静置 3s 无第二条（只播一次）。
  - 音量下显示答案：再出现一条（答案面自动播放一次）；静置无重复。
  - 点「重播音频」：再出现一条；切换卡片/离开页面后无叠音。
  - 设置关闭自动播放 → `inkdeck_settings.xml` 写入 `audio_autoplay=false` → 杀进程重启 →
    从搜索结果打开同一张卡：logcat 无自动播放日志；点「重播音频」仍播放成功（手动重播不受开关影响）。
- instrumentation `SettingsStoreTest.audioAutoplaySwitchPersistsAcrossInstances`：默认开、改关后新实例仍关、
  再改开新实例为开（独立 prefs 名，不污染真实设置）。
- 全量 JVM/instrumentation 回归由最终流水线覆盖。

## 遗留

- InkPad X 真机（Android 8.1）上的扬声器/耳机、音频焦点与多段音频听感未验证。
- 拖动进度条、循环/暂停、长按倍速不在范围内（Anki 卡片音频本身也没有这些控制）。
