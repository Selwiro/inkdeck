package ink.inkdeck.ui.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 长卡分页的纯 JVM 回归：
 * - 超过一页的 Group（如带边框的例句列表）必须拆成多个同款片段，不能整组塞进一页；
 * - 带项目符号的段落要把符号宽度计入，估算值应高于同宽普通段落；
 * - 短内容仍保持单页。
 */
class HtmlPaginationTest {

    private fun para(text: String, bullet: String? = null) = RenderBlock.Paragraph(
        spans = listOf(TextSpan(text, InlineStyle())),
        style = BlockStyle(lineHeight = 1.35f),
        bullet = bullet,
    )

    @Test
    fun oversizedGroupIsSplitAcrossPages() {
        val longText = "word ".repeat(400)
        val group = RenderBlock.Group(
            style = BlockStyle(borderColor = "#000000", borderWidth = 1f, padding = 4f),
            blocks = List(4) { para(longText) },
        )

        val pages = paginateBlocks(listOf(group), widthDp = 320f, heightDp = 300f, bodySizeSp = 26f)

        assertTrue("超页 Group 应分成多页，实际 ${pages.size}", pages.size >= 2)
        val groupFragments = pages.flatten().filterIsInstance<RenderBlock.Group>()
        assertTrue("每页片段保留边框样式", groupFragments.all { it.style.borderColor == "#000000" })
        assertEquals("四段子块不能丢", 4, groupFragments.sumOf { it.blocks.size })
    }

    @Test
    fun bulletParagraphEstimatesTallerThanPlainParagraph() {
        val text = "x".repeat(200)
        val plain = estimateBlockHeight(para(text), widthDp = 320f, bodySizeSp = 26f)
        val bulleted = estimateBlockHeight(para(text, bullet = "•"), widthDp = 320f, bodySizeSp = 26f)

        assertTrue("带项目符号应估算得更高: plain=$plain bulleted=$bulleted", bulleted > plain)
    }

    @Test
    fun shortContentStaysOnOnePage() {
        val blocks = listOf(para("hog /hɒg/"), para("A hog is a pig."))

        val pages = paginateBlocks(blocks, widthDp = 320f, heightDp = 600f, bodySizeSp = 26f)

        assertEquals(1, pages.size)
    }
}
