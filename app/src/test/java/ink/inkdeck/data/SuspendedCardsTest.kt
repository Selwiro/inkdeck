package ink.inkdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** T035：暂停卡片查询映射与分页。 */
class SuspendedCardsTest {

    private val raw = listOf(
        SuspendedRawCard(101, 11, 1, "<b>apple</b> <img src=\"x.png\">"),
        SuspendedRawCard(102, 12, 2, "   "),
        SuspendedRawCard(103, 13, 99, "café &amp; tea"),
    )

    @Test
    fun searchUsesAnkiSuspendedQuery() {
        assertEquals("is:suspended", SuspendedCards.SEARCH)
    }

    @Test
    fun rowsMapDeckNameAndPlainTextPreview() {
        val rows = SuspendedCards.toRows(raw, mapOf(1L to "Default", 2L to "Parent::Child"))

        assertEquals(3, rows.size)
        assertEquals("Default", rows[0].deckName)
        assertEquals("apple", rows[0].preview)
        assertEquals(101L, rows[0].cardId)
        assertEquals("Parent::Child", rows[1].deckName)
        assertEquals(SuspendedCards.EMPTY_FIELD, rows[1].preview)
        // 后端返回了未知牌组 id 时不崩溃，牌组名留空。
        assertEquals("", rows[2].deckName)
        assertEquals("café & tea", rows[2].preview)
    }

    @Test
    fun paginateClampsPageAndReportsTotals() {
        val rows = (1L..13L).map { SuspendedCard(it, it, 1, "Deck", "card $it") }

        val first = SuspendedCards.paginate(rows, page = 1, pageSize = 5)
        assertEquals(3, first.pageCount)
        assertEquals(13, first.total)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), first.cards.map { it.cardId })

        val last = SuspendedCards.paginate(rows, page = 3, pageSize = 5)
        assertEquals(listOf(11L, 12L, 13L), last.cards.map { it.cardId })

        val beyond = SuspendedCards.paginate(rows, page = 99, pageSize = 5)
        assertEquals(3, beyond.page)
        assertEquals(last.cards, beyond.cards)

        val empty = SuspendedCards.paginate(emptyList(), page = 4, pageSize = 5)
        assertEquals(0, empty.pageCount)
        assertEquals(1, empty.page)
        assertEquals(0, empty.total)
        assertTrue(empty.cards.isEmpty())
    }
}
