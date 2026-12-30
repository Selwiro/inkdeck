package ink.inkdeck.data

/** 暂停卡片列表里的一行：牌组名 + 笔记首字段纯文本预览。 */
data class SuspendedCard(
    val cardId: Long,
    val noteId: Long,
    val deckId: Long,
    val deckName: String,
    val preview: String,
)

/** 一页暂停卡片。分页在数据层做，界面只整页替换。 */
data class SuspendedPage(
    val cards: List<SuspendedCard>,
    val page: Int,
    val pageCount: Int,
    val total: Int,
)

/** 从 protobuf 卡片/笔记读出来的原始字段；映射函数保持纯 JVM，便于单测。 */
data class SuspendedRawCard(
    val cardId: Long,
    val noteId: Long,
    val deckId: Long,
    val firstFieldHtml: String,
)

object SuspendedCards {
    /** Anki 搜索语法：只要 queue=Suspended 的卡片（不含 buried）。 */
    const val SEARCH = "is:suspended"

    fun toRows(raw: List<SuspendedRawCard>, deckNames: Map<Long, String>): List<SuspendedCard> =
        raw.map { card ->
            SuspendedCard(
                cardId = card.cardId,
                noteId = card.noteId,
                deckId = card.deckId,
                deckName = deckNames[card.deckId].orEmpty(),
                preview = htmlToPreview(card.firstFieldHtml, 120).ifBlank { EMPTY_FIELD },
            )
        }

    fun paginate(all: List<SuspendedCard>, page: Int, pageSize: Int): SuspendedPage {
        val size = pageSize.coerceAtLeast(1)
        val pageCount = if (all.isEmpty()) 0 else (all.size + size - 1) / size
        val clamped = page.coerceIn(1, maxOf(1, pageCount))
        val slice = all.drop((clamped - 1) * size).take(size)
        return SuspendedPage(slice, clamped, pageCount, all.size)
    }

    const val EMPTY_FIELD = "（空字段）"
}
