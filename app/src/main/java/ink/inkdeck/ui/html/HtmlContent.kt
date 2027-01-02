package ink.inkdeck.ui.html

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.htmlSounds
import ink.inkdeck.ui.AudioReplayBar
import ink.inkdeck.ui.InkOutlineButton
import ink.inkdeck.ui.InkText
import ink.inkdeck.ui.LocalInkBodySize
import ink.inkdeck.ui.LocalInkColors
import ink.inkdeck.ui.MediaImage
import ink.inkdeck.ui.SoundButton
import ink.inkdeck.ui.inkDp
import kotlin.math.ceil

/**
 * 把 [MiniHtml] 解出来的块画到 Compose 上。
 *
 * 墨水屏约束：没有动画、没有渐变；颜色只用来保证对比度（浅色文字压到墨色上），
 * 边框/背景按 CSS 画成纯色块。正文区允许纵向滚动（单层，不与列表嵌套）。
 */
@Composable
fun HtmlContent(
    html: String,
    css: String,
    repository: AnkiRepository,
    bodySizeSp: Float,
    latexSources: Map<String, String> = emptyMap(),
    scrollable: Boolean = true,
    modifier: Modifier = Modifier,
    onLastPage: ((Boolean) -> Unit)? = null,
) {
    val blocks = remember(html, css, bodySizeSp) {
        MiniHtml.render(
            html = html,
            css = css,
            baseSizeSp = bodySizeSp,
            // 模板 CSS 大量使用 px；按用户字号相对 18sp 的比例整体放大，否则字号设置对正文无效。
            scale = bodySizeSp / 18f,
        )
    }
    val ink = LocalInkColors.current.ink
    val soundNames = remember(html) { htmlSounds(html) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        // 重播条与分页条都会随字号缩放（inkDp），预留必须用同一套尺寸，不能写死 60dp；
        // 重播条还要给播放失败时的静态提示留一行的高度，避免状态出现时把分页条挤出去。
        val audioReserve = if (soundNames.isNotEmpty()) {
            inkDp(48.dp) + 8.dp + inkDp(24.dp)
        } else {
            0.dp
        }
        val pagerReserve = inkDp(48.dp) + 8.dp
        val available = heightDp - audioReserve.value - pagerReserve.value - 8f
        val pages = remember(blocks, widthDp, available, bodySizeSp, scrollable) {
            if (!scrollable || !available.isFinite() || available <= 0f) {
                listOf(blocks)
            } else {
                paginateBlocks(blocks, widthDp, available, bodySizeSp)
            }
        }
        var page by remember(blocks, widthDp, available, bodySizeSp) { mutableIntStateOf(0) }
        val safePage = page.coerceIn(0, pages.lastIndex)
        LaunchedEffect(pages.size, safePage) {
            onLastPage?.invoke(safePage >= pages.lastIndex)
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            if (soundNames.isNotEmpty()) {
                AudioReplayBar(repository, soundNames)
            }
            pages.getOrElse(safePage) { emptyList() }.forEach { block ->
                when (block) {
                    is RenderBlock.Paragraph -> ParagraphBlock(block, ink)
                    is RenderBlock.Group -> GroupBlock(block, repository, ink, latexSources)
                    is RenderBlock.Sound -> SoundButton(repository, block.name)
                    is RenderBlock.Image -> MediaImage(repository, block.name, latexSources)
                    RenderBlock.Divider -> DividerBlock(ink)
                }
            }
            if (pages.size > 1) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InkOutlineButton(
                        label = stringResource(R.string.page_prev),
                        onClick = { if (safePage > 0) page = safePage - 1 },
                        modifier = Modifier.weight(1f),
                        textSize = 16.sp,
                        enabled = safePage > 0,
                    )
                    InkText(
                        text = stringResource(R.string.page_of, safePage + 1, pages.size),
                        size = 14.sp,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    InkOutlineButton(
                        label = stringResource(R.string.page_next),
                        onClick = { if (safePage < pages.lastIndex) page = safePage + 1 },
                        modifier = Modifier.weight(1f),
                        textSize = 16.sp,
                        enabled = safePage < pages.lastIndex,
                    )
                }
            }
        }
    }
}

/**
 * 按可用高度估算切页。正文按字符数/字号估算行数，图片按固定最大高度预留；
 * 这是无 WebView 的近似分页，单个超长块仍可能占满一页并溢出。
 */
internal fun paginateBlocks(
    blocks: List<RenderBlock>,
    widthDp: Float,
    heightDp: Float,
    bodySizeSp: Float,
): List<List<RenderBlock>> {
    if (blocks.isEmpty()) return listOf(emptyList())
    val limit = heightDp.coerceAtLeast(120f)
    val units = splitOversizedGroups(blocks, widthDp, limit, bodySizeSp)
    val pages = mutableListOf<MutableList<RenderBlock>>()
    var current = mutableListOf<RenderBlock>()
    var used = 0f
    units.forEach { block ->
        val estimated = estimateBlockHeight(block, widthDp, bodySizeSp)
        if (current.isNotEmpty() && used + estimated > limit) {
            pages += current
            current = mutableListOf()
            used = 0f
        }
        current += block
        used += estimated
    }
    if (current.isNotEmpty()) pages += current
    return pages.ifEmpty { listOf(emptyList()) }
}

/**
 * 单个 Group（例如带边框/内边距的词条容器）比一页还高时，整组放进一页必然溢出。
 * 这里把它的子块按页预算拆成若干同款样式的 Group 片段，使长词条也能逐页读完；
 * 只有单个叶子块仍可能超过一页（既有近似分页的已知限制）。
 */
internal fun splitOversizedGroups(
    blocks: List<RenderBlock>,
    widthDp: Float,
    limit: Float,
    bodySizeSp: Float,
): List<RenderBlock> {
    val out = mutableListOf<RenderBlock>()
    for (block in blocks) {
        if (block !is RenderBlock.Group || estimateBlockHeight(block, widthDp, bodySizeSp) <= limit) {
            out += block
            continue
        }
        val innerWidth = (widthDp - block.style.padding * 2f).coerceAtLeast(120f)
        val overhead = block.style.marginTop + block.style.marginBottom + block.style.padding * 2f + 6f
        val childLimit = (limit - overhead).coerceAtLeast(80f)
        val children = splitOversizedGroups(block.blocks, innerWidth, childLimit, bodySizeSp)
        if (children.isEmpty()) {
            out += block
            continue
        }
        var current = mutableListOf<RenderBlock>()
        var used = 0f
        fun flush() {
            if (current.isNotEmpty()) {
                out += RenderBlock.Group(block.style, current)
                current = mutableListOf()
                used = 0f
            }
        }
        for (child in children) {
            val estimated = estimateBlockHeight(child, innerWidth, bodySizeSp)
            if (current.isNotEmpty() && used + estimated > childLimit) flush()
            current += child
            used += estimated
        }
        flush()
    }
    return out
}

internal fun estimateBlockHeight(block: RenderBlock, widthDp: Float, bodySizeSp: Float): Float = when (block) {
    is RenderBlock.Paragraph -> {
        val fontSize = block.spans.maxOfOrNull { it.style.sizeSp ?: bodySizeSp } ?: bodySizeSp
        val textLength = block.spans.sumOf { it.text.length }.coerceAtLeast(1)
        // 带项目符号的段落左侧还有符号与间距，正文可用宽度要扣掉，否则会少算行数。
        val textWidth = (widthDp - if (block.bullet != null) bodySizeSp + 8f else 0f)
            .coerceAtLeast(60f)
        val charsPerLine = (textWidth / (fontSize * 0.62f)).coerceAtLeast(6f)
        val lines = ceil(textLength / charsPerLine).coerceAtLeast(1f)
        val lineHeight = block.style.lineHeight ?: 1.35f
        lines * fontSize * lineHeight +
            block.style.marginTop + block.style.marginBottom + block.style.padding * 2f + 6f
    }
    is RenderBlock.Group -> {
        val innerWidth = (widthDp - block.style.padding * 2f).coerceAtLeast(120f)
        block.style.marginTop + block.style.marginBottom + block.style.padding * 2f +
            block.blocks.fold(0f) { total, child ->
                total + estimateBlockHeight(child, innerWidth, bodySizeSp)
            }
    }
    is RenderBlock.Image -> 248f
    is RenderBlock.Sound -> 56f
    RenderBlock.Divider -> 26f
}

@Composable
private fun GroupBlock(
    group: RenderBlock.Group,
    repository: AnkiRepository,
    ink: Color,
    latexSources: Map<String, String>,
) {
    val style = group.style
    if (style.dividerTop) DividerBlock(ink)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (style.borderColor != null && style.borderWidth > 0f) {
                    Modifier.border(
                        width = maxOf(style.borderWidth, 1f).dp,
                        color = resolveColor(style.borderColor, ink),
                    )
                } else {
                    Modifier
                },
            )
            .padding(style.padding.dp),
    ) {
        Column {
            group.blocks.forEach { child ->
                when (child) {
                    is RenderBlock.Paragraph -> ParagraphBlock(child, ink)
                    is RenderBlock.Image -> MediaImage(repository, child.name, latexSources)
                    is RenderBlock.Group -> GroupBlock(child, repository, ink, latexSources)
                    is RenderBlock.Sound -> SoundButton(repository, child.name)
                    RenderBlock.Divider -> DividerBlock(ink)
                }
            }
        }
    }
    Spacer(Modifier.height(style.marginBottom.dp))
}

/** `<hr>` / 模板伪元素分隔线：细、浅，避免在墨水屏上压过正文。 */
@Composable
private fun DividerBlock(ink: Color) {
    Spacer(Modifier.height(12.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(ink.copy(alpha = 0.55f)),
    )
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun ParagraphBlock(
    block: RenderBlock.Paragraph,
    ink: Color,
    fillWidth: Boolean = true,
) {
    val style = block.style
    val align = when (style.align) {
        HtmlAlign.START -> androidx.compose.ui.text.style.TextAlign.Start
        HtmlAlign.CENTER -> androidx.compose.ui.text.style.TextAlign.Center
        HtmlAlign.END -> androidx.compose.ui.text.style.TextAlign.End
    }

    Spacer(Modifier.height(style.marginTop.dp))
    if (style.dividerTop) DividerBlock(ink)
    // 卡片一律不画底色（墨水屏上色块只会变成灰带）；只保留边框与分隔线。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (style.borderColor != null && style.borderWidth > 0f) {
                    Modifier.border(
                        width = maxOf(style.borderWidth, 1f).dp,
                        color = resolveColor(style.borderColor, ink),
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = style.padding.dp, vertical = style.padding.dp)
            .padding(start = block.indentDp.dp),
    ) {
        Row {
            if (block.bullet != null) {
                InkText(text = block.bullet, size = 18.sp)
                Spacer(Modifier.width(8.dp))
            }
            val bodySize = LocalInkBodySize.current.value
            val baseSize = block.spans.maxOfOrNull { it.style.sizeSp ?: bodySize } ?: bodySize
            val annotated = buildAnnotated(
                spans = block.spans,
                ink = ink,
                defaultSizeSp = baseSize,
            )
            BasicText(
                text = annotated,
                modifier = if (!fillWidth) Modifier else Modifier.fillMaxWidth(),
                style = TextStyle(
                    color = ink,
                    fontSize = baseSize.sp,
                    lineHeight = (baseSize * (style.lineHeight ?: 1.35f)).sp,
                    textAlign = align,
                ),
            )
        }
    }
    if (style.dividerBottom) DividerBlock(ink)
    Spacer(Modifier.height(style.marginBottom.dp))
}

@Composable
private fun buildAnnotated(
    spans: List<TextSpan>,
    ink: Color,
    defaultSizeSp: Float,
): AnnotatedString =
    buildAnnotatedString {
        spans.forEach { span ->
            val s = span.style
            withStyle(
                SpanStyle(
                    fontWeight = if (s.bold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (s.italic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = when {
                        s.underline && s.strike -> TextDecoration.combine(
                            listOf(TextDecoration.Underline, TextDecoration.LineThrough),
                        )
                        s.underline -> TextDecoration.Underline
                        s.strike -> TextDecoration.LineThrough
                        else -> null
                    },
                    fontSize = (s.sizeSp ?: defaultSizeSp).sp,
                    color = s.color?.let { resolveColor(it, ink) } ?: ink,
                ),
            ) {
                append(span.text)
            }
        }
    }

/** 把 CSS 颜色转成 Compose 颜色；白底上的浅色文字压成墨色，避免"看不见的白字"。 */
private fun resolveColor(raw: String?, ink: Color): Color {
    val parsed = raw?.let(::parseColor) ?: return ink
    val luminance = 0.299f * parsed.red + 0.587f * parsed.green + 0.114f * parsed.blue
    return if (luminance > 0.75f) ink else parsed
}

private fun parseColor(raw: String): Color? = runCatching {
    val normalized = when {
        raw.startsWith("#") -> raw
        raw.equals("black", true) -> "#000000"
        raw.equals("white", true) -> "#FFFFFF"
        raw.equals("red", true) -> "#FF0000"
        raw.equals("blue", true) -> "#0000FF"
        raw.equals("green", true) -> "#008000"
        raw.equals("gray", true) || raw.equals("grey", true) -> "#808080"
        else -> return null
    }
    Color(android.graphics.Color.parseColor(normalized))
}.getOrNull()
