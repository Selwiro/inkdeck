# 卡片正文渲染（HTML/CSS 子集）

更新：2026-11-18。触发原因：卡片正文此前用 `htmlToPreview()`（给列表预览用的去标签函数），
渲染出来是一整段纯文本——`<div>`、`<ul><li>`、`<br>`、加粗、边框全部丢失，和 AnkiDroid
的观感差距很大。本文记录现在的做法、边界和教训。

## 方案：自写解析 + Compose 绘制（不引 WebView）

| 文件 | 职责 |
|---|---|
| `ui/html/MiniHtml.kt` | 容错 HTML 解析成节点树；把树转成渲染块（段落 / 图片 / 分隔线 / 带样式容器） |
| `ui/html/CssParser.kt` | CSS 子集解析与选择器匹配（tag / .class / #id / 逗号分组） |
| `ui/html/HtmlContent.kt` | 渲染块 → Compose（BasicText + AnnotatedString，块级边框/背景/内边距） |
| `ui/MediaViews.kt` | 图片解码、音频播放按钮 |

为什么不用 WebView：内存和初始化成本高，动画/滚动/文字缩放都不受控，与墨水屏「零动画、
整页重绘」的约束冲突。自写渲染器的代价是 CSS 覆盖有限，但卡片模板 99% 用的是
`div/p/b/i/u/br/ul/ol/li/img/hr/style`。

## 支持的 HTML

- 块级：`html/body/div/p/section/article/header/footer/main/aside/ul/ol/li/h1-h6/blockquote/pre/table/tr/td/th/hr`
- 行内：`span/b/strong/i/em/u/ins/s/strike/del/br/img/code`
- 属性：`class`、`id`、`style`

## 支持的 CSS

| 类别 | 属性 |
|---|---|
| 行内文字 | `font-size`（px/pt/em/%/rem/命名档位）、`font-weight`、`font-style`、`text-decoration`、`color` |
| 块级 | `text-align`、`border` / `border-width` / `border-style` / `border-color`、`padding`、`margin`、`display:none`、`list-style-type` |
| 行内间距 | 行内元素的 `margin-left/right`、`padding` 会折算成一个空格（不画内边距），避免 `N-COUNTA hog` 这种粘连 |
| 选择器 | `tag`、`.class`、`#id`、`tag.class`、逗号分组；后代选择器只取最右一段匹配 |

**背景色一律不画**：卡片里所有 `background-color` / `background` 都忽略，只保留文字、边框、
分割线。墨水屏上色块会糊成灰带（`Vocabulary` 标签、`ul.sents` 的淡蓝底都验证过），
读起来比不画更差。

**明确不支持**（不假装支持）：浮动/定位/flex/grid、百分比宽度、渐变/阴影/变换、伪元素（仅用作分割线线索）、
`@media`。

## 版式与墨水屏约束

- 卡片页统一用 `ui/InkLayout.kt` 的 `InkPageScaffold`：顶栏 + **唯一的 weight 正文区** + 固定底部操作区。
  正文区占满剩余高度，内部单层纵向滚动（卡片可能超一屏）；底部不再参与高度平分。
- 卡片页不显示内部卡片编号，也不写「问题 / 答案」标题——正反面靠卡片内容本身区分，
  与 AnkiDroid 的观感一致，同时把纵向空间全部留给正文。
- 底部只有学习操作（`显示答案` / 四档评分），左右贯通、底部贴底，左右/底部不画线；
  四档评分只保留内部竖线。卡片浏览页对应 `显示答案 / 回到问题`。
  卡片列表入口在顶栏右上角，顶栏左侧是返回箭头。设置和字号只在顶层「设置」页。
- 颜色：固定白底黑字，浅色文字压到墨色（白底上看不见的白字会被纠正）；
  纯色块只用于边框/背景，不引入灰阶渐变。
- 图片作为独立块显示（最多 360dp 高，等比缩放）。
- 音频：`[sound:xxx]` 在出现的位置生成一个 **48dp 方块 + ▶** 的播放按钮，不写文件名、不占整行；
  找不到文件时显示「（缺音频：名字）」。音频块随正文一起解析，问题面/答案面各归各位，
  不再由页面层另行追加（此前是整行按钮 + 文件名，既占地方又与 AnkiDroid 不一致）。
- 字号跟随设置页的 18/22/26sp 作为基准：卡片内 `px` 按 `bodySize/18` 整体缩放
  （含字号、padding、margin、border），不会出现「设置 26sp 但模板 20px 把正文钉死」的情况。

## 分隔线（hr / ::before / border-bottom）

卡片模板里「内容之间的一条细线」有三种写法，现在都折算成同一种渲染：

| 写法 | 处理 |
|---|---|
| `<hr>` / `<hr id=answer>` | 1dp 墨色 55% 浅线 + 上下 12dp 留白（2026-11-18 从 2dp 实心调细调浅） |
| `.block::before { content:""; height:1px; background:... }` | 视为该块的**上分隔线** |
| `.block::after { ... }` | 视为**下分隔线** |
| `border-bottom` / `border-top` | 视为下/上分隔线 |

实现：`CssParser.pseudoDivider()` 判断伪元素规则里是否声明了 `height/background/border`；
`BlockStyle.dividerTop/dividerBottom` 带到渲染层，由 `DividerBlock()` 画线。

## 验证

- JVM 单测 `app/src/test/java/ink/inkdeck/ui/html/MiniHtmlTest.kt`：8 个用例（分段、行内合并、
  `<br>`、列表项目符号 + 容器边框成组、style 标签选择器、嵌套块、图片解码、HTML 实体）。
- 模拟器（AVD milenote / API 34）：结构化演示卡（`English::Charlotte's Web` 标题行、
  `hog /hɒɡ/ ★☆☆☆☆`、释义段落、带边框的例句列表、引用）逐行还原；
  复习页四档按钮改为两行等高等宽（`重来 / <1分`、`困难 / <6分`、`良好 / <10分`、`容易 / 3天`）。

## 按屏分页与大字号的尺寸预留（T062，2027-01-02 修复）

`HtmlContent` 在 `BoxWithConstraints` 里按估算高度把块切页，页尾显示上一页/下一页与页码；
只要有多页，`LaunchedEffect` 通过 `onLastPage` 告诉学习页当前是否最后一页，未到末页时
「显示答案」与四档评分（以及音量键翻面/评分）都不可用。换卡或翻面时页状态归零。

**根因与教训**：分页预算必须和实际布局用同一套缩放。早期预留写死 60dp（音频条、分页条各一份），
18sp 下刚好够用，但 26sp 时重播按钮与分页按钮各自按 `inkDp(48.dp)` 放大到约 69dp（含间距约 77dp），
预算每页多出约 34dp——内容一多，分页条被挤出正文区，`onLastPage` 永远等不到末页，
评分按钮置灰且用户翻不到下一页。**凡是“分页/整页”布局里预留的非正文区域，都必须用与组件相同的
`inkDp` 尺寸，并给状态行（如播放失败提示）留固定高度。**

现在的预算：

```kotlin
val audioReserve = if (soundNames.isNotEmpty()) inkDp(48.dp) + 8.dp + inkDp(24.dp) else 0.dp // 重播按钮 + 上下 4dp + 失败提示行
val pagerReserve = inkDp(48.dp) + 8.dp                                                      // 页码按钮行 + 8dp 间隔
val available = heightDp - audioReserve.value - pagerReserve.value - 8f                      // 再留 8dp 安全量
```

估算与拆分规则（`HtmlContent.kt`）：

- 段落：字符数 ÷（正文宽度 ÷ 字号×0.62）估算行数；带 `bullet`（`ul/ol` 的 `li`）的段落
  在算宽度时扣掉符号与 8dp 间距，否则会少算行数；每块另加 6dp 安全量。
- `Group`（带边框/内边距的容器，如例句列表）比一页还高时，`splitOversizedGroups` 把子块
  按预算拆成多个同款样式的 Group 片段分别上页（边框会在每页重复，内容不丢）。
- 单个叶子块（极长段落/大图）仍可能超过一页——这是无 WebView 近似分页的已知边界，
  遇到极端模板需要继续细分。

**验证（AVD milenote API 34，1080×2400，420dpi，debug）**

- 修复前 26sp：hog 答案标称 `1 / 3 页`，点到第 2 页后内容被底部操作区裁切、分页条被挤出屏、
  四档评分置灰且无法继续（截图可复现：`HtmlContent` 固定 60dp 预算）。
- 修复后 26sp：hog 答案 5 页、问题 1 页；runt 问题 2 页、答案 5 页；逐页用 uiautomator
  读取正文块底边与分页条顶边，差值 64–126px，均在屏内；末页四档按钮 clickable=true（可用），
  第 4/5 页音量键不翻面/不评分，第 5/5 页音量下=良好、音量上=重来。
- 18sp 回归：答案仍为 2 页，第 2 页正文底边距分页条 54px，四档按钮可用。

复现：设置切 26sp → 打开 `English` 牌组 → 显示答案 → 点「下一页」逐页看；
`adb shell input keyevent 25`（音量下）/`24`（音量上）在非末页应无动作。

可复用代码：`ui/html/HtmlContent.kt` 的 `HtmlContent`、`paginateBlocks`、`splitOversizedGroups`、
`estimateBlockHeight`；`ui/ReviewScreen.kt` 的 `atLastPage` 与 `HardwareKeys.onVolumeDown/Up`。

## 踩到的坑

### 坑一：两个 `weight(1f)` 把卡片挤成半屏

卡片页原来在正文 `Column(weight(1f))` 之外，又放了 `Spacer(weight(1f))` 把底部按钮推到底。
两个权重子项会平分剩余高度：正文只拿到半屏，长答案看起来像「被截断，只有一半」，
实际上另外半屏是空白 Spacer。

修法：新增 `InkPageScaffold`，规定**正文是页面里唯一的权重子项**，底部区按内容高度测量。
教训：`weight` 是按比例分配剩余空间，不是「占满剩下的」；想推底就用固定底部区，不要再加一个 `weight`。

### 坑二：两个滚动区互相挤成 0 高

卡片详情页原来把「问题 + 答案」两段 `HtmlContent` 放在同一个 `Column(weight(1f))` 里，
两个都带 `verticalScroll` —— 第一个吃掉全部高度，第二个被挤成 0，于是「点了显示答案什么都没有」。
修法：翻面前只渲染问题面、翻面后只渲染答案面（与复习页一致，也只有一个滚动区）。
教训：`verticalScroll` 只能有一个可测量高度的父容器，不能并列。

### 坑三：正则里的字面 `}` 在 Android 上会崩

CSS 规则匹配用了 `([^{}]+)\{([^}]*)}`，JVM 的 `java.util.regex` 接受，但 Android 的 ICU 正则抛
`PatternSyntaxException: Syntax error near index 22`，release 包点开卡片直接闪退。
修法是把结尾的 `}` 也转义（`\}`）。教训：HTML/CSS 相关的正则不能只在 JVM 单测里跑，
必须在设备上真开一次卡片；现在的单测仍跑不到 ICU，所以这条只能靠模拟器验收兜住。

## HTML 实体

`&nbsp;` / `&amp;` / `&lt;` / `&gt;` / 数字实体在解析后的文本节点里统一解码（`MiniHtml.decodeEntities`）。
此前模板里的 `&nbsp;` 会原样显示成 5 个字符，答案里出现「pig.&nbsp; 猪」；现在显示为正常空格。

## 顺序与 TTS（2026-11-18 修复）

- 块内子节点按文档顺序处理：文字 → 子块/图片/音频 → 后续文字；不会再把块后的文字
  合并到块前。JVM 用例 `mixedTextAndBlockKeepsDocumentOrder`、`imageStaysBetweenSurroundingText`
  覆盖。
- `[anki:tts]...[/anki:tts]` 去掉标签、保留内部文字；一期不做语音合成，至少不再显示字面标签。

## 真机验证

- InkPad X（Android 8.1、1200×1600、212dpi）：26sp 下正文、列表、引用块均无裁切；
- 带图片卡显示黑框测试图（按比例、最大 360dp 高），带音频卡显示 48dp ▶ 且能出声；
- 混排/实体/TTS 的 JVM 用例在真机安装前已通过；真机未发现渲染顺序问题。
- 截图见 [device-inkpad-x.md](device-inkpad-x.md)。

## 已知限制

1. 表格按块级行渲染，不做网格对齐；合并单元格、`colspan` 忽略。
2. **所有底色都不画**（行内标签、块级浅色底一律忽略），只有边框与分割线保留。
3. 浮动/flex 布局退化为顺序排列：像 E-ink-Dict 的 `.card-header`
   （`justify-content: space-between`）会把「牌组名」和「Vocabulary/Definition」拆成两行，
   而不是左右对齐。
4. `<script>` 一律丢弃，依赖 JS 的交互（如 `toggleTrans()` 切换中英对照）不生效。
5. 自定义字体（`@font-face`）不支持，统一用系统字体。
6. 巨长卡片（>5000 字）未压测，解析在首次渲染时做一次并缓存。

## LaTeX 公式：已有图片与缺图降级（T039）

实测：2026-12-30，AVD `milenote`（API 34，1080×2400），`FeatureBackendTest.renderCardExtractsLatexAndMapsFormulaSource`；
`LatexSupportTest`（JVM）。真机尚未复测。

流程：

1. `AnkiRepository.renderCardInBackend` 拿到 `RenderExistingCard` 的问题/答案 HTML 后，分别调用
   `CardRenderingService.ExtractLatex(text, svg=response.latex_svg, expand_clozes=false)`。
2. 后端把 `[latex]…[/latex]`、`[$]…[/$]`、`[$$]…[/$$]` 替换为 `<img src="latex-<sha1>.png|svg">`，
   并返回 `filename → latex_body` 清单；`RenderedCard.latexSources` / `ReviewCard.latexSources`
   把清单带到复习页与卡片浏览页（同时登记 png↔svg 的互换名，见 `data/LatexSupport.kt`）。
3. `MediaImage` 先找 `collection.media` 里的同名文件（png 找不到时再试同 hash 的另一扩展名）；
   找到 PNG 就按既有图片解码显示；文件缺失时对公式图片**不显示「缺图」**，改为：
   - 等宽字体显示公式源码（`latexSources` 中按文件名/互换名查 `latex_body`）；
   - 下方 14sp 标注「公式未渲染」（中/英/繁三语）。
4. 文件名不符合 `latex-<hex>.png|svg` 的普通图片仍走原有「（缺图：名字） / 无法解码」文案。

已验证：

- 手工种入 `x^2`（media 有 `latex-<sha1(x^2)>.png`，内容为可解码的公式图片）与 `z^3`（无媒体）两张笔记：
  26sp 复习页第一张正常显示公式图片；第二张显示 `z^3`（等宽）+「公式未渲染」，没有「缺图」。
- rslib instrumentation：`[latex]x^2 + y^2[/latex]` 的渲染 HTML 包含
  `latex-<sha1>.png` 且不再含 `[latex]`；`latexSources` 同时含 png 与 svg 两个 key、源码为 `x^2 + y^2`。

**已知限制（按任务要求记录）**：

- 行内公式（`[$]…[/$]`）当前按块级图片显示，不参与行内文字基线排版；这是 T039 的明确限制，
  行内排版可行性由 T040 spike 验证。
- 当前图片解码器（`BitmapFactory`）只能解码位图。若牌组只提供 `.svg` 公式文件，会走源码降级并标注
  「公式未渲染」，不误报缺图；SVG 栅格化/本地渲染依赖后续可行性任务，T039 不引入新依赖。
- `ExtractLatex` 失败时保留原 HTML（公式占位会按普通文本显示），不让整张卡渲染失败。
