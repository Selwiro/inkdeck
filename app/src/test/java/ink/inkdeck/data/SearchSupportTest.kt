package ink.inkdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T043：搜索分页窗口、查询规范化与结果映射。 */
class SearchSupportTest {

    @Test
    fun normalizesInputAndDetectsSuspendedQueries() {
        assertEquals("deck:Default", SearchSupport.normalizeQuery("  deck:Default  "))
        assertEquals("", SearchSupport.normalizeQuery("   "))
        assertTrue(SearchSupport.isSuspendedQuery("is:suspended"))
        assertTrue(SearchSupport.isSuspendedQuery("deck:Default IS:SUSPENDED tag:leech"))
        assertFalse(SearchSupport.isSuspendedQuery("tag:leech"))
    }

    @Test
    fun windowComputesClampedPagesAndBounds() {
        val first = SearchSupport.window(total = 13, page = 1, pageSize = 5)
        assertEquals(SearchWindow(page = 1, pageCount = 3, from = 0, to = 5), first)

        val last = SearchSupport.window(total = 13, page = 3, pageSize = 5)
        assertEquals(SearchWindow(page = 3, pageCount = 3, from = 10, to = 13), last)

        // 越界页码夹到最后一页；空结果 pageCount=0 且窗口为空。
        assertEquals(3, SearchSupport.window(total = 13, page = 99, pageSize = 5).page)
        val empty = SearchSupport.window(total = 0, page = 4, pageSize = 5)
        assertEquals(SearchWindow(page = 1, pageCount = 0, from = 0, to = 0), empty)
        assertEquals(1, SearchSupport.window(total = 3, page = 0, pageSize = 10).page)
    }

    @Test
    fun mapsRowsWithPlainTextPreviewAndSuspendedFlag() {
        val raw = listOf(
            SearchRawCard(11, 21, 1, false, "<b>apple</b> &amp; pear"),
            SearchRawCard(12, 22, 2, true, "  "),
            SearchRawCard(13, 23, 99, false, "orphan deck"),
        )
        val rows = SearchCardsMapper.toRows(raw, mapOf(1L to "Default", 2L to "Parent::Child"))

        assertEquals("apple & pear", rows[0].preview)
        assertEquals("Default", rows[0].deckName)
        assertFalse(rows[0].suspended)

        assertEquals(SuspendedCards.EMPTY_FIELD, rows[1].preview)
        assertEquals("Parent::Child", rows[1].deckName)
        assertTrue(rows[1].suspended)
        assertEquals(11L, rows[0].cardId)
        assertEquals(21L, rows[0].noteId)

        // 后端返回未知牌组 id 时留空而不是崩溃。
        assertEquals("", rows[2].deckName)
        assertNull(rows.getOrNull(3))
    }
}
