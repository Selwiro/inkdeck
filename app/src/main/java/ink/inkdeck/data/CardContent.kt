package ink.inkdeck.data

import androidx.annotation.StringRes
import ink.inkdeck.R

/** 列表里的一行卡片。 */
data class CardRow(
    val cardId: Long,
    val noteId: Long,
    /** 笔记第一个字段的纯文本（通常是单词/问题），列表里用它当标题。 */
    val title: String,
)

/** 一页卡片。分页在仓库层做，UI 只负责整页重绘。 */
data class CardPage(
    val deckName: String,
    val cards: List<CardRow>,
    val page: Int,
    val pageCount: Int,
    val total: Int,
)

/** 渲染好的卡片内容。HTML 来自上游模板，媒体引用另外抽出来。 */
data class RenderedCard(
    val cardId: Long,
    val questionHtml: String,
    val answerHtml: String,
    val css: String,
    val questionImages: List<String>,
    val answerImages: List<String>,
    val questionSounds: List<String>,
    val answerSounds: List<String>,
    /** 答案为空或后端给出「找不到填空」诊断：这张卡无法正常复习。 */
    val broken: Boolean = false,
    /** 公式图片文件名 → 公式源码（来自 ExtractLatex）；缺图时用于源码降级。 */
    val latexSources: Map<String, String> = emptyMap(),
) {
    val images: List<String> get() = (questionImages + answerImages).distinct()
    val sounds: List<String> get() = (questionSounds + answerSounds).distinct()
    val questionText: String get() = htmlToPreview(questionHtml, 4000)
    val answerText: String get() = htmlToPreview(answerHtml, 8000)
    val hasMedia: Boolean get() = images.isNotEmpty() || sounds.isNotEmpty()

    /** 答案面相对问题面多出来的媒体（答案通常重复问题，避免重复按钮）。 */
    val extraAnswerImages: List<String> get() = (answerImages - questionImages.toSet())
    val extraAnswerSounds: List<String> get() = (answerSounds - questionSounds.toSet())
}

/** `<img src="...">` 里的媒体文件名（已做百分号解码，可直接对 collection.media 查文件）。 */
internal fun htmlImages(html: String): List<String> {
    val regex = Regex("""<img[^>]+src\s*=\s*["']?([^"'>\s]+)""", RegexOption.IGNORE_CASE)
    return regex.findAll(html)
        .mapNotNull { it.groupValues.getOrNull(1)?.let(::decodeMediaName) }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
}

/** `[sound:xxx.mp3]` 里的音频文件名。 */
internal fun htmlSounds(html: String): List<String> {
    val regex = Regex("""\[sound:([^\]]+)]""", RegexOption.IGNORE_CASE)
    return regex.findAll(html)
        .mapNotNull { it.groupValues.getOrNull(1)?.let(::decodeMediaName) }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
}

private fun decodeMediaName(raw: String): String = runCatching {
    java.net.URLDecoder.decode(raw, "UTF-8")
}.getOrDefault(raw)

/** 复习队列里的一个条目：渲染结果 + 后端给出的四档调度状态。 */
data class ReviewCard(
    val cardId: Long,
    /** 所在笔记 id；搁置同笔记其它卡时按 note_ids 请求后端。 */
    val noteId: Long,
    val queue: String,
    val questionHtml: String,
    val answerHtml: String,
    val css: String,
    val questionImages: List<String>,
    val answerImages: List<String>,
    val questionSounds: List<String>,
    val answerSounds: List<String>,
    /** `anki.scheduler.SchedulingStates` 的原始字节，评分时原样回传。 */
    val statesBytes: ByteArray,
    /** 四档按钮文案（后端 DescribeNextStates 给出，顺序 again/hard/good/easy）。 */
    val ratingLabels: List<String>,
    /** 空卡/填空缺失：不给评分按钮，改为「暂停并跳过」。 */
    val broken: Boolean = false,
    /** 公式图片文件名 → 公式源码（来自 ExtractLatex）；缺图时用于源码降级。 */
    val latexSources: Map<String, String> = emptyMap(),
) {
    val questionText: String get() = htmlToPreview(questionHtml, 4000)
    val answerText: String get() = htmlToPreview(answerHtml, 8000)
    val extraAnswerImages: List<String> get() = answerImages - questionImages.toSet()
    val extraAnswerSounds: List<String> get() = answerSounds - questionSounds.toSet()
}

/** 一次取到的复习队列与剩余计数。 */
data class ReviewQueue(
    val cards: List<ReviewCard>,
    val newCount: Int,
    val learningCount: Int,
    val reviewCount: Int,
) {
    val remaining: Int get() = newCount + learningCount + reviewCount
    val isEmpty: Boolean get() = cards.isEmpty()
}

/** 评分。名字与 proto 的 CardAnswer.Rating 一致，直接当枚举值名用。 */
enum class Rating(@StringRes val labelRes: Int) {
    AGAIN(R.string.review_again),
    HARD(R.string.review_hard),
    GOOD(R.string.review_good),
    EASY(R.string.review_easy),
}

/** 一次评分的结果：后端给的下次间隔文案 + 当前剩余。 */
data class AnswerOutcome(
    val nextInterval: String,
    val remaining: Int,
)

/** 一轮复习小结。 */
data class ReviewSummary(
    val again: Int,
    val hard: Int,
    val good: Int,
    val easy: Int,
) {
    val total: Int get() = again + hard + good + easy

    /** 撤销一次评分时回退对应档位的计数（不小于 0）。 */
    fun without(rating: Rating): ReviewSummary = when (rating) {
        Rating.AGAIN -> copy(again = (again - 1).coerceAtLeast(0))
        Rating.HARD -> copy(hard = (hard - 1).coerceAtLeast(0))
        Rating.GOOD -> copy(good = (good - 1).coerceAtLeast(0))
        Rating.EASY -> copy(easy = (easy - 1).coerceAtLeast(0))
    }
}


/**
 * 空卡判断：以 rslib 的结构化 `RenderCardResponse.is_empty` 为主；
 * 应用侧只补「答案为空且问题面没有任何媒体」这一条，纯图片/纯音频卡仍可评分。
 * 不再匹配任何本地化诊断文案，避免繁中漏判或正文碰巧含短语时误判。
 */
internal fun isBrokenCard(
    questionHtml: String,
    answerHtml: String,
    backendEmpty: Boolean = false,
): Boolean {
    if (backendEmpty) return true
    if (answerHtml.isNotBlank()) return false
    return htmlImages(questionHtml).isEmpty() && htmlSounds(questionHtml).isEmpty()
}
