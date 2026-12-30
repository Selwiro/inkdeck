package ink.inkdeck.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** T034：撤销评分时本轮小结计数回退。 */
class ReviewSummaryTest {

    private val base = ReviewSummary(again = 2, hard = 3, good = 4, easy = 1)

    @Test
    fun withoutRevertsOnlyTheChosenRating() {
        assertEquals(ReviewSummary(1, 3, 4, 1), base.without(Rating.AGAIN))
        assertEquals(ReviewSummary(2, 2, 4, 1), base.without(Rating.HARD))
        assertEquals(ReviewSummary(2, 3, 3, 1), base.without(Rating.GOOD))
        assertEquals(ReviewSummary(2, 3, 4, 0), base.without(Rating.EASY))
        // 总分同步减一
        Rating.entries.forEach { rating ->
            assertEquals(base.total - 1, base.without(rating).total)
        }
    }

    @Test
    fun withoutNeverProducesNegativeCounts() {
        val empty = ReviewSummary(0, 0, 0, 0)
        Rating.entries.forEach { rating ->
            assertEquals(empty, empty.without(rating))
        }
    }
}
