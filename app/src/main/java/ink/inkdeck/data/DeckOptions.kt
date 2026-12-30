package ink.inkdeck.data

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** 当前牌组使用的调度器。 */
enum class DeckScheduler(val label: String) { SM2("SM-2"), FSRS("FSRS") }

/** leech 达到阈值后的动作（与 `anki.deck_config.DeckConfig.Config.LeechAction` 对应）。 */
enum class LeechAction { SUSPEND, TAG_ONLY }

/**
 * 从 `GetDeckConfig` 配置消息读出的原始值（未做文案格式化）。
 * 为 null 表示字段/配置缺失，界面显示占位符而不是编造 0。
 */
data class DeckConfigRaw(
    val newPerDay: Int? = null,
    val reviewsPerDay: Int? = null,
    val learnSteps: List<Float>? = null,
    val relearnSteps: List<Float>? = null,
    val graduatingGoodDays: Int? = null,
    val graduatingEasyDays: Int? = null,
    val maximumIntervalDays: Int? = null,
    val leechThreshold: Int? = null,
    val leechActionName: String? = null,
)

/** 只读牌组选项页的展示模型。 */
data class DeckOptions(
    val deckName: String,
    val scheduler: DeckScheduler?,
    val newPerDay: Int?,
    val reviewsPerDay: Int?,
    val learnSteps: List<Float>?,
    val relearnSteps: List<Float>?,
    val graduatingGoodDays: Int?,
    val graduatingEasyDays: Int?,
    val maximumIntervalDays: Int?,
    val leechThreshold: Int?,
    val leechAction: LeechAction?,
    /** 后端异常时的提示文案；字段仍以占位符展示，页面不崩溃。 */
    val error: String? = null,
) {
    companion object {
        fun empty(deckName: String, error: String?) = DeckOptions(
            deckName = deckName,
            scheduler = null,
            newPerDay = null,
            reviewsPerDay = null,
            learnSteps = null,
            relearnSteps = null,
            graduatingGoodDays = null,
            graduatingEasyDays = null,
            maximumIntervalDays = null,
            leechThreshold = null,
            leechAction = null,
            error = error,
        )
    }
}

/**
 * protobuf 字段 → 展示模型的纯映射，JVM 单测直接覆盖。
 *
 * 空 `raw` 表示整个配置缺失/读取失败：所有值保持 null（占位）。
 * 正常配置里缺席的 proto3 标量按协议取默认值（Rust 侧不会序列化默认值，
 * 例如 leech_action=0 对应 SUSPEND），所以不把标量缺席误判为「字段缺失」。
 */
object DeckOptionsMapper {
    fun map(
        deckName: String,
        raw: DeckConfigRaw?,
        fsrs: Boolean?,
        error: String? = null,
    ): DeckOptions {
        val base = DeckOptions.empty(deckName, error)
        if (raw == null) return base.copy(scheduler = fsrs?.let(::schedulerOf))
        return base.copy(
            scheduler = fsrs?.let(::schedulerOf),
            newPerDay = raw.newPerDay,
            reviewsPerDay = raw.reviewsPerDay,
            learnSteps = raw.learnSteps,
            relearnSteps = raw.relearnSteps,
            graduatingGoodDays = raw.graduatingGoodDays,
            graduatingEasyDays = raw.graduatingEasyDays,
            maximumIntervalDays = raw.maximumIntervalDays,
            leechThreshold = raw.leechThreshold,
            leechAction = parseLeechAction(raw.leechActionName),
        )
    }

    fun schedulerOf(fsrs: Boolean): DeckScheduler = if (fsrs) DeckScheduler.FSRS else DeckScheduler.SM2

    fun parseLeechAction(name: String?): LeechAction? = when (name) {
        "LEECH_ACTION_SUSPEND" -> LeechAction.SUSPEND
        "LEECH_ACTION_TAG_ONLY", "TAG_ONLY" -> LeechAction.TAG_ONLY
        else -> null
    }

    /**
     * 步进时间（分钟）的紧凑文本：整数不带小数点，超过两位小数的截到两位。
     * 例：[1.0, 10.0] → "1 · 10"；[0.5] → "0.5"；空列表 → null（占位）。
     */
    fun formatSteps(steps: List<Float>?): String? {
        if (steps.isNullOrEmpty()) return null
        return steps.joinToString(" · ") { formatNumber(it) }
    }

    private fun formatNumber(value: Float): String {
        if (abs(value - floor(value)) < 0.0001f && abs(value) < 1_000_000f) {
            return value.toInt().toString()
        }
        val rounded = String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        return rounded
    }
}
