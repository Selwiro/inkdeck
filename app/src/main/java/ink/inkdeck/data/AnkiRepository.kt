package ink.inkdeck.data

import android.content.Context
import android.util.Log
import com.google.protobuf.DynamicMessage
import ink.inkdeck.rslib.AnkiBackend
import ink.inkdeck.rslib.Proto
import ink.inkdeck.rslib.addNum
import ink.inkdeck.rslib.addStr
import ink.inkdeck.rslib.bool
import ink.inkdeck.rslib.putBool
import ink.inkdeck.rslib.enumName
import ink.inkdeck.rslib.floats
import ink.inkdeck.rslib.int
import ink.inkdeck.rslib.num
import ink.inkdeck.rslib.nums
import ink.inkdeck.rslib.putEnum
import ink.inkdeck.rslib.putMsg
import ink.inkdeck.rslib.addMsg
import ink.inkdeck.rslib.putNum
import ink.inkdeck.rslib.putStr
import ink.inkdeck.rslib.str
import ink.inkdeck.rslib.strs
import ink.inkdeck.rslib.sub
import ink.inkdeck.rslib.subs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.LinkedHashMap

/**
 * 应用的数据入口：一个后端句柄 + 一条后端线程。
 *
 * rslib 的集合操作必须在同一线程串行（后端自己也有锁，但把调用集中到单线程
 * 更省心，也让「导入中」这类长操作天然互斥）。唯一的例外是导入期间的进度轮询
 * 与取消：它们只碰后端的 progress 状态，不走集合锁，见 [progressStage] / [requestAbort]。
 */
class AnkiRepository(
    context: Context,
    rootDir: File = File(context.filesDir, "anki"),
) : Closeable {

    private val backend = AnkiBackend(
        rootDir = rootDir,
        tempDir = File(context.cacheDir, "rslib-tmp").apply { mkdirs() },
    )
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "anki-backend")
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    /** 渲染结果按卡缓存（上限 32），供下一张预取与撤销后复用。 */
    private val renderCache = object : LinkedHashMap<Long, RenderedCard>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, RenderedCard>?): Boolean =
            size > 32
    }

    /** 查询/牌组的卡片 ID 列表缓存（上限 16），写入操作后清空。 */
    private val cardIdCache = object : LinkedHashMap<String, List<Long>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Long>>?): Boolean =
            size > 16
    }

    private fun invalidateCardIds() {
        cardIdCache.clear()
    }

    init {
        // descriptor 集合随 APK 打包，进程内只解析一次。
        Proto.load(context.applicationContext)
    }

    val collectionFile: File get() = backend.collectionFile
    val mediaDir: File get() = backend.mediaDir

    /** 关闭并重新打开后端；语言切换后让 rslib 的 preferred_langs 生效。 */
    fun restartBackend() {
        executor.execute {
            runCatching { backend.close() }
        }
    }

    /** 打开集合后在后台线程执行；[block] 里可以随意调用后端。 */
    suspend fun <T> withBackend(block: AnkiBackend.() -> T): T = withContext(dispatcher) {
        backend.open()
        backend.openCollection()
        block(backend)
    }

    /** 牌组树（含各队列余量）。调用方按需缓存，不要每次重组都请求。 */
    suspend fun deckTree(): DeckNode = withBackend { deckTreeInBackend() }

    private fun AnkiBackend.deckTreeInBackend(): DeckNode {
        val request = Proto.builder("anki.decks.DeckTreeRequest")
            .putNum("now", System.currentTimeMillis() / 1000)
            .build()
        val response = callDecoding(
            "DecksService",
            "DeckTree",
            request,
            "anki.decks.DeckTreeNode",
        )
        return response.toDeckNode(parentFullName = null)
    }

    /** 牌组树拍平成带缩进层级的行，顺序与后端返回一致（父在前、子紧跟）。 */
    suspend fun deckRows(): List<DeckNode> = deckTree().children.flatMap { it.flatten() }

    /**
     * 某个牌组的卡片 id 列表。
     *
     * 用 `BuildSearchString(SearchNode{deck: 名字})` 而不是手拼 `deck:"..."`；
     * 注意后端存的名字用 `\x1f` 分层级，而搜索语法用 `::`，这里要先转换，
     * 否则只有顶级牌组能搜到卡片、子牌组永远 0 张。
     */
    suspend fun cardIdsInDeck(deckName: String): List<Long> = withBackend {
        val search = callDecoding(
            "SearchService",
            "BuildSearchString",
            Proto.builder("anki.search.SearchNode").putStr("deck", deckName.toSearchName()).build(),
            "anki.generic.String",
        ).str("val")
        callDecoding(
            "SearchService",
            "SearchCards",
            Proto.builder("anki.search.SearchRequest").putStr("search", search).build(),
            "anki.search.SearchResponse",
        ).nums("ids")
    }

    /** 取一页卡片（含预览文本）。页码从 1 开始，越界会被夹到有效范围。 */
    suspend fun cardsPage(deckName: String, page: Int, pageSize: Int): CardPage = withBackend {
        val ids = cardIdCache.getOrPut("deck:${deckName.toSearchName()}") {
            cardIdsInDeckInBackend(deckName)
        }
        val pageCount = if (ids.isEmpty()) 0 else (ids.size + pageSize - 1) / pageSize
        val clamped = page.coerceIn(1, maxOf(1, pageCount))
        val from = if (ids.isEmpty()) 0 else (clamped - 1) * pageSize
        val slice = if (ids.isEmpty()) emptyList() else ids.subList(from, minOf(ids.size, from + pageSize))
        CardPage(
            deckName = deckName,
            cards = slice.map { cardId ->
                val card = callDecoding(
                    "CardsService",
                    "GetCard",
                    Proto.builder("anki.cards.CardId").putNum("cid", cardId).build(),
                    "anki.cards.Card",
                )
                val noteId = card.num("note_id")
                CardRow(
                    cardId = cardId,
                    noteId = noteId,
                    title = noteTitleInBackend(noteId).ifBlank { "（空字段）" },
                )
            },
            page = clamped,
            pageCount = pageCount,
            total = ids.size,
        )
    }

    /** 渲染一张已存在的卡片（问题面/答案面 HTML + CSS）。 */
    suspend fun renderCard(cardId: Long): RenderedCard = withBackend { renderCardInBackend(cardId) }

    /** 媒体文件路径；不存在（或被引用但没导入）时返回 null。 */
    fun mediaFile(name: String): File? = resolveMediaFile(mediaDir, name)

    private fun AnkiBackend.cardIdsInDeckInBackend(deckName: String): List<Long> {
        val search = callDecoding(
            "SearchService",
            "BuildSearchString",
            Proto.builder("anki.search.SearchNode").putStr("deck", deckName.toSearchName()).build(),
            "anki.generic.String",
        ).str("val")
        return callDecoding(
            "SearchService",
            "SearchCards",
            Proto.builder("anki.search.SearchRequest").putStr("search", search).build(),
            "anki.search.SearchResponse",
        ).nums("ids")
    }

    /** 笔记第一个字段的纯文本，作为卡片列表的一行标题（避免每行重复牌组名）。 */
    private fun AnkiBackend.noteTitleInBackend(noteId: Long): String {
        val note = callDecoding(
            "NotesService",
            "GetNote",
            Proto.builder("anki.notes.NoteId").putNum("nid", noteId).build(),
            "anki.notes.Note",
        )
        return note.strs("fields").firstOrNull()?.let { htmlToPreview(it, 120) }.orEmpty()
    }

    private fun AnkiBackend.renderCardInBackend(cardId: Long): RenderedCard {
        renderCache[cardId]?.let { return it }
        val response = callDecoding(
            "CardRenderingService",
            "RenderExistingCard",
            Proto.builder("anki.card_rendering.RenderExistingCardRequest")
                .putNum("card_id", cardId)
                .build(),
            "anki.card_rendering.RenderCardResponse",
        )
        val rawQuestion = response.subs("question_nodes").joinToString("") { it.str("text") }
        val rawAnswer = response.subs("answer_nodes").joinToString("") { it.str("text") }
        // 空卡以 rslib 的结构化判断为主；应用侧只补「答案为空且问题面没有媒体」这一条。
        val backendEmpty = response.bool("is_empty")
        // T039：把 [latex]/[$]/[$$] 换成 latex-<sha1>.png|svg，并记录文件名→公式源码。
        // 用笔记类型自己的 latex_svg 开关决定扩展名，与 Anki 桌面/导出的媒体命名一致。
        val useSvg = response.bool("latex_svg")
        val latexSources = linkedMapOf<String, String>()
        val questionHtml = extractLatexInBackend(rawQuestion, useSvg, latexSources)
        val answerHtml = extractLatexInBackend(rawAnswer, useSvg, latexSources)
        latexSources.forEach { (name, _) ->
            LatexSupport.alternateName(name)?.let { alt -> latexSources.putIfAbsent(alt, latexSources.getValue(name)) }
        }
        return RenderedCard(
            cardId = cardId,
            questionHtml = questionHtml,
            answerHtml = answerHtml,
            css = response.str("css"),
            questionImages = htmlImages(questionHtml),
            answerImages = htmlImages(answerHtml),
            questionSounds = htmlSounds(questionHtml),
            answerSounds = htmlSounds(answerHtml),
            broken = isBrokenCard(questionHtml, answerHtml, backendEmpty),
            latexSources = latexSources,
        ).also { renderCache[cardId] = it }
    }

    /**
     * 调 `CardRenderingService.ExtractLatex` 处理一段渲染后的 HTML；
     * 返回替换后的 HTML，并把文件名→源码写入 [sources]。后端出错时保留原 HTML。
     */
    private fun AnkiBackend.extractLatexInBackend(
        html: String,
        svg: Boolean,
        sources: MutableMap<String, String>,
    ): String {
        if (html.isBlank()) return html
        return runCatching {
            val response = callDecoding(
                "CardRenderingService",
                "ExtractLatex",
                Proto.builder("anki.card_rendering.ExtractLatexRequest")
                    .putStr("text", html)
                    .putBool("svg", svg)
                    .putBool("expand_clozes", false)
                    .build(),
                "anki.card_rendering.ExtractLatexResponse",
            )
            response.subs("latex").forEach { item ->
                val filename = item.str("filename")
                if (filename.isNotBlank()) {
                    sources[filename] = item.str("latex_body")
                }
            }
            response.str("text").ifBlank { html }
        }.getOrElse { html }
    }

    /**
     * 取复习队列（按后端调度顺序），每张卡都渲染好并带上四档文案。
     *
     * [deckId] 非空时先 `SetCurrentDeck`：rslib 的队列是「当前牌组」的队列，
     * 不先切牌组的话，点任何牌组拿到的都是 Default 的 0 张。
     */
    suspend fun reviewQueue(limit: Int = 20, deckId: Long? = null): ReviewQueue = withBackend {
        if (deckId != null) {
            call(
                "DecksService",
                "SetCurrentDeck",
                Proto.builder("anki.decks.DeckId").putNum("did", deckId).build(),
            )
        }
        val response = callDecoding(
            "SchedulerService",
            "GetQueuedCards",
            Proto.builder("anki.scheduler.GetQueuedCardsRequest")
                .putNum("fetch_limit", limit.toLong())
                .build(),
            "anki.scheduler.QueuedCards",
        )
        val cards = response.subs("cards").mapNotNull { queued ->
            val card = queued.sub("card") ?: return@mapNotNull null
            val cardId = card.num("id")
            val states = queued.sub("states") ?: return@mapNotNull null
            val labels = callDecoding(
                "SchedulerService",
                "DescribeNextStates",
                states,
                "anki.generic.StringList",
            ).strs("vals")
            val rendered = renderCardInBackend(cardId)
            ReviewCard(
                cardId = cardId,
                noteId = card.num("note_id"),
                queue = queued.enumName("queue"),
                questionHtml = rendered.questionHtml,
                answerHtml = rendered.answerHtml,
                css = rendered.css,
                questionImages = rendered.questionImages,
                answerImages = rendered.answerImages,
                questionSounds = rendered.questionSounds,
                answerSounds = rendered.answerSounds,
                statesBytes = states.toByteArray(),
                ratingLabels = labels,
                broken = rendered.broken,
                flags = card.int("flags"),
                latexSources = rendered.latexSources,
            )
        }
        ReviewQueue(
            cards = cards,
            newCount = response.num("new_count").toInt(),
            learningCount = response.num("learning_count").toInt(),
            reviewCount = response.num("review_count").toInt(),
        )
    }

    /**
     * 预取当前牌组队列里的第二张卡（仅渲染 HTML，不改变队列/调度）。
     * 下一次 reviewQueue 命中 renderCache 时无需再次调用 RenderExistingCard。
     */
    suspend fun prefetchNextCard() = withBackend {
        val response = callDecoding(
            "SchedulerService",
            "GetQueuedCards",
            Proto.builder("anki.scheduler.GetQueuedCardsRequest")
                .putNum("fetch_limit", 2)
                .build(),
            "anki.scheduler.QueuedCards",
        )
        val nextId = response.subs("cards").getOrNull(1)?.sub("card")?.num("id")
            ?: return@withBackend
        renderCardInBackend(nextId)
    }

    /**
     * 只写评分：把四档里选中的那档原样回传（`new_state`），调度与间隔计算全部由后端完成。
     * 返回评分前该档的间隔文案（如「1 天」）。队列读取由调用方单独做，
     * 这样写成功后的读失败不会被误报成评分失败。
     */
    suspend fun answerCardOnly(
        card: ReviewCard,
        rating: Rating,
        millisecondsTaken: Long,
    ): String = withBackend {
        invalidateCardIds()
        val states = Proto.decode("anki.scheduler.SchedulingStates", card.statesBytes)
        val current = states.sub("current") ?: error("调度状态缺少 current")
        val chosen = states.sub(rating.name.lowercase()) ?: error("调度状态缺少 ${rating.name}")
        val nextInterval = card.ratingLabels.getOrNull(rating.ordinal) ?: ""

        val answer = Proto.builder("anki.scheduler.CardAnswer")
            .putNum("card_id", card.cardId)
            .putMsg("current_state", current)
            .putMsg("new_state", chosen)
            .putEnum("rating", rating.name)
            .putNum("answered_at_millis", System.currentTimeMillis())
            .putNum("milliseconds_taken", millisecondsTaken)
            .build()
        call("SchedulerService", "AnswerCard", answer)
        nextInterval
    }

    /**
     * 兼容旧调用：评分后顺带读一次剩余量。新复习状态机使用 [answerCardOnly] 与
     * [reviewQueue]，避免把「写成功、读失败」当成评分失败。
     */
    suspend fun answerCard(
        card: ReviewCard,
        rating: Rating,
        millisecondsTaken: Long,
    ): AnswerOutcome {
        val nextInterval = answerCardOnly(card, rating, millisecondsTaken)
        // 评分后立刻问一次剩余量（只读计数，不再渲染卡片）。
        val queues = withBackend {
            callDecoding(
                "SchedulerService",
                "GetQueuedCards",
                Proto.builder("anki.scheduler.GetQueuedCardsRequest")
                    .putNum("fetch_limit", 1)
                    .build(),
                "anki.scheduler.QueuedCards",
            )
        }
        val remaining = queues.num("new_count").toInt() +
            queues.num("learning_count").toInt() +
            queues.num("review_count").toInt()
        return AnswerOutcome(nextInterval = nextInterval, remaining = remaining)
    }

    /** rslib 的调度日信息（下一次切日的 epoch 秒），用于本轮小结日界。 */
    suspend fun schedulingTiming(): SchedulingTiming? = try {
        withBackend {
            val response = callDecoding(
                "SchedulerService",
                "SchedTimingToday",
                Proto.builder("anki.generic.Empty").build(),
                "anki.scheduler.SchedTimingTodayResponse",
            )
            SchedulingTiming(
                daysElapsed = response.num("days_elapsed").toInt(),
                nextDayAt = response.num("next_day_at"),
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    /**
     * 一期统计快照：今日复习、卡片构成、到期预测，全部来自 `StatsService.Graphs`。
     * 不做任何本地聚合，字段一一对应后端返回值。
     */
    suspend fun stats(days: Int = 30): StatsSnapshot = withBackend {
        val graphs = callDecoding(
            "StatsService",
            "Graphs",
            Proto.builder("anki.stats.GraphsRequest")
                .putStr("search", "")
                .putNum("days", days.toLong())
                .build(),
            "anki.stats.GraphsResponse",
        )
        val today = graphs.sub("today")
        val counts = graphs.sub("card_counts")?.sub("excluding_inactive")
        val futureDue = graphs.sub("future_due")
        StatsSnapshot(
            todayAnswers = today?.num("answer_count")?.toInt() ?: 0,
            todayCorrect = today?.num("correct_count")?.toInt() ?: 0,
            todayMillis = today?.num("answer_millis") ?: 0L,
            newCards = counts?.num("newCards")?.toInt() ?: 0,
            learningCards = (counts?.num("learn") ?: 0L).toInt() +
                (counts?.num("relearn") ?: 0L).toInt(),
            youngCards = counts?.num("young")?.toInt() ?: 0,
            matureCards = counts?.num("mature")?.toInt() ?: 0,
            suspendedCards = counts?.num("suspended")?.toInt() ?: 0,
            dueToday = futureDue.mapValue("future_due", 0),
            dueTomorrow = futureDue.mapValue("future_due", 1),
            dailyLoad = futureDue?.num("daily_load")?.toInt() ?: 0,
            fsrs = graphs.bool("fsrs"),
            overdueCards = futureDue?.subs("future_due")
                ?.filter { it.num("key") < 0 }
                ?.sumOf { it.num("value").toInt() }
                ?: 0,
            haveBacklog = futureDue?.bool("have_backlog") ?: false,
        )
    }

    /** 整个集合的卡片数（含子牌组）。 */
    suspend fun cardCount(): Int = deckTree().totalInDeck

    // ---- T038 牌组选项（只读） ----

    /**
     * 读取牌组的只读选项：`GetDeckConfigsForUpdate` 找当前配置 id 与 FSRS 开关，
     * 再用 `GetDeckConfig` 取配置；映射为 [DeckOptions]。只读，绝不调用任何更新接口。
     *
     * 后端异常时不抛给界面：返回全占位模型 + `error` 文案（页面仍完整可读、可重试）。
     */
    suspend fun deckOptions(deckId: Long, deckName: String): DeckOptions = withBackend {
        try {
            val update = callDecoding(
                "DeckConfigService",
                "GetDeckConfigsForUpdate",
                Proto.builder("anki.decks.DeckId").putNum("did", deckId).build(),
                "anki.deck_config.DeckConfigsForUpdate",
            )
            val current = update.sub("current_deck")
            val configId = current?.num("config_id") ?: 0L
            val fsrs = update.bool("fsrs")
            var errorMessage: String? = null
            val raw = if (configId != 0L) {
                try {
                    val config = callDecoding(
                        "DeckConfigService",
                        "GetDeckConfig",
                        Proto.builder("anki.deck_config.DeckConfigId")
                            .putNum("dcid", configId)
                            .build(),
                        "anki.deck_config.DeckConfig",
                    ).sub("config")
                    config?.let(::rawDeckConfig)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    errorMessage = failure.message ?: failure::class.simpleName.orEmpty()
                    null
                }
            } else {
                errorMessage = "deck config id missing"
                null
            }
            DeckOptionsMapper.map(deckName, raw, fsrs, errorMessage)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DeckOptions.empty(deckName, error.message ?: error::class.simpleName.orEmpty())
        }
    }

    /** `anki.deck_config.DeckConfig.Config` → 原始值；标量按 proto3 默认值读取。 */
    private fun rawDeckConfig(cfg: DynamicMessage): DeckConfigRaw = DeckConfigRaw(
        newPerDay = cfg.int("new_per_day"),
        reviewsPerDay = cfg.int("reviews_per_day"),
        learnSteps = cfg.floats("learn_steps"),
        relearnSteps = cfg.floats("relearn_steps"),
        graduatingGoodDays = cfg.int("graduating_interval_good"),
        graduatingEasyDays = cfg.int("graduating_interval_easy"),
        maximumIntervalDays = cfg.int("maximum_review_interval"),
        leechThreshold = cfg.int("leech_threshold"),
        leechActionName = cfg.enumName("leech_action"),
    )

    /**
     * 导入 .apkg。整个导入在上游是一个 SQLite 事务：失败或被 Abort 时自动回滚，
     * 不会留下半成品卡片。
     */
    suspend fun importPackage(
        packagePath: String,
        preserveScheduling: Boolean = false,
    ): ImportResult = withBackend {
        renderCache.clear()
        invalidateCardIds()
        val deckIdsBefore = deckTreeInBackend().flatten().map { it.id }.toSet()
        val mediaBefore = countMediaFiles()
        val presets = callDecoding(
            "ImportExportService",
            "GetImportAnkiPackagePresets",
            Proto.builder("anki.generic.Empty").build(),
            "anki.import_export.ImportAnkiPackageOptions",
        )
        val options = presets.toBuilder()
        if (preserveScheduling) {
            options.putBool("with_scheduling", true)
            options.putBool("with_deck_configs", true)
        }
        val request = Proto.builder("anki.import_export.ImportAnkiPackageRequest")
            .putStr("package_path", packagePath)
            .putMsg("options", options.build())
            .build()
        val response = callDecoding(
            "ImportExportService",
            "ImportAnkiPackage",
            request,
            "anki.import_export.ImportResponse",
        )
        val log = response.sub("log")
        val result = ImportResult(
            newNotes = log?.subs("new")?.size ?: 0,
            updatedNotes = log?.subs("updated")?.size ?: 0,
            duplicateNotes = log?.subs("duplicate")?.size ?: 0,
            firstFieldMatchNotes = log?.subs("first_field_match")?.size ?: 0,
            conflictingNotes = log?.subs("conflicting")?.size ?: 0,
            missingNotetypeNotes = log?.subs("missing_notetype")?.size ?: 0,
            foundNotes = log?.num("found_notes")?.toInt() ?: 0,
            // 媒体是本次增量，不是 collection.media 的总数。
            mediaFiles = (countMediaFiles() - mediaBefore).coerceAtLeast(0),
        )

        // 全部笔记都冲突（0 新增/更新）时，上游仍会把包内牌组建出来，留下空牌组。
        // 这时只删除「本次新建且一张卡都没有」的牌组；已有牌组和成功的导入不动。
        var removedEmptyDecks = 0
        if (result.changedNotes == 0) {
            val newEmptyIds = deckTreeInBackend().flatten()
                .filter { it.id !in deckIdsBefore && it.totalInDeck == 0 }
                .map { it.id }
            if (newEmptyIds.isNotEmpty()) {
                val ids = Proto.builder("anki.decks.DeckIds")
                newEmptyIds.forEach { ids.addNum("dids", it) }
                val removed = runCatching {
                    call("DecksService", "RemoveDecks", ids.build())
                }
                if (removed.isSuccess) {
                    removedEmptyDecks = newEmptyIds.size
                } else {
                    Log.w(TAG, "清理空牌组失败：${removed.exceptionOrNull()?.message}")
                }
            }
        }
        result.copy(removedEmptyDecks = removedEmptyDecks)
    }

    /** 空卡无法评分：暂停（suspend），避免它一直卡在队首。 */
    suspend fun suspendCard(cardId: Long) = withBackend {
        invalidateCardIds()
        val request = Proto.builder("anki.scheduler.BuryOrSuspendCardsRequest")
            .addNum("card_ids", cardId)
            .putEnum("mode", "SUSPEND")
            .build()
        call("SchedulerService", "BuryOrSuspendCards", request)
        Unit
    }

    /** 设置/清除难卡旗标。SetFlag 会进入后端 undo 栈，由 ReviewEngine 同步压入本地 undo 快照。 */
    suspend fun setCardFlag(cardId: Long, flag: Int) = withBackend {
        val request = Proto.builder("anki.cards.SetFlagRequest")
            .addNum("card_ids", cardId)
            .putNum("flag", flag.coerceIn(0, 7).toLong())
            .build()
        call("CardsService", "SetFlag", request)
        invalidateCardIds()
        Unit
    }

    // ---- T033 导出与自动备份 ----

    /**
     * 导出 .apkg。 [deckId] 为 null 时导出整个集合；否则只导出该牌组。
     * 固定带上学习进度（with_scheduling）、牌组配置与媒体，桌面导入后到期/间隔与媒体都在。
     * 返回包里的卡片数（后端 `generic.UInt32`）。
     */
    suspend fun exportApkg(outPath: String, deckId: Long?): Int = withBackend {
        val options = Proto.builder("anki.import_export.ExportAnkiPackageOptions")
            .putBool("with_scheduling", true)
            .putBool("with_deck_configs", true)
            .putBool("with_media", true)
            .putBool("legacy", false)
            .build()
        val limit = Proto.builder("anki.import_export.ExportLimit")
        if (deckId == null) {
            limit.putMsg("whole_collection", Proto.builder("anki.generic.Empty").build())
        } else {
            limit.putNum("deck_id", deckId)
        }
        val request = Proto.builder("anki.import_export.ExportAnkiPackageRequest")
            .putStr("out_path", outPath)
            .putMsg("options", options)
            .putMsg("limit", limit.build())
            .build()
        callDecoding(
            "ImportExportService",
            "ExportAnkiPackage",
            request,
            "anki.generic.UInt32",
        ).num("val").toInt()
    }

    /**
     * 导出整库 .colpkg（含媒体），用于换机或回迁桌面 Anki。
     * 注意：上游会在导出期间重建调度器状态，界面应放在后台线程并允许离开页面。
     */
    suspend fun exportColpkg(outPath: String, includeMedia: Boolean = true) = withBackend {
        val request = Proto.builder("anki.import_export.ExportCollectionPackageRequest")
            .putStr("out_path", outPath)
            .putBool("include_media", includeMedia)
            .putBool("legacy", false)
            .build()
        try {
            call("ImportExportService", "ExportCollectionPackage", request)
        } finally {
            // 上游导出会取走并关闭集合；无论成功失败都要把集合重新打开，保证之后能继续复习。
            reopenCollection()
        }
        Unit
    }

    /**
     * 从 .colpkg 恢复整库（含媒体）。上游要求集合处于关闭状态，并会先把包解到临时文件、
     * 校验通过后才原子替换集合；失败时保留旧集合。恢复后必须重新打开集合。
     */
    suspend fun restoreColpkg(packagePath: String) = withBackend {
        renderCache.clear()
        invalidateCardIds()
        closeCollection()
        val request = Proto.builder("anki.import_export.ImportCollectionPackageRequest")
            .putStr("col_path", collectionFile.absolutePath)
            .putStr("backup_path", packagePath)
            .putStr("media_folder", mediaDir.absolutePath)
            .putStr("media_db", File(collectionFile.parentFile, "collection.media.db2").absolutePath)
            .build()
        try {
            call("ImportExportService", "ImportCollectionPackage", request)
        } finally {
            reopenCollection()
        }
        Unit
    }

    /**
     * 调 CollectionService.CreateBackup 生成一份无媒体备份（.colpkg）。
     * [force] 忽略间隔立即生成；等待写盘完成后返回是否真的生成（false = 后端判定跳过）。
     */
    suspend fun createBackup(backupFolder: String, force: Boolean = true): Boolean = withBackend {
        val request = Proto.builder("anki.collection.CreateBackupRequest")
            .putStr("backup_folder", backupFolder)
            .putBool("force", force)
            .putBool("wait_for_completion", true)
            .build()
        callDecoding(
            "CollectionService",
            "CreateBackup",
            request,
            "anki.generic.Bool",
        ).bool("val")
    }

    // ---- T034 撤销 / T036 搁置 ----

    /** 撤销后端最近一次可撤销操作（评分/暂停/搁置）；无历史时后端抛 UNDO_EMPTY。 */
    suspend fun undo() = withBackend {
        invalidateCardIds()
        call("CollectionService", "Undo", Proto.builder("anki.generic.Empty").build())
        Unit
    }

    /** 后端当前是否有可撤销操作（用于校正本地历史）。 */
    suspend fun hasUndoHistory(): Boolean = withBackend {
        callDecoding(
            "CollectionService",
            "GetUndoStatus",
            Proto.builder("anki.generic.Empty").build(),
            "anki.collection.UndoStatus",
        ).str("undo").isNotEmpty()
    }

    /**
     * 搁置（BURY_USER，按 rslib 规则次日恢复，与暂停 SUSPEND 不同）。
     * [burySiblings] 为 true 时传 note_ids：后端会取出该笔记的全部卡片一起搁置
     * （rslib 在 card_ids 非空时忽略 note_ids，所以两种模式分开传）。
     */
    suspend fun buryCard(cardId: Long, noteId: Long, burySiblings: Boolean): Boolean = withBackend {
        invalidateCardIds()
        val request = Proto.builder("anki.scheduler.BuryOrSuspendCardsRequest")
            .putEnum("mode", "BURY_USER")
        if (burySiblings) {
            request.addNum("note_ids", noteId)
        } else {
            request.addNum("card_ids", cardId)
        }
        callDecoding(
            "SchedulerService",
            "BuryOrSuspendCards",
            request.build(),
            "anki.collection.OpChangesWithCount",
        ).num("count") > 0
    }

    // ---- T035 暂停卡片浏览与恢复 ----

    /** 暂停卡片（queue=SUSPENDED）的一页；牌组名与首字段预览都在后端线程取好。 */
    suspend fun suspendedCards(page: Int, pageSize: Int): SuspendedPage = withBackend {
        val ids = cardIdCache.getOrPut("search:${SuspendedCards.SEARCH}") {
            callDecoding(
                "SearchService",
                "SearchCards",
                Proto.builder("anki.search.SearchRequest")
                    .putStr("search", SuspendedCards.SEARCH)
                    .build(),
                "anki.search.SearchResponse",
            ).nums("ids")
        }
        val deckNames = deckTreeInBackend().flatten().associate { it.id to it.fullName }
        val raw = ids.map { cardId ->
            val card = callDecoding(
                "CardsService",
                "GetCard",
                Proto.builder("anki.cards.CardId").putNum("cid", cardId).build(),
                "anki.cards.Card",
            )
            val noteId = card.num("note_id")
            val note = callDecoding(
                "NotesService",
                "GetNote",
                Proto.builder("anki.notes.NoteId").putNum("nid", noteId).build(),
                "anki.notes.Note",
            )
            SuspendedRawCard(
                cardId = cardId,
                noteId = noteId,
                deckId = card.num("deck_id"),
                firstFieldHtml = note.strs("fields").firstOrNull().orEmpty(),
            )
        }
        SuspendedCards.paginate(SuspendedCards.toRows(raw, deckNames), page, pageSize)
    }

    /** 批量恢复暂停卡片（SchedulerService.RestoreBuriedAndSuspendedCards）。 */
    suspend fun restoreSuspendedCards(cardIds: List<Long>) = withBackend {
        if (cardIds.isEmpty()) return@withBackend
        invalidateCardIds()
        val request = Proto.builder("anki.cards.CardIds")
        cardIds.forEach { request.addNum("cids", it) }
        call("SchedulerService", "RestoreBuriedAndSuspendedCards", request.build())
        Unit
    }

    // ---- T043 搜索与卡片浏览器 ----

    /**
     * 用 rslib 的搜索语法检索卡片并按页返回。后端 `SearchCards` 一次返回全部 id
     * （接口没有 limit 参数），这里只按窗口取当前页的卡片/笔记详情，界面不持有全量结果。
     * 语法错误由后端抛 `RslibException(SEARCH_ERROR)`，由界面给出明确报错。
     */
    suspend fun searchCards(query: String, page: Int, pageSize: Int): SearchPage = withBackend {
        val ids = cardIdCache.getOrPut("search:$query") {
            callDecoding(
                "SearchService",
                "SearchCards",
                Proto.builder("anki.search.SearchRequest")
                    .putStr("search", query)
                    .build(),
                "anki.search.SearchResponse",
            ).nums("ids")
        }
        val window = SearchSupport.window(ids.size, page, pageSize)
        val deckNames = deckTreeInBackend().flatten().associate { it.id to it.fullName }
        val raw = ids.subList(window.from, window.to).map { cardId ->
            val card = callDecoding(
                "CardsService",
                "GetCard",
                Proto.builder("anki.cards.CardId").putNum("cid", cardId).build(),
                "anki.cards.Card",
            )
            val noteId = card.num("note_id")
            val note = callDecoding(
                "NotesService",
                "GetNote",
                Proto.builder("anki.notes.NoteId").putNum("nid", noteId).build(),
                "anki.notes.Note",
            )
            SearchRawCard(
                cardId = cardId,
                noteId = noteId,
                deckId = card.num("deck_id"),
                suspended = card.int("queue") == -1,
                firstFieldHtml = note.strs("fields").firstOrNull().orEmpty(),
            )
        }
        SearchPage(
            rows = SearchCardsMapper.toRows(raw, deckNames),
            page = window.page,
            pageCount = window.pageCount,
            total = ids.size,
        )
    }

    /** collection.media 里的文件数（不含 media.db2），用于导入结果提示与验收。 */
    suspend fun mediaFileCount(): Int = withContext(dispatcher) { countMediaFiles() }

    // ---- 二期：AnkiWeb 同步（T069） ----

    private fun syncAuthMessage(auth: SyncAuthConfig): DynamicMessage =
        Proto.builder("anki.sync.SyncAuth")
            .putStr("hkey", auth.hkey)
            .also { builder ->
                if (!auth.endpoint.isNullOrBlank()) builder.putStr("endpoint", auth.endpoint)
            }
            .build()

    suspend fun syncLogin(
        username: String,
        password: String,
        endpoint: String? = null,
    ): SyncAuthConfig = withBackend {
        val builder = Proto.builder("anki.sync.SyncLoginRequest")
            .putStr("username", username)
            .putStr("password", password)
        if (!endpoint.isNullOrBlank()) builder.putStr("endpoint", endpoint)
        val response = callDecoding(
            "SyncService",
            "SyncLogin",
            builder.build(),
            "anki.sync.SyncAuth",
        )
        SyncAuthConfig(
            hkey = response.str("hkey"),
            endpoint = response.str("endpoint").ifBlank { endpoint },
            username = username,
        )
    }

    suspend fun syncCollection(
        auth: SyncAuthConfig,
        syncMedia: Boolean = true,
    ): SyncCollectionResult = withBackend {
        val request = Proto.builder("anki.sync.SyncCollectionRequest")
            .putMsg("auth", syncAuthMessage(auth))
            .putBool("sync_media", syncMedia)
            .build()
        val response = callDecoding(
            "SyncService",
            "SyncCollection",
            request,
            "anki.sync.SyncCollectionResponse",
        )
        val required = when (response.enumName("required")) {
            "NORMAL_SYNC" -> SyncRequired.NORMAL_SYNC
            "FULL_SYNC" -> SyncRequired.FULL_SYNC
            "FULL_DOWNLOAD" -> SyncRequired.FULL_DOWNLOAD
            "FULL_UPLOAD" -> SyncRequired.FULL_UPLOAD
            else -> SyncRequired.NO_CHANGES
        }
        SyncCollectionResult(
            required = required,
            serverMediaUsn = response.num("server_media_usn").toInt(),
            serverMessage = response.str("server_message"),
            newEndpoint = response.str("new_endpoint").ifBlank { null },
            hostNumber = response.num("host_number").toInt(),
        )
    }

    suspend fun fullUploadOrDownload(
        auth: SyncAuthConfig,
        upload: Boolean,
        serverUsn: Int? = null,
    ) = withBackend {
        val builder = Proto.builder("anki.sync.FullUploadOrDownloadRequest")
            .putMsg("auth", syncAuthMessage(auth))
            .putBool("upload", upload)
        if (serverUsn != null) builder.putNum("server_usn", serverUsn.toLong())
        call("SyncService", "FullUploadOrDownload", builder.build())
        Unit
    }

    suspend fun syncMedia(auth: SyncAuthConfig) = withBackend {
        call(
            "SyncService",
            "SyncMedia",
            Proto.builder("anki.sync.SyncAuth")
                .putStr("hkey", auth.hkey)
                .also { if (!auth.endpoint.isNullOrBlank()) it.putStr("endpoint", auth.endpoint) }
                .build(),
        )
        Unit
    }

    suspend fun mediaSyncStatus(): MediaSyncSnapshot = withContext(Dispatchers.IO) {
        val response = Proto.decode(
            "anki.sync.MediaSyncStatusResponse",
            backend.callConcurrent("SyncService", "MediaSyncStatus"),
        )
        val progress = response.sub("progress")
        MediaSyncSnapshot(
            active = response.bool("active"),
            checked = progress?.str("checked") ?: "",
            added = progress?.str("added") ?: "",
            removed = progress?.str("removed") ?: "",
        )
    }

    suspend fun abortSync() {
        withContext(Dispatchers.IO) {
            runCatching { backend.callConcurrent("SyncService", "AbortSync") }
        }
    }

    suspend fun abortMediaSync() {
        withContext(Dispatchers.IO) {
            runCatching { backend.callConcurrent("SyncService", "AbortMediaSync") }
        }
    }

    /** 普通/全量同步的阶段文本；只读 Progress，不拿集合锁。 */
    suspend fun latestSyncProgress(): SyncProgressSnapshot? = withContext(Dispatchers.IO) {
        runCatching {
            val progress = Proto.decode(
                "anki.collection.Progress",
                backend.callConcurrent("CollectionService", "LatestProgress"),
            )
            val normal = progress.sub("normal_sync")
            val full = progress.sub("full_sync")
            SyncProgressSnapshot(
                normalStage = normal?.str("stage")?.ifBlank { null },
                normalAdded = normal?.str("added")?.ifBlank { null },
                normalRemoved = normal?.str("removed")?.ifBlank { null },
                fullTransferred = full?.num("transferred")?.toInt(),
                fullTotal = full?.num("total")?.toInt(),
            )
        }.getOrNull()
    }

    // ---- T057 媒体与空间管理 ----

    suspend fun checkMedia(): MediaCheckResult = withBackend {
        val response = callDecoding(
            "MediaService",
            "CheckMedia",
            Proto.builder("anki.generic.Empty").build(),
            "anki.media.CheckMediaResponse",
        )
        MediaCheckResult(
            unused = response.strs("unused"),
            missing = response.strs("missing"),
            report = response.str("report"),
            haveTrash = response.bool("have_trash"),
        )
    }

    suspend fun trashMediaFiles(names: List<String>) = withBackend {
        if (names.isEmpty()) return@withBackend
        val request = Proto.builder("anki.media.TrashMediaFilesRequest")
        names.forEach { request.addStr("fnames", it) }
        call("MediaService", "TrashMediaFiles", request.build())
        Unit
    }

    suspend fun emptyTrash() = withBackend {
        call("MediaService", "EmptyTrash", Proto.builder("anki.generic.Empty").build())
        Unit
    }

    private fun countMediaFiles(): Int = backend.mediaDir.listFiles()
        ?.count { it.isFile && !it.name.startsWith("collection.media") }
        ?: 0

    /**
     * 导入进度文案（后端给的是 `importing: <阶段文本>`）。
     *
     * 走 [AnkiBackend.callConcurrent]：这个方法只读后端的 progress 状态，不拿集合锁，
     * 因此可以在导入进行中从别的线程调用。返回 null 表示当前没有进行中的进度。
     */
    suspend fun progressStage(): String? = withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val progress = Proto.decode(
                "anki.collection.Progress",
                backend.callConcurrent("CollectionService", "LatestProgress"),
            )
            progress.str("importing").ifEmpty { null }
        }.onFailure {
            Log.w(TAG, "LatestProgress 调用失败：${it.message}")
        }.getOrNull()
    }

    /** 请求中断当前长操作；后端在下一次进度上报时抛 Interrupted，事务回滚。 */
    suspend fun requestAbort() = withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { backend.callConcurrent("CollectionService", "SetWantsAbort") }
            .onFailure { Log.w(TAG, "SetWantsAbort 调用失败：${it.message}") }
        Unit
    }

    private companion object {
        const val TAG = "AnkiRepository"
    }

    override fun close() {
        runCatching { backend.close() }
        executor.shutdown()
    }
}

/** protobuf map 字段取某个 key 的整数值（map 在消息里是 repeated entry{key,value}）。 */
/** 牌组内部名（\x1f 分层）→ 搜索语法名（:: 分层）。 */
internal fun String.toSearchName(): String = replace("\u001f", "::")

private fun DynamicMessage?.mapValue(field: String, key: Long): Int {
    val self = this ?: return 0
    return self.subs(field).firstOrNull { it.num("key") == key }?.num("value")?.toInt() ?: 0
}

private fun DynamicMessage.toDeckNode(parentFullName: String?): DeckNode {
    val leaf = str("name")
    val fullName = if (parentFullName.isNullOrEmpty()) leaf else "$parentFullName::$leaf"
    return DeckNode(
        id = num("deck_id"),
        name = leaf,
        fullName = fullName,
        level = int("level"),
        newCount = int("new_count"),
        learnCount = int("learn_count"),
        reviewCount = int("review_count"),
        totalInDeck = int("total_including_children"),
        children = subs("children").map { it.toDeckNode(fullName) },
    )
}
