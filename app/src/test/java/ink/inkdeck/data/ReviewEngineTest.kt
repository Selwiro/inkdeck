package ink.inkdeck.data

import ink.inkdeck.rslib.RslibException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** T046：复习写路径与页面解耦后的状态机回归。 */
class ReviewEngineTest {

    private class FakeData : ReviewDataSource {
        val queues = ArrayDeque<Result<ReviewQueue>>()
        var commitResult: Result<String> = Result.success("1 天")
        var commitGate: CompletableDeferred<Unit>? = null
        var undoResult: Result<Unit> = Result.success(Unit)
        var hasUndo = true
        var timing: SchedulingTiming? = SchedulingTiming(daysElapsed = 0, nextDayAt = 1_000_000L)
        val commits = mutableListOf<Pair<Long, Rating>>()
        var suspendCount = 0
        var buryCount = 0
        var undoCount = 0

        override suspend fun reviewQueue(limit: Int, deckId: Long?): ReviewQueue =
            queues.removeFirstOrNull()?.getOrThrow()
                ?: error("test queue exhausted")

        override suspend fun commitAnswer(
            card: ReviewCard,
            rating: Rating,
            millisecondsTaken: Long,
        ): String {
            commitGate?.await()
            val result = commitResult.getOrThrow()
            commits += card.cardId to rating
            return result
        }

        override suspend fun suspendCard(cardId: Long) {
            suspendCount++
        }

        override suspend fun buryCard(cardId: Long, noteId: Long, burySiblings: Boolean): Boolean {
            buryCount++
            return true
        }

        override suspend fun undo() {
            undoCount++
            undoResult.getOrThrow()
        }

        override suspend fun hasUndoHistory(): Boolean = hasUndo

        override suspend fun schedulingTiming(): SchedulingTiming? = timing

        override suspend fun prefetchNext() = Unit

        override suspend fun setCardFlag(cardId: Long, flag: Int) {
            flagCalls += cardId to flag
        }

        val flagCalls = mutableListOf<Pair<Long, Int>>()
    }

    private class FakeSession : ReviewSession {
        private var current = ReviewSummary(0, 0, 0, 0)
        private var deck: String? = null
        private var day: String? = null
        private val undo = ArrayDeque<ReviewUndoEntry>()
        var beginCalls = 0

        override fun summary(): ReviewSummary = current

        override fun begin(deckFullName: String, dayKey: String): ReviewSummary {
            beginCalls++
            if (deck != deckFullName || day != dayKey) {
                current = ReviewSummary(0, 0, 0, 0)
                undo.clear()
                deck = deckFullName
                day = dayKey
            }
            return current
        }

        override fun record(rating: Rating): ReviewSummary {
            current = when (rating) {
                Rating.AGAIN -> current.copy(again = current.again + 1)
                Rating.HARD -> current.copy(hard = current.hard + 1)
                Rating.GOOD -> current.copy(good = current.good + 1)
                Rating.EASY -> current.copy(easy = current.easy + 1)
            }
            return current
        }

        override fun revertRating(rating: Rating): ReviewSummary {
            current = current.without(rating)
            return current
        }

        override fun pushUndo(entry: ReviewUndoEntry) {
            undo.addLast(entry)
        }

        override fun peekUndo(): ReviewUndoEntry? = undo.lastOrNull()

        override fun popUndo(): ReviewUndoEntry? = undo.removeLastOrNull()

        override fun canUndo(): Boolean = undo.isNotEmpty()

        override fun clearUndo() {
            undo.clear()
        }

        val undoSize: Int get() = undo.size
    }

    private fun card(id: Long, broken: Boolean = false) = ReviewCard(
        cardId = id,
        noteId = id * 10,
        queue = "NEW",
        questionHtml = "q$id",
        answerHtml = "a$id",
        css = "",
        questionImages = emptyList(),
        answerImages = emptyList(),
        questionSounds = emptyList(),
        answerSounds = emptyList(),
        statesBytes = ByteArray(0),
        ratingLabels = listOf("1m", "5m", "10m", "4d"),
        broken = broken,
    )

    private fun queue(vararg ids: Long, broken: Boolean = false) = ReviewQueue(
        cards = ids.map { card(it, broken) },
        newCount = ids.size,
        learningCount = 0,
        reviewCount = 0,
    )

    private fun deck(id: Long = 1) = DeckNode(
        id = id,
        name = "Deck$id",
        fullName = "Deck$id",
        level = 0,
        newCount = 0,
        learnCount = 0,
        reviewCount = 0,
        totalInDeck = 0,
        children = emptyList(),
    )

    private fun engine(data: FakeData, session: FakeSession): ReviewEngine =
        ReviewEngine(
            data = data,
            session = session,
            scope = CoroutineScope(Dispatchers.Unconfined),
            clock = { 1_000L },
            fallbackDayKey = { "fallback" },
        )

    @Test
    fun ratingRecordsSummaryAndUndoWhenNextLoadFails() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1)))
        data.queues.addLast(Result.failure(IllegalStateException("next failed")))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        assertTrue(engine.state is ReviewUiState.Showing)
        engine.showAnswer()
        engine.rate(Rating.GOOD)

        assertEquals(1, session.summary().good)
        assertEquals(1, session.undoSize)
        assertEquals(1, data.commits.size)
        val state = engine.state
        assertTrue(state is ReviewUiState.Failed)
        assertTrue((state as ReviewUiState.Failed).committed)
        assertTrue(state.message.contains("next failed"))
    }

    @Test
    fun doubleRateWhileSubmittingOnlyCommitsOnce() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1)))
        data.queues.addLast(Result.success(queue(2)))
        val gate = CompletableDeferred<Unit>()
        data.commitGate = gate
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.showAnswer()
        engine.rate(Rating.GOOD)
        assertTrue((engine.state as ReviewUiState.Showing).submitting)
        engine.rate(Rating.HARD)
        assertEquals(0, data.commits.size)

        gate.complete(Unit)
        assertEquals(1, data.commits.size)
        assertEquals(1, session.summary().good)
        val next = engine.state as ReviewUiState.Showing
        assertEquals(2L, next.card.cardId)
        assertFalse(next.submitting)
    }

    @Test
    fun dayRolloverResetsSummaryBeforeRecording() {
        val data = FakeData()
        data.timing = SchedulingTiming(daysElapsed = 0, nextDayAt = 100L)
        data.queues.addLast(Result.success(queue(1)))
        data.queues.addLast(Result.success(queue(2)))
        data.queues.addLast(Result.success(queue(3)))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.showAnswer()
        engine.rate(Rating.GOOD)
        assertEquals(1, session.summary().good)

        data.timing = SchedulingTiming(daysElapsed = 1, nextDayAt = 200L)
        engine.showAnswer()
        engine.rate(Rating.GOOD)

        assertEquals(1, session.summary().good)
        assertEquals(1, session.undoSize)
        assertEquals(2, data.commits.size)
    }

    @Test
    fun undoRevertsSummaryAndRestoresTheCard() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1)))
        data.queues.addLast(Result.success(queue(2)))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.showAnswer()
        engine.rate(Rating.GOOD)
        engine.undo()

        assertEquals(0, session.summary().total)
        assertEquals(1, data.undoCount)
        val state = engine.state as ReviewUiState.Showing
        assertEquals(1L, state.card.cardId)
        assertTrue(state.answerShown)
        assertFalse(state.submitting)
        assertFalse(engine.canUndo)
    }

    @Test
    fun commitFailureDoesNotRecordSummary() {
        val data = FakeData()
        data.commitResult = Result.failure(IllegalStateException("db failed"))
        data.queues.addLast(Result.success(queue(1)))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.showAnswer()
        engine.rate(Rating.GOOD)

        val state = engine.state as ReviewUiState.Failed
        assertFalse(state.committed)
        assertTrue(state.message.contains("db failed"))
        assertEquals(0, session.summary().total)
        assertEquals(0, session.undoSize)
        assertEquals(0, data.commits.size)
    }

    @Test
    fun brokenCardRequiresExplicitSuspendAndIsUndoable() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1, broken = true)))
        data.queues.addLast(Result.success(queue()))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.rate(Rating.GOOD)
        assertEquals(0, data.commits.size)
        engine.showAnswer()
        assertFalse((engine.state as ReviewUiState.Showing).answerShown)

        engine.skipBroken()
        assertEquals(1, data.suspendCount)
        assertEquals(1, session.undoSize)
        assertTrue(engine.state is ReviewUiState.Finished)
    }

    @Test
    fun undoEmptyFromBackendClearsLocalHistory() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1)))
        data.queues.addLast(Result.success(queue(2)))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.showAnswer()
        engine.rate(Rating.GOOD)
        data.undoResult = Result.failure(
            RslibException("UNDO_EMPTY: nothing to undo", RslibException.Kind.UNDO_EMPTY),
        )
        engine.undo()

        assertEquals(0, session.undoSize)
        assertFalse(engine.canUndo)
        assertTrue(engine.state is ReviewUiState.Failed)
    }

    @Test
    fun switchingDeckDuringCommitDoesNotLeakSummaryIntoNewDeck() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1)))
        data.queues.addLast(Result.success(queue(2)))
        data.queues.addLast(Result.success(queue(3)))
        val gate = CompletableDeferred<Unit>()
        data.commitGate = gate
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck(1))
        engine.showAnswer()
        engine.rate(Rating.GOOD)
        // 提交仍在途时切换到另一个牌组；等旧提交结束后再初始化新牌组。
        engine.start(deck(2))
        gate.complete(Unit)

        val state = engine.state as ReviewUiState.Showing
        // 旧牌组的下一张加载被新代次丢弃，新牌组消费队列里的下一项。
        assertEquals(2L, state.card.cardId)
        assertEquals(0, session.summary().total)
        assertEquals(1, data.commits.size)
    }

    @Test
    fun togglingFlagDoesNotTouchSummaryOrUndoStack() {
        val data = FakeData()
        data.queues.addLast(Result.success(queue(1)))
        val session = FakeSession()
        val engine = engine(data, session)

        engine.start(deck())
        engine.showAnswer()
        engine.toggleFlag()

        assertEquals(listOf(1L to 1), data.flagCalls)
        assertEquals(1, (engine.state as ReviewUiState.Showing).card.flags)
        assertEquals(0, session.summary().total)
        assertEquals(1, session.undoSize)

        engine.toggleFlag()
        assertEquals(listOf(1L to 1, 1L to 0), data.flagCalls)
        assertEquals(0, (engine.state as ReviewUiState.Showing).card.flags)
        assertEquals(2, session.undoSize)
    }
}
