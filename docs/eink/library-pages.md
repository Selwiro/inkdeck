# 暂停卡片、关于页与设置分页（T035 / T037）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，1080×2400，420dpi，arm64），系统字体缩放 1.0，
应用字号分别切到 18 / 22 / 26sp；另含真实 rslib 的 `FeatureBackendTest`。真机尚未复测。

## 暂停卡片（T035）

- 入口：统计页第 3 页的「暂停卡片（浏览与恢复）」。统计页因此变为 3 页（今天 / 卡片构成 / 更多），
  音量和分页条翻页；这样 26sp 下入口不会被底部导航裁掉。
- 查询：`SearchService.SearchCards("is:suspended")` 取全部 id，再对每张卡 `CardsService.GetCard` +
  `NotesService.GetNote` 取 `deck_id` 与首字段，牌组名从 `DecksService.DeckTree` 拍平后的 id→fullName 映射；
  纯映射/分页函数在 `data/SuspendedCards.kt`，JVM 单测 `SuspendedCardsTest`。
- 列表：每行「牌组名（14sp）+ 首字段纯文本预览（18sp，最多 2 行省略）」+ 方框选中标记；整行可点，最小 64dp。
  页大小按 `screenHeightDp / LocalInkScale` 取 3–6；分页在仓库层切好，界面整页替换。
- 选择：`Set<Long>` 跨页保留（模拟器上第 2 页选 1 张 + 第 1 页选 1 张，标题显示 `已选 2 / 6`，
  底部按钮变为 `恢复所选（2）`）；无选中时按钮灰色禁用。
- 恢复：先进入页内确认（`恢复 N 张暂停的卡片？` / 恢复 / 取消，无弹窗动画）；确认后调
  `SchedulerService.RestoreBuriedAndSuspendedCards(CardIds)`，成功清空选择、退出确认页、重新取当前页，
  并在标题下方/空状态上方显示 `已恢复 N 张卡片。`。若清空后页数变少，仓库层会夹回有效页。
- 空状态：「没有暂停的卡片」+ 说明（空卡跳过、leech 自动暂停的卡片会出现在这里）；读取失败给重试。
- 验证：模拟器单张恢复 → 空状态；6 张暂停卡分 2 页；跨页批量恢复 2 张后剩 4 张并显示提示；
  `FeatureBackendTest.suspendedCardsAreListedAndRestoredBackToQueue` 验证暂停→列表映射（牌组、首字段、不含 HTML）→恢复→重新进入学习队列。

### 坑

- 恢复成功最初没有把 `confirming` 置回 false，界面卡在「恢复 0 张暂停的卡片？」；已修复并加入模拟器验收。
- `SearchCards` 的 `is:suspended` 只含 `queue=-1`（暂停），不含搁置（`-2/-3`）；搁置由学习页撤销或次日恢复，
  不在本列表内。

## 关于页（T037）

- 设置第 3 页「关于」进入；4 页固定展示：① 版本（`BuildConfig.VERSION_NAME` / `VERSION_CODE`，当前 `0.1.0 (1)`）
  与 AGPL-3.0-or-later 说明；② 源码 `https://github.com/Selwiro/inkdeck` 与发布页地址，各带「复制」按钮
  （`ClipboardManager.setPrimaryClip`，成功后按钮显示「已复制」，系统显示剪贴板提示）；③ 运行时第三方组件；
  ④ 0.2 预留条目（JLaTeXMath GPL-2.0-or-later、内置开源字体）。
- 清单与代码：`data/ThirdPartyNotices.kt`、`docs/licenses/THIRD_PARTY_NOTICES.md`；
  全文：`docs/licenses/Apache-2.0.txt`、`BSD-3-Clause.txt`、`GPL-2.0.txt`，AGPL-3.0 为仓库根 `LICENSE`。
  `ThirdPartyNoticesTest` 检查 rslib/AGPL、Compose/Apache-2.0、protobuf/BSD-3-Clause、JLaTeXMath/GPL-2.0-or-later
  与字体预留条目存在。
- 三语：新文案全部放入 `values/`、`values-zh/`、`values-b+zh+Hant/`；脚本核对三份均 200 个 key、无缺漏。
  字体条目名称/许可在选定字体前用字符串资源兜底显示「内置开源字体 / 随选定字体登记」。
- 18 / 22 / 26sp 在模拟器上逐页检查，四页均无裁切；26sp 时第 3 页底部说明仍可见（贴近分页条但未重叠）。
- 新增依赖时：改 `ThirdPartyNotices.kt`、`docs/licenses/THIRD_PARTY_NOTICES.md`，必要时补全文文件。

## 设置分页

把设置拆成固定多页是为了 26sp 小屏：单页加上更多入口后，底部的行会被底部导航挤出屏幕且没有滚动。
现在共 3 页：① 字号 / 语言 / 对比度；② 整屏刷新 / 自动播放音频 / 硬件键配置 / 按键测试；
③ AnkiWeb 同步 / 媒体与空间 / 备份与导出 / 关于 / 持久化说明。音量和分页条翻页。
三档字号在 1080×2400 模拟器上三页都不裁切，`设置立即生效，重启后保持。` 在 26sp 也完整可见。
26sp 下设置页由 `next`/`prev` 或卷/翻页键翻页；按键测试页在 26sp 下当前配置、切换按钮、
提示与最近按键名全部可见。

## 媒体与空间（T057，2027-01-02 改为 4 页）

- 入口：设置第 3 页「媒体与空间」。4 页固定展示，不分滚动：
  1. **存储占用**：集合数据库 / 媒体 / 自动备份 / 安全备份 / 缓存 5 行；
  2. **媒体检查**：未引用 / 缺失计数 + 「重新检查」「把 N 个未引用文件移入回收站」「清空媒体回收站」；
     清理/清空的结果文案也只在本页显示；
  3. **未引用媒体**列表；4. **缺失媒体**列表。
- 每页最多列 17 个文件名，超出显示「…另有 N 个」；这是为了 26sp 下 17 行 + 提示行仍能整页放下
  （旧上限 20 行在 26sp 会把第 20 行与提示挤出屏幕）。
- 清理确认页替换整页内容（标题 / 将移入 N 个 / 移入回收站 / 取消），确认期间分页条与音量键不翻页。
- `blocked` 由 `MainActivity` 传入：导入中/备份中/导出中/恢复中。导入期间底部导航隐藏且返回被拦，
  实际无法进入本页；清理动作自身也会在 `blocked || busy` 时直接 return，后端又是单线程执行。
- 零字节文件会被上游 `CheckMedia` 忽略：构造未引用测试文件要写入非零内容（如 3 字节）。
- 验证（AVD milenote API 34，1080×2400）：18sp 与 26sp 四页均完整；26sp 下 25 个 3 字节未引用文件
  显示 17 行 + 「…另有 8 个」（内容底边 y=2023，分页条顶 y≈2098）；清理确认页两按钮可见；
  确认后提示「已把 25 个文件移入回收站。」、未引用归零；清空后 `files/anki/media.trash` 为空。
  缺失 1 个 mp3 时概览计数 1、列表列出文件名；从导出 `.colpkg` 恢复后媒体恢复为 6 个。

## 可复用代码位置

- 暂停卡片：`data/SuspendedCards.kt`、`AnkiRepository.suspendedCards/restoreSuspendedCards`、`ui/SuspendedScreen.kt`
- 统计入口：`ui/StatsScreen.kt`（3 页）
- 设置：`ui/SettingsScreen.kt`（3 页）
- 媒体与空间：`ui/StorageScreen.kt`（4 页）、`data/StorageStats.kt`、`AnkiRepository.checkMedia/trashMediaFiles/emptyTrash`
- 关于：`data/ThirdPartyNotices.kt`、`ui/AboutScreen.kt`、`docs/licenses/`
- 测试：`SuspendedCardsTest`、`ThirdPartyNoticesTest`、`FeatureBackendTest`
