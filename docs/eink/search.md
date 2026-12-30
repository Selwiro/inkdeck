# 搜索与卡片浏览器（T043）

实测：2026-12-30，AVD `milenote`（Android 14 / API 34，1080×2400，arm64），26sp 中文界面；
`FeatureBackendTest.searchCardsSupportsKeywordDeckTagAndSuspendedQueries` 在真实 rslib 上验证语法与分页。

## 入口与界面

- 牌组列表顶栏右侧「搜索」进入；检索页是独立子页（返回回牌组列表）。
- 顶部是单行输入框（`BasicTextField`，无 Material 动画；边框用墨色 1dp），下方是语法提示；
  常用预设按钮「暂停卡片」（`is:suspended`）与「Leech（tag:leech）」；主操作「搜索」整宽。
- 结果按页展示（`perPage` 随屏高/字号在 3–6 之间），每行显示牌组名 + 首字段纯文本预览
  （最多 2 行），暂停卡片在牌组名后附「已暂停」；分页用 `PagerBar` + 音量键。
- 点结果在当前页面内打开 `CardDetailScreen`（整卡浏览 + T039 公式降级 + T042 音频），
  返回回到原结果页（保留已提交查询/页码/结果），不经过 `MainViewModel` 的路由。
- 查询含 `is:suspended` 时底部出现「暂停卡片（浏览与恢复）」按钮，进入 T035 的暂停卡片列表；
  从搜索进入时返回目标也改回搜索页（`MainViewModel.suspendedReturn`）。

## 数据流与分页

- `AnkiRepository.searchCards(query, page, pageSize)` 调 `SearchService.SearchCards`（搜索语法完全由
  rslib 解析，支持关键字、`deck:`、`tag:`、`is:suspended`、`is:new`、`is:due` 等原生语法）。
- rslib 的 `SearchCards` 接口只有 `search/order`、没有 limit：后端单次返回全部匹配 id（**临时**在
  仓库层持有），随后用 `SearchSupport.window` 只切出当前页，对当前页卡调用 `GetCard/GetNote`，
  UI 只保存 `SearchPage(rows,page,pageCount,total)`；不把全量 id 或全部行缓存到内存/ViewModel。
- 纯映射/分页：`data/SearchCards.kt`（`SearchSupport.window`、`isSuspendedQuery`、`SearchCardsMapper.toRows`）。
  页码越界夹到最后一页；空结果 pageCount=0。

## 错误与空状态

- 空输入：明确提示「请输入搜索内容」，不发请求。
- 后端 `SEARCH_ERROR`：显示「查询语法有误：<后端说明>」；其它异常显示「搜索失败：<原因>」；
  不崩溃，保留输入内容。例：`is:not_a_state` 实测显示「查询语法有误：SEARCH_ERROR: 无效的搜索…」。
- 合法查询无结果：标题「没有匹配的卡片」+ 提示检查 deck:/tag: 名字。
- 读取/加载中：显示静态「正在搜索…」，无 Spinner。

## 验证

- JVM `SearchSupportTest`（3 项）：输入规范化与 `is:suspended` 识别、分页窗口/越界夹页/空结果、
  行映射（HTML 去标签、空字段占位、未知牌组、暂停标志）。
- rslib instrumentation：关键字 `Question 1` 命中 1；`deck:"Default"` 命中 3；`tag:leech` 命中打了标签的 1 条；
  `is:suspended` 命中暂停的卡片；`SearchCards("")` 分页 2+1 张、越界页夹到第 2 页；非法状态语法抛错。
- 模拟器 26sp：预设 `is:suspended` 得到空结果 + 恢复入口；关键字 `sneaker` 命中 2 张，点入整卡浏览
  （音频重播按钮、内容正常）；`deck:English` 命中 8 张分 3 页，音量键翻到第 2 页内容变化；
  `is:not_a_state` 显示明确错误。预设/按钮/结果/分页均在屏内无裁切。

## 可复用代码位置

- `data/SearchCards.kt`、`AnkiRepository.searchCards`
- `ui/SearchScreen.kt`、`ui/DeckListScreen.kt`（顶栏入口）、`MainViewModel`（SEARCH 路由与 suspendedReturn）
- 测试：`SearchSupportTest`、`FeatureBackendTest`

## 已知限制

- 搜索历史、排序选择、结果内直接批量操作（除暂停卡片入口）不在本期范围。
- 大库搜索时 rslib 仍会一次性返回全部 id；要彻底避免这一瞬时列表需要上游新增 limit/offset API。
- 搜索结果行预览复用 `htmlToPreview`（去标签纯文本），不渲染公式/富文本；点击后可看完整渲染。
