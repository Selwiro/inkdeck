package ink.inkdeck.data

/** 检索结果里的一行：卡片 id、牌组名、首字段纯文本预览与暂停状态。 */
data class SearchCardRow(
    val cardId: Long,
    val noteId: Long,
    val deckId: Long,
    val deckName: String,
    val preview: String,
    val suspended: Boolean,
)

/** 一页检索结果。界面只持有当前页，不保留全量结果。 */
data class SearchPage(
    val rows: List<SearchCardRow>,
    val page: Int,
    val pageCount: Int,
    val total: Int,
)

/** 后端卡片/笔记读出的原始字段；映射函数保持纯 JVM 可测。 */
data class SearchRawCard(
    val cardId: Long,
    val noteId: Long,
    val deckId: Long,
    val suspended: Boolean,
    val firstFieldHtml: String,
)

/** 分页窗口（按总数计算）：页码夹到有效范围，from 为 0 起始偏移。 */
data class SearchWindow(val page: Int, val pageCount: Int, val from: Int, val to: Int)

object SearchSupport {
    /** Anki/rslib 原生搜索语法；界面只给常用提示，不自己实现语法。 */
    const val PRESET_SUSPENDED = "is:suspended"
    const val PRESET_LEECH = "tag:leech"
    const val PRESET_FLAGGED = "flag:1"

    fun normalizeQuery(input: String): String = input.trim()

    /** 结果页是否提供「暂停卡片恢复」入口。 */
    fun isSuspendedQuery(query: String): Boolean =
        query.contains("is:suspended", ignoreCase = true)

    fun window(total: Int, page: Int, pageSize: Int): SearchWindow {
        val size = pageSize.coerceAtLeast(1)
        val pageCount = if (total <= 0) 0 else (total + size - 1) / size
        val safePage = page.coerceIn(1, maxOf(1, pageCount))
        val from = if (total <= 0) 0 else (safePage - 1) * size
        val to = if (total <= 0) 0 else minOf(total, from + size)
        return SearchWindow(safePage, pageCount, from, to)
    }
}

object SearchCardsMapper {
    fun toRows(raw: List<SearchRawCard>, deckNames: Map<Long, String>): List<SearchCardRow> =
        raw.map { card ->
            SearchCardRow(
                cardId = card.cardId,
                noteId = card.noteId,
                deckId = card.deckId,
                deckName = deckNames[card.deckId].orEmpty(),
                preview = htmlToPreview(card.firstFieldHtml, 120).ifBlank { SuspendedCards.EMPTY_FIELD },
                suspended = card.suspended,
            )
        }
}
