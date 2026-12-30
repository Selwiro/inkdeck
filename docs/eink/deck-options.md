# 牌组选项只读页（T038）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，1080×2400，420dpi，arm64），26sp 中文页面；
另由 `FeatureBackendTest.deckOptionsReadsDefaultDeckConfig` 在真实 rslib 上读取默认配置。

## 入口与布局

- 牌组列表每行支持长按（`InkListRow(onLongClick=…)` → `combinedClickable`，无涟漪），进入
  「牌组选项（只读）」；列表顶栏副标题提示「长按牌组查看只读选项」。
- 两页固定展示，音量和 `PagerBar` 翻页：
  - 第 1 页：当前调度器、每日新卡上限、每日复习上限、学习步进、重新学习步进；
  - 第 2 页：毕业间隔（良好/简单）、最大间隔、Leech 阈值、Leech 动作。
- 页面只有展示，没有保存/编辑/切换入口；顶栏副标题为牌组完整路径。

## 数据来源（只读）

1. `DeckConfigService.GetDeckConfigsForUpdate(deck_id)` 取 `current_deck.config_id` 与 `fsrs` 开关；
2. `DeckConfigService.GetDeckConfig(config_id)` 取配置，映射 `new_per_day`、`reviews_per_day`、
   `learn_steps`、`relearn_steps`、`graduating_interval_good/easy`、`maximum_review_interval`、
   `leech_threshold`、`leech_action`。
3. 纯映射在 `data/DeckOptions.kt`（`DeckOptionsMapper`）：`fsrs=true → FSRS`，否则 `SM-2`；
   leech 枚举 `LEECH_ACTION_SUSPEND → 暂停卡片`、`LEECH_ACTION_TAG_ONLY → 仅加标签`；
   步进数值格式化（整数不带小数，最多两位小数），界面加本地化单位。
4. 任何更新接口都没有调用（代码里不出现 `UpdateDeckConfigs`/`AddOrUpdateDeckConfig`）。

## 占位与异常

- 整个配置缺失/`GetDeckConfig` 失败/配置 id 缺失：仍展示两页，所有值显示 `—`；副标题保留牌组名；
  顶部显示「读取失败，显示占位」+ 后端错误文本（最多两行），顶栏右侧出现「重试」。
- `DeckConfigRaw` 为 null 时所有字段为 null，不会用 0 冒充真实值；正常配置按 proto3 标量默认值读取
  （rslib 省略默认值，例如 leech_action=0 就是 SUSPEND，不能当缺失）。

## 验证

- JVM `DeckOptionsMapperTest`（6 项）：完整字段映射、FSRS/SM-2 开关、leech 枚举与未知值、
  缺失配置全占位、缺省字段保持 null、步进格式化。
- rslib instrumentation：默认配置读出 `20 / 200`、学习步进 `1,10`、重新学习 `10`、毕业 `1/4 天`、
  最大间隔 `36500`、leech 阈值 `8`、动作 `TAG_ONLY`、调度器 `SM-2`。
- 模拟器 26sp：长按 English 进入；第 1 页显示 `SM-2 / 20 / 200 / 1 · 10 分钟 / 10 分钟`，
  第 2 页 `1 天 / 4 天 / 36500 天 / 8 / 仅加标签`；两页文字均在边界内，分页条正常。
- 其余字号与英文/繁体走同一套布局与字符串资源（三份 strings key 完全对齐）。

## 可复用代码位置

- `data/DeckOptions.kt`：模型、`DeckOptionsMapper`、`formatSteps`
- `data/AnkiRepository.kt`：`deckOptions(deckId, deckName)`
- `ui/DeckOptionsScreen.kt`、`ui/DeckListScreen.kt`（长按）、`ui/InkLayout.kt`（`InkListRow.onLongClick`）
- 测试：`app/src/test/java/ink/inkdeck/data/DeckOptionsMapperTest.kt`、`FeatureBackendTest`

## 已知限制

- 只读展示的是牌组配置（`GetDeckConfig`）的值；牌组级动态覆盖（如今日已学、每日临时上限）不在本页展示。
- 无编辑保存入口是刻意的范围限制；编辑牌组配置留给后续任务。
