# 墨水屏设计基线

面向所有 Android 8.0+ 墨水屏设备，不绑定单一型号。硬性规则见 [AGENTS.md](../../../AGENTS.md)，本文记录落地方式与验证方法。

## 视觉

- **只有纸色与墨色两个值**：`#000000` / `#FFFFFF`。不使用灰阶、半透明、阴影与渐变——墨水屏上会抖动成噪点或糊成一片。
- **固定白底黑字**；2026-11-18 起移除反色/配色切换。
- **正文不小于 18sp**，标题可用大字号与加粗强化层级；默认字号按屏宽分档（`<600` / `600–839` / `840–1199` / `≥1200dp` → 18/22/26/26sp），设置页 18/22/26sp 三档可手动覆盖，卡片正文的 CSS px 也按比例缩放。
- 字体使用系统字体或内置开源字体，不嵌入商用字体。
- UI 文案走 Android 资源，默认跟随系统语言（英文/简体中文），见 [i18n.md](i18n.md)。

## 交互

- **无动画、无涟漪、无 Spinner**：`Theme.Inkdeck` 关闭窗口动画与 Activity 过渡；按钮用描边 + 无 indication 的 `clickable`。
- **点击目标不小于 48dp**，主要操作放在单手可达区（下半屏）。
- 支持硬件键翻卡/评分：设置可选音量键（默认）/翻页键/两者；牌组/卡片/统计/设置/备份等分页页面按键翻页，学习页下键翻面或「良好」、上键「重来」，长卡未到末页时按键不翻面/不评分。路由在 `Activity.dispatchKeyEvent`（避免 Compose 焦点先消费翻页/方向键），按键由页面消费，到边界不漏给系统音量面板，长按重复事件被忽略，详见 [hardware-keys.md](hardware-keys.md)。
- 不用平滑滚动与嵌套滚动：分页或整屏重绘替代。

## 刷新

- 翻卡与页面切换整屏重绘，避免局部刷新造成闪动。
- 残影累积到阈值时主动触发全屏刷新。标准 Android 没有公开的 EPD 刷新 API，只能尽量用「整屏重绘 + 短暂纯色过渡」；厂商私有接口是否接入见 README「待决定」。
- 每次调整刷新策略，都要在本文「验证记录」里补一条。
- 真机结论见 [device-inkpad-x.md](device-inkpad-x.md)：整屏刷新可用；后续按用户决定移除了反色，固定白底黑字。

## 落地位置

| 规则 | 代码位置 |
|---|---|
| 关闭窗口动画 | `app/src/main/res/values/themes.xml` |
| 纸色/墨色 | `app/src/main/res/values/colors.xml`、`ui/InkTheme.kt` |
| 无涟漪按钮、48dp 触控 | `ui/InkComponents.kt`、`ui/InkLayout.kt` |
| 字号下限 18sp、无动画组件 | `ui/InkComponents.kt`、`ui/InkLayout.kt` |
| 默认字号按屏宽分档 | `ui/InkWidthClass.kt`、`data/SettingsStore.kt`、`MainActivity.onCreate` |
| 统一顶栏、底部导航、列表/指标 | `ui/InkLayout.kt`（见 [layout.md](layout.md)） |
| 导出与自动备份 | `ui/BackupScreen.kt`、`data/BackupStore.kt`、`MainViewModel`，见 [backup.md](backup.md) |
| 复习撤销 / 搁置 | `ui/ReviewScreen.kt`、`data/ReviewSessionStore.kt`，见 [review-actions.md](review-actions.md) |
| 暂停卡片 / 关于 / 设置与统计分页 | `ui/SuspendedScreen.kt`、`ui/AboutScreen.kt`、`ui/SettingsScreen.kt`、`ui/StatsScreen.kt`，见 [library-pages.md](library-pages.md) |
| 媒体与空间（4 页固定分页） | `ui/StorageScreen.kt`、`data/StorageStats.kt`，见 [library-pages.md](library-pages.md) |
| 牌组选项（只读） | `ui/DeckOptionsScreen.kt`、`data/DeckOptions.kt`，见 [deck-options.md](deck-options.md) |
| LaTeX 已有图片与缺图降级（T039 中间态） | `data/LatexSupport.kt`、`data/AnkiRepository.kt`（ExtractLatex）、`ui/MediaViews.kt`，见 [card-rendering.md](card-rendering.md) 的 LaTeX 小节 |
| 音频自动播放 / 重播 | `ui/MediaViews.kt`（SoundPlayer 队列）、`data/SettingsStore.kt`，见 [audio.md](audio.md) |
| 搜索与卡片浏览器 | `ui/SearchScreen.kt`、`data/SearchCards.kt`，见 [search.md](search.md) |
| 长卡按屏分页与字号预留 | `ui/html/HtmlContent.kt`、`ui/ReviewScreen.kt`，见 [card-rendering.md](card-rendering.md) 的分页小节 |
| 硬件键路由与按键测试 | `MainActivity.kt`（`dispatchKeyEvent`）、`ui/HardwareKeys.kt`、`ui/KeyTestScreen.kt`、`ui/SettingsScreen.kt`，见 [hardware-keys.md](hardware-keys.md) |

## 尺寸基线

版式按 **dp 宽度**分档，不按英寸：手机形态 408–436dp、6 寸 571–576dp、7.8–8 寸 749–768dp、
10 寸 906–989dp、13.3 寸 1277dp。各机型的分辨率/ppi/dp、`wm size` 与 `wm density` 复现命令、
四档宽度下的实测截图见 [devices.md](devices.md)。

## 设备矩阵

| 设备 | 屏幕 | 系统 | 角色 | 状态 |
|---|---|---|---|---|
| 墨案 inkPad X（Moaan-SR9） | 1200×1600 / 10 英寸（200ppi） | Android 8.1（API 27） | 首要验证机 | **已验证**（T010，2026-11-18，见 [device-inkpad-x.md](device-inkpad-x.md)） |
| 其他 Android 8.0+ 墨水屏 | 不定 | API 26+ | 通用性目标 | 未验证 |
| Android 模拟器（API 34 arm64） | 普通 LCD | API 34 | 仅功能冒烟 | 未验证 |

## 验证记录

模板，每个策略/实现完成后追加一行：

| 日期 | 设备 | 构建 | 场景 | 残影 | 闪烁 | 结论 |
|---|---|---|---|---|---|---|
| 2026-11-18 | AVD milenote（API 34） | debug + release | 全应用重排（顶栏/底部导航/列表分隔线/统计指标） | 模拟器看不出 | 模拟器看不出 | 18sp 与 26sp 下各页无裁切；真机观感待 T010 |
| 2026-11-18 | AVD milenote（API 34） | debug | 默认字号按屏宽分档（T027） | 模拟器看不出 | 模拟器看不出 | 360/720/906/1280dp → 18/22/26/26sp；用户手选的字号跨重启、跨宽度保持 |
| 2026-12-30 | AVD milenote（API 34） | debug | T033–T037 新页面（备份/暂停卡片/关于/设置与统计分页） | 模拟器看不出 | 模拟器看不出 | 18/22/26sp 逐页无裁切；备份页、设置、统计改为 2/2/3 页固定分页；学习页撤销/搁置在评分条上方 48dp 行内，26sp 不裁切 |
| 2026-12-30 | AVD milenote（API 34） | debug | T038 牌组选项、T039 LaTeX 图片/缺图降级、T042 音频自动/重播、T043 搜索 | 模拟器看不出 | 模拟器看不出 | 18/26sp 页面完整（22 位于两者之间按同一比例）；LaTeX 图片正常显示、缺图显示等宽源码+公式未渲染；音频自动播放每面一次、重播可用、关闭后重启保持关闭；搜索分页/空结果/非法语法/暂停入口正常 |
| 2027-01-02 | AVD milenote（API 34） | debug | 0.2.0 回归收尾：26sp 同步/复习/媒体与空间、硬件键、外部 SAF 恢复 | 模拟器看不出 | 模拟器看不出 | 媒体与空间改 4 页、列表每页 17 项后 26sp 无裁切；长卡分页的重播条/分页条预留改用 `inkDp` 并拆分超页 Group 后，26sp 答案 5 页逐页完整、末页可评分（修复前第 2 页被裁且评分置灰卡死）；18sp 答案 2 页正常；硬件键路由改到 `dispatchKeyEvent` 后翻页/方向键可被按键测试页显示。真机观感仍待 InkPad X |
