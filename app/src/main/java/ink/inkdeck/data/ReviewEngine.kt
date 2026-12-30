package ink.inkdeck.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ink.inkdeck.rslib.RslibException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import java.time.LocalDate

/** rslib 的调度日信息；[nextDayAt] 是下一次切日的 epoch 秒。 */
data class SchedulingTiming(
    val daysElapsed: Int,
    val nextDayAt: Long,
)

/** 复习页面需要的数据能力；AnkiRepository 通过适配器实现，测试可替换为内存 fake。 */
interface ReviewDataSource {
    suspend fun reviewQueue(limit: Int, deckId: Long?): ReviewQueue
    suspend fun commitAnswer(card: ReviewCard, rating: Rating, millisecondsTaken: Long): String
    suspend fun suspendCard(cardId: Long)
    suspend fun buryCard(cardId: Long, noteId: Long, burySiblings: Boolean): Boolean
    suspend fun undo()
    suspend fun hasUndoHistory(): Boolean
    suspend fun schedulingTiming(): SchedulingTiming?
    suspend fun prefetchNext()
    suspend fun setCardFlag(cardId: Long, flag: Int)
}

/** 本轮小结与 undo 快照的持久化能力。 */
interface ReviewSession {
    fun summary(): ReviewSummary
    fun begin(deckFullName: String, dayKey: String): ReviewSummary
    fun record(rating: Rating): ReviewSummary
    fun revertRating(rating: Rating): ReviewSummary
    fun pushUndo(entry: ReviewUndoEntry)
    fun peekUndo(): ReviewUndoEntry?
    fun popUndo(): ReviewUndoEntry?
    fun canUndo(): Boolean
    fun clearUndo()
}

/** 学习页状态。Failed.committed 表示写库已成功，只是下一张加载失败。 */
sealed interface ReviewUiState {
    data object Loading : ReviewUiState
    data class Showing(
        val card: ReviewCard,
        val counts: ReviewQueue,
        val answerShown: Boolean,
        val submitting: Boolean = false,
    ) : ReviewUiState
    data class Finished(val summary: ReviewSummary) : ReviewUiState
    data class Failed(val message: String, val committed: Boolean = false) : ReviewUiState
}

/**
 * 进程级复习状态机。
 *
 * 所有写库动作都在 [scope] 上执行，不随页面销毁/旋转取消；页面只读 [state]。
 * 本地 undo 栈、小结与后端调用都在同一个串行区内更新，避免「已写库但界面没记」。
 * 小结以 rslib 的 [SchedulingTiming.nextDayAt] 为日界；取不到时退回本地自然日。
 */
class ReviewEngine(
    private val data: ReviewDataSource,
    private val session: ReviewSession,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fallbackDayKey: () -> String = { LocalDate.now().toString() },
) {
    var state by mutableStateOf<ReviewUiState>(ReviewUiState.Loading)
        private set
    var summary by mutableStateOf(session.summary())
        private set
    var canUndo by mutableStateOf(session.canUndo())
        private set

    private var activeDeck: DeckNode? = null
    private var dayKey: String? = null
    private var shownAt: Long = 0L
    private var generation = 0
    private val mutex = Mutex()

    /**
     * 进入学习页。同一牌组已有卡片时直接恢复，不重复取队列（也避免打断在途提交）；
     * 换牌组、结束页或失败页重新进入时按当前调度日初始化本轮并取第一张。
     */
    fun start(deck: DeckNode) {
        if (activeDeck?.id == deck.id && state is ReviewUiState.Showing) return
        val token = ++generation
        state = ReviewUiState.Loading
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                // 在串行区内切换牌组：若上一牌组还有提交在途，先让它把小结/undo 记到原牌组。
                activeDeck = deck
                val key = dayKeyNow()
                dayKey = key
                summary = session.begin(deck.fullName, key)
                canUndo = session.canUndo()
                calibrateUndo()
                loadNextLocked(token, deck.id, committed = false)
            }
        }
    }

    fun showAnswer() {
        val current = state as? ReviewUiState.Showing ?: return
        if (current.card.broken || current.submitting || current.answerShown) return
        state = current.copy(answerShown = true)
    }

    /** 标记/取消难卡；不写评分记录，但会压入本地 undo 快照以匹配后端 SetFlag 的 undo 条目。 */
    fun toggleFlag() {
        val current = state as? ReviewUiState.Showing ?: return
        if (current.submitting || current.card.broken || !current.answerShown) return
        val token = generation
        val newFlag = if (current.card.flags == 1) 0 else 1
        state = current.copy(submitting = true)
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                try {
                    data.setCardFlag(current.card.cardId, newFlag)
                    if (token == generation) {
                        session.pushUndo(
                            ReviewUndoEntry(current.card, current.counts, rating = null),
                        )
                        canUndo = true
                        val latest = state as? ReviewUiState.Showing
                        if (latest != null && latest.card.cardId == current.card.cardId) {
                            state = latest.copy(
                                card = latest.card.copy(flags = newFlag),
                                submitting = false,
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (token == generation) {
                        state = ReviewUiState.Failed(
                            error.message ?: error::class.simpleName.orEmpty(),
                            committed = false,
                        )
                    }
                }
            }
        }
    }

    fun rate(rating: Rating) {
        val current = state as? ReviewUiState.Showing ?: return
        if (current.submitting || current.card.broken) return
        val token = generation
        val elapsed = (clock() - shownAt).coerceAtLeast(0)
        state = current.copy(submitting = true)
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                try {
                    syncDay()
                    data.commitAnswer(current.card, rating, elapsed)
                    syncDay()
                    session.pushUndo(ReviewUndoEntry(current.card, current.counts, rating))
                    canUndo = true
                    summary = session.record(rating)
                    val deckId = activeDeck?.id ?: return@withLock
                    loadNextLocked(token, deckId, committed = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (token == generation) {
                        state = ReviewUiState.Failed(
                            error.message ?: error::class.simpleName.orEmpty(),
                            committed = false,
                        )
                    }
                }
            }
        }
    }

    /** 空卡不能评分：只有用户明确点按「暂停并跳过」才会写库。 */
    fun skipBroken() {
        val current = state as? ReviewUiState.Showing ?: return
        if (current.submitting || !current.card.broken) return
        val token = generation
        state = current.copy(submitting = true)
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                try {
                    syncDay()
                    data.suspendCard(current.card.cardId)
                    session.pushUndo(ReviewUndoEntry(current.card, current.counts, rating = null))
                    canUndo = true
                    val deckId = activeDeck?.id ?: return@withLock
                    loadNextLocked(token, deckId, committed = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (token == generation) {
                        state = ReviewUiState.Failed(
                            error.message ?: error::class.simpleName.orEmpty(),
                            committed = false,
                        )
                    }
                }
            }
        }
    }

    fun bury(siblings: Boolean) {
        val current = state as? ReviewUiState.Showing ?: return
        if (current.submitting || current.card.broken || !current.answerShown) return
        val token = generation
        state = current.copy(submitting = true)
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                try {
                    syncDay()
                    val changed = data.buryCard(current.card.cardId, current.card.noteId, siblings)
                    if (changed) {
                        session.pushUndo(ReviewUndoEntry(current.card, current.counts, rating = null))
                        canUndo = true
                    }
                    val deckId = activeDeck?.id ?: return@withLock
                    loadNextLocked(token, deckId, committed = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (token == generation) {
                        state = ReviewUiState.Failed(
                            error.message ?: error::class.simpleName.orEmpty(),
                            committed = false,
                        )
                    }
                }
            }
        }
    }

    fun undo() {
        val current = state
        val showing = current as? ReviewUiState.Showing
        if (showing?.submitting == true) return
        val token = generation
        if (showing != null) state = showing.copy(submitting = true)
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                try {
                    syncDay()
                    val entry = session.peekUndo()
                    if (entry == null) {
                        canUndo = false
                        if (state is ReviewUiState.Showing) {
                            state = (state as ReviewUiState.Showing).copy(submitting = false)
                        }
                        return@withLock
                    }
                    data.undo()
                    session.popUndo()
                    entry.rating?.let { summary = session.revertRating(it) }
                    calibrateUndo()
                    shownAt = clock()
                    state = ReviewUiState.Showing(
                        card = entry.card,
                        counts = entry.counts,
                        answerShown = true,
                        submitting = false,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    if (error is RslibException && error.kind == RslibException.Kind.UNDO_EMPTY) {
                        session.clearUndo()
                        canUndo = false
                    }
                    if (token == generation) {
                        state = ReviewUiState.Failed(
                            error.message ?: error::class.simpleName.orEmpty(),
                            committed = false,
                        )
                    }
                }
            }
        }
    }

    fun retry() {
        if (state !is ReviewUiState.Failed) return
        val token = generation
        val deckId = activeDeck?.id ?: return
        scope.launch {
            mutex.withLock {
                if (token != generation) return@withLock
                syncDay()
                loadNextLocked(token, deckId, committed = false)
            }
        }
    }

    /** 集合被整体替换（恢复备份）后清空页面状态与本地 undo。 */
    fun reset() {
        generation++
        activeDeck = null
        dayKey = null
        state = ReviewUiState.Loading
        session.clearUndo()
        canUndo = false
        summary = session.summary()
    }

    private suspend fun loadNextLocked(token: Int, deckId: Long, committed: Boolean) {
        if (token != generation) return
        if (!committed) state = ReviewUiState.Loading
        val queue = try {
            data.reviewQueue(limit = 1, deckId = deckId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (token == generation) {
                state = ReviewUiState.Failed(
                    error.message ?: error::class.simpleName.orEmpty(),
                    committed = committed,
                )
            }
            return
        }
        if (token != generation) return
        if (queue.isEmpty) {
            state = ReviewUiState.Finished(summary)
        } else {
            shownAt = clock()
            state = ReviewUiState.Showing(
                card = queue.cards.first(),
                counts = queue,
                answerShown = false,
                submitting = false,
            )
            // 后台渲染队列里的下一张；不改变调度，也不阻塞当前卡片操作。
            scope.launch { runCatching { data.prefetchNext() } }
        }
    }

    /** 切日时重置小结并清空旧日 undo；在写库前后各核对一次，覆盖停在学习页跨天。 */
    private suspend fun syncDay() {
        val deck = activeDeck ?: return
        val key = dayKeyNow()
        if (key != dayKey) {
            dayKey = key
            summary = session.begin(deck.fullName, key)
            canUndo = session.canUndo()
        }
    }

    private suspend fun dayKeyNow(): String {
        val timing = try {
            data.schedulingTiming()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        return timing?.nextDayAt?.takeIf { it > 0 }?.toString() ?: fallbackDayKey()
    }

    /** 后端 undo 栈为空时清掉本地历史，避免下次撤销回退到别的操作。 */
    private suspend fun calibrateUndo() {
        if (!session.canUndo()) {
            canUndo = false
            return
        }
        val backendHas = try {
            data.hasUndoHistory()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (backendHas == false) {
            session.clearUndo()
            canUndo = false
        } else {
            canUndo = true
        }
    }
}

/** 把 AnkiRepository 适配成 ReviewDataSource；写库与读队列分开。 */
class RepositoryReviewDataSource(private val repository: AnkiRepository) : ReviewDataSource {
    override suspend fun reviewQueue(limit: Int, deckId: Long?): ReviewQueue =
        repository.reviewQueue(limit = limit, deckId = deckId)

    override suspend fun commitAnswer(
        card: ReviewCard,
        rating: Rating,
        millisecondsTaken: Long,
    ): String = repository.answerCardOnly(card, rating, millisecondsTaken)

    override suspend fun suspendCard(cardId: Long) = repository.suspendCard(cardId)

    override suspend fun buryCard(cardId: Long, noteId: Long, burySiblings: Boolean): Boolean =
        repository.buryCard(cardId, noteId, burySiblings)

    override suspend fun undo() = repository.undo()

    override suspend fun hasUndoHistory(): Boolean = repository.hasUndoHistory()

    override suspend fun schedulingTiming(): SchedulingTiming? = repository.schedulingTiming()

    override suspend fun prefetchNext() = repository.prefetchNextCard()

    override suspend fun setCardFlag(cardId: Long, flag: Int) =
        repository.setCardFlag(cardId, flag)
}
