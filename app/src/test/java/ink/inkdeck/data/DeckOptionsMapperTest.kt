package ink.inkdeck.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** T038：DeckConfig protobuf 字段 → 只读展示模型的映射。 */
class DeckOptionsMapperTest {

    private val raw = DeckConfigRaw(
        newPerDay = 20,
        reviewsPerDay = 200,
        learnSteps = listOf(1f, 10f),
        relearnSteps = listOf(10f),
        graduatingGoodDays = 1,
        graduatingEasyDays = 4,
        maximumIntervalDays = 36_500,
        leechThreshold = 8,
        leechActionName = "LEECH_ACTION_SUSPEND",
    )

    @Test
    fun mapsAllDisplayFieldsFromConfig() {
        val options = DeckOptionsMapper.map("English::Charlotte's Web", raw, fsrs = false)

        assertEquals("English::Charlotte's Web", options.deckName)
        assertEquals(DeckScheduler.SM2, options.scheduler)
        assertEquals(20, options.newPerDay)
        assertEquals(200, options.reviewsPerDay)
        assertEquals(listOf(1f, 10f), options.learnSteps)
        assertEquals(listOf(10f), options.relearnSteps)
        assertEquals(1, options.graduatingGoodDays)
        assertEquals(4, options.graduatingEasyDays)
        assertEquals(36_500, options.maximumIntervalDays)
        assertEquals(8, options.leechThreshold)
        assertEquals(LeechAction.SUSPEND, options.leechAction)
        assertNull(options.error)
    }

    @Test
    fun fsrsFlagChoosesScheduler() {
        assertEquals(DeckScheduler.FSRS, DeckOptionsMapper.map("D", raw, fsrs = true).scheduler)
        assertEquals(DeckScheduler.SM2, DeckOptionsMapper.map("D", raw, fsrs = false).scheduler)
        assertNull(DeckOptionsMapper.map("D", raw, fsrs = null).scheduler)
    }

    @Test
    fun leechActionEnumsMapAndUnknownBecomesPlaceholder() {
        assertEquals(LeechAction.SUSPEND, DeckOptionsMapper.parseLeechAction("LEECH_ACTION_SUSPEND"))
        assertEquals(LeechAction.TAG_ONLY, DeckOptionsMapper.parseLeechAction("LEECH_ACTION_TAG_ONLY"))
        assertEquals(LeechAction.TAG_ONLY, DeckOptionsMapper.parseLeechAction("TAG_ONLY"))
        assertNull(DeckOptionsMapper.parseLeechAction("SOMETHING_ELSE"))
        assertNull(DeckOptionsMapper.parseLeechAction(null))
    }

    @Test
    fun missingConfigKeepsAllPlaceholdersAndError() {
        val options = DeckOptionsMapper.map("Deck", raw = null, fsrs = true, error = "backend down")

        assertEquals(DeckScheduler.FSRS, options.scheduler)
        assertNull(options.newPerDay)
        assertNull(options.reviewsPerDay)
        assertNull(options.learnSteps)
        assertNull(options.relearnSteps)
        assertNull(options.graduatingGoodDays)
        assertNull(options.graduatingEasyDays)
        assertNull(options.maximumIntervalDays)
        assertNull(options.leechThreshold)
        assertNull(options.leechAction)
        assertEquals("backend down", options.error)
    }

    @Test
    fun absentConfigFieldsBecomeNullsNotZeroes() {
        val options = DeckOptionsMapper.map("Deck", DeckConfigRaw(), fsrs = false)
        assertNull(options.newPerDay)
        assertNull(options.maximumIntervalDays)
        assertNull(options.leechThreshold)
        assertEquals(DeckScheduler.SM2, options.scheduler)
    }

    @Test
    fun formatStepsUsesCompactNumbers() {
        assertEquals("1 · 10", DeckOptionsMapper.formatSteps(listOf(1f, 10f)))
        assertEquals("0.5 · 1.25", DeckOptionsMapper.formatSteps(listOf(0.5f, 1.25f)))
        assertEquals("10", DeckOptionsMapper.formatSteps(listOf(10f)))
        assertNull(DeckOptionsMapper.formatSteps(null))
        assertNull(DeckOptionsMapper.formatSteps(emptyList()))
    }
}
