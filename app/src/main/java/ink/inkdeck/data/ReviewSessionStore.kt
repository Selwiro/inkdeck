package ink.inkdeck.data

import android.content.Context
import androidx.core.content.edit
import java.time.LocalDate

/**
 * 一次可撤销的学习操作：评分（[rating] 非空）或暂停/搁置（[rating] 为空）。
 * 保存操作前的卡片与队列余量，撤销后据此回到该卡答案面并恢复余量显示。
 */
data class ReviewUndoEntry(
    val card: ReviewCard,
    val counts: ReviewQueue,
    val rating: Rating?,
)

/**
 * 复习会话的本地记录：本轮四档计数。
 *
 * 「恢复到哪张卡」不需要存——评分立即写库，后端队列天然接着上次的位置；
 * 这里只记小结计数，退出再进来还能看到本轮累计。
 */
class ReviewSessionStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("review_session", Context.MODE_PRIVATE)

    /**
     * 撤销历史只在内存里：它与 rslib 的 undo 栈同寿命（关闭/重启后端即清空）。
     * 放在进程级单例里，离开学习页再回来、转屏都还能继续撤销。
     */
    private val undoStack = ArrayDeque<ReviewUndoEntry>()

    fun summary(): ReviewSummary = ReviewSummary(
        again = prefs.getInt(KEY_AGAIN, 0),
        hard = prefs.getInt(KEY_HARD, 0),
        good = prefs.getInt(KEY_GOOD, 0),
        easy = prefs.getInt(KEY_EASY, 0),
    )

    /**
     * 进入某个牌组的学习轮次：牌组变了就清零，同一牌组重进保留本轮累计。
     *
     * 不加这一层的话，从 A 牌组学一半切到 B，B 的小结会带上 A 的次数。
     */
    fun begin(deckFullName: String): ReviewSummary {
        val today = LocalDate.now().toString()
        if (prefs.getString(KEY_DECK, null) != deckFullName ||
            prefs.getString(KEY_DATE, null) != today
        ) {
            // 牌组换了或跨天：上一轮的统计不能带到今天。
            prefs.edit {
                clear()
                putString(KEY_DECK, deckFullName)
                putString(KEY_DATE, today)
            }
            undoStack.clear()
        }
        return summary()
    }

    fun record(rating: Rating): ReviewSummary {
        val next = when (rating) {
            Rating.AGAIN -> summary().copy(again = summary().again + 1)
            Rating.HARD -> summary().copy(hard = summary().hard + 1)
            Rating.GOOD -> summary().copy(good = summary().good + 1)
            Rating.EASY -> summary().copy(easy = summary().easy + 1)
        }
        save(next)
        return next
    }

    /** 撤销一次评分：对应档位计数减一（不小于 0），并落盘。 */
    fun revertRating(rating: Rating): ReviewSummary {
        val next = summary().without(rating)
        save(next)
        return next
    }

    fun pushUndo(entry: ReviewUndoEntry) {
        undoStack.addLast(entry)
    }

    fun peekUndo(): ReviewUndoEntry? = undoStack.lastOrNull()

    fun popUndo(): ReviewUndoEntry? = undoStack.removeLastOrNull()

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    fun clearUndo() = undoStack.clear()

    fun clear() {
        prefs.edit { clear() }
        undoStack.clear()
    }

    private fun save(summary: ReviewSummary) = prefs.edit {
        putInt(KEY_AGAIN, summary.again)
        putInt(KEY_HARD, summary.hard)
        putInt(KEY_GOOD, summary.good)
        putInt(KEY_EASY, summary.easy)
        putString(KEY_DATE, LocalDate.now().toString())
    }

    private companion object {
        const val KEY_DECK = "deck"
        const val KEY_DATE = "date"
        const val KEY_AGAIN = "again"
        const val KEY_HARD = "hard"
        const val KEY_GOOD = "good"
        const val KEY_EASY = "easy"
    }
}
