package ink.inkdeck.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ink.inkdeck.rslib.AnkiBackend
import ink.inkdeck.rslib.Proto
import ink.inkdeck.rslib.addNum
import ink.inkdeck.rslib.addStr
import ink.inkdeck.rslib.int
import ink.inkdeck.rslib.num
import ink.inkdeck.rslib.nums
import ink.inkdeck.rslib.putBool
import ink.inkdeck.rslib.putBytes
import ink.inkdeck.rslib.putMsg
import ink.inkdeck.rslib.putNum
import ink.inkdeck.rslib.putStr
import ink.inkdeck.rslib.str
import ink.inkdeck.rslib.sub
import ink.inkdeck.rslib.subs
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T033–T036 的后端行为验收：导出/导入、自动备份、撤销、暂停列表、搁置。
 * 都在真实 rslib 上跑（临时集合目录），不做 mock。
 */
@RunWith(AndroidJUnit4::class)
class FeatureBackendTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var workDir: File

    @Before
    fun setUp() {
        Proto.load(context)
        workDir = File(context.cacheDir, "feature-test-${System.nanoTime()}").apply { mkdirs() }
    }

    // ---- 共享夹具 ----

    private data class Seed(
        val deckId: Long,
        val noteIds: List<Long>,
        val cardIds: List<Long>,
        val mediaName: String?,
    )

    private data class CardState(
        val id: Long,
        val queue: Int,
        val due: Long,
        val interval: Long,
        val reps: Long,
    )

    private suspend fun AnkiRepository.seedNotes(
        count: Int,
        media: Boolean = false,
        twoCardNote: Boolean = false,
        firstField: String? = null,
    ): Seed = withBackend {
        val tree = callDecoding(
            "DecksService",
            "DeckTree",
            Proto.builder("anki.decks.DeckTreeRequest")
                .putNum("now", System.currentTimeMillis() / 1000)
                .build(),
            "anki.decks.DeckTreeNode",
        )
        val deckId = tree.subs("children").first().num("deck_id")

        val entries = callDecoding(
            "NotetypesService",
            "GetNotetypeNames",
            Proto.builder("anki.generic.Empty").build(),
            "anki.notetypes.NotetypeNames",
        ).subs("entries")
        fun notetypeOf(entry: com.google.protobuf.DynamicMessage) = callDecoding(
            "NotetypesService",
            "GetNotetype",
            Proto.builder("anki.notetypes.NotetypeId").putNum("ntid", entry.num("id")).build(),
            "anki.notetypes.Notetype",
        )
        val chosen = entries.firstOrNull { entry ->
            val notetype = notetypeOf(entry)
            notetype.sub("config")?.int("kind") == 0 &&
                notetype.subs("fields").size >= 2 &&
                if (twoCardNote) notetype.subs("templates").size >= 2 else notetype.subs("templates").isNotEmpty()
        } ?: error("找不到合适的笔记类型")
        val notetype = notetypeOf(chosen)
        val fieldCount = notetype.subs("fields").size
        val notetypeId = chosen.num("id")

        val storedMedia = if (media) {
            callDecoding(
                "MediaService",
                "AddMediaFile",
                Proto.builder("anki.media.AddMediaFileRequest")
                    .putStr("desired_name", "inkdeck-feature-${System.nanoTime()}.png")
                    .putBytes("data", TINY_PNG)
                    .build(),
                "anki.generic.String",
            ).str("val")
        } else {
            null
        }

        val noteIds = mutableListOf<Long>()
        repeat(count) { index ->
            val noteBuilder = Proto.builder("anki.notes.Note").putNum("notetype_id", notetypeId)
            for (field in 0 until fieldCount) {
                val text = when (field) {
                    0 -> firstField ?: ("Question ${index + 1}" + (storedMedia?.let { " <img src=\"$it\">" } ?: ""))
                    1 -> "Answer ${index + 1}"
                    else -> "Field ${field + 1} ${index + 1}"
                }
                noteBuilder.addStr("fields", text)
            }
            val response = callDecoding(
                "NotesService",
                "AddNote",
                Proto.builder("anki.notes.AddNoteRequest")
                    .putMsg("note", noteBuilder.build())
                    .putNum("deck_id", deckId)
                    .build(),
                "anki.notes.AddNoteResponse",
            )
            noteIds += response.num("note_id")
        }
        val cardIds = noteIds.flatMap { nid ->
            callDecoding(
                "SearchService",
                "SearchCards",
                Proto.builder("anki.search.SearchRequest").putStr("search", "nid:$nid").build(),
                "anki.search.SearchResponse",
            ).nums("ids")
        }
        Seed(deckId, noteIds, cardIds, storedMedia)
    }

    private suspend fun AnkiRepository.cardState(cardId: Long): CardState = withBackend {
        val card = callDecoding(
            "CardsService",
            "GetCard",
            Proto.builder("anki.cards.CardId").putNum("cid", cardId).build(),
            "anki.cards.Card",
        )
        CardState(
            id = cardId,
            queue = card.int("queue"),
            due = card.num("due"),
            interval = card.num("interval"),
            reps = card.num("reps"),
        )
    }

    private suspend fun AnkiRepository.importWithScheduling(packagePath: String): Int = withBackend {
        val options = Proto.builder("anki.import_export.ImportAnkiPackageOptions")
            .putBool("with_scheduling", true)
            .putBool("with_deck_configs", true)
            .build()
        val response = callDecoding(
            "ImportExportService",
            "ImportAnkiPackage",
            Proto.builder("anki.import_export.ImportAnkiPackageRequest")
                .putStr("package_path", packagePath)
                .putMsg("options", options)
                .build(),
            "anki.import_export.ImportResponse",
        )
        response.sub("log")?.subs("new")?.size ?: 0
    }

    private suspend fun AnkiRepository.allCardStates(): List<CardState> = withBackend {
        val ids = callDecoding(
            "SearchService",
            "SearchCards",
            Proto.builder("anki.search.SearchRequest").putStr("search", "").build(),
            "anki.search.SearchResponse",
        ).nums("ids")
        ids.map { cid ->
            val card = callDecoding(
                "CardsService",
                "GetCard",
                Proto.builder("anki.cards.CardId").putNum("cid", cid).build(),
                "anki.cards.Card",
            )
            CardState(cid, card.int("queue"), card.num("due"), card.num("interval"), card.num("reps"))
        }
    }

    // ---- T033 ----

    @Test
    fun exportsApkgWithSchedulingAndMedia() = runBlocking {
        val out = File(workDir, "export.apkg")
        val seed: Seed
        val before: CardState
        var reviewedCardId = 0L
        val repo = AnkiRepository(context, File(workDir, "src-apkg"))
        try {
            seed = repo.seedNotes(count = 3, media = true)
            val queue = repo.reviewQueue(limit = 1, deckId = seed.deckId)
            assertTrue("队列应有卡片", queue.cards.isNotEmpty())
            val card = queue.cards.first()
            reviewedCardId = card.cardId
            repo.answerCard(card, Rating.GOOD, 500)
            before = repo.cardState(reviewedCardId)
            assertTrue("评分后应有复习记录", before.reps >= 1)

            val exported = repo.exportApkg(out.absolutePath, seed.deckId)
            assertTrue("导出包内应至少有 3 张卡，实际 $exported", exported >= 3)
        } finally {
            repo.close()
        }
        assertTrue("应生成 .apkg", out.isFile && out.length() > 0)
        ZipFile(out).use { zip ->
            assertNotNull("apkg 应包含 media 映射", zip.getEntry("media"))
            assertTrue(
                "apkg 应包含集合文件",
                zip.entries().toList().any { it.name.startsWith("collection.anki") },
            )
        }

        val dst = AnkiRepository(context, File(workDir, "dst-apkg"))
        try {
            // 桌面导入时勾选「导入学习进度」：这里显式 with_scheduling=true 验证导出包内容。
            val imported = dst.importWithScheduling(out.absolutePath)
            assertEquals("应导入源集合的 3 条笔记", 3, imported)
            val states = dst.allCardStates()
            assertEquals("应导入 3 张卡片", 3, states.size)
            val restored = states.single { it.reps >= 1 }
            assertEquals("到期时间应保留", before.due, restored.due)
            assertEquals("间隔应保留", before.interval, restored.interval)
            assertEquals("复习次数应保留", before.reps, restored.reps)
            assertEquals("队列状态应保留", before.queue, restored.queue)
            assertNotNull("媒体文件应随包导入", dst.mediaFile(seed.mediaName!!))
        } finally {
            dst.close()
        }
    }

    @Test
    fun importPreservesSchedulingOnlyWhenChosen() = runBlocking {
        val out = File(workDir, "import-progress.apkg")
        val src = AnkiRepository(context, File(workDir, "import-progress-src"))
        try {
            val seed = src.seedNotes(count = 2)
            val card = src.reviewQueue(limit = 1, deckId = seed.deckId).cards.first()
            src.answerCard(card, Rating.GOOD, 500)
            src.exportApkg(out.absolutePath, seed.deckId)
        } finally {
            src.close()
        }

        val keep = AnkiRepository(context, File(workDir, "import-progress-keep"))
        try {
            keep.importPackage(out.absolutePath, preserveScheduling = true)
            assertTrue("选择保留时应有带复习记录的卡片", keep.allCardStates().any { it.reps >= 1 })
        } finally {
            keep.close()
        }

        val plain = AnkiRepository(context, File(workDir, "import-progress-plain"))
        try {
            plain.importPackage(out.absolutePath, preserveScheduling = false)
            assertTrue("不保留时所有卡片应是新卡", plain.allCardStates().all { it.reps == 0L })
        } finally {
            plain.close()
        }
    }

    @Test
    fun setCardFlagPersistsWithoutTouchingUndoHistory() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "flag"))
        try {
            val seed = repo.seedNotes(count = 1)
            val cardId = seed.cardIds.single()
            val undoBefore = repo.hasUndoHistory()

            repo.setCardFlag(cardId, 1)
            assertEquals("旗标改动不应进入 undo 栈", undoBefore, repo.hasUndoHistory())
            assertEquals(1L, repo.withBackend {
                callDecoding(
                    "CardsService",
                    "GetCard",
                    Proto.builder("anki.cards.CardId").putNum("cid", cardId).build(),
                    "anki.cards.Card",
                ).num("flags")
            })

            repo.setCardFlag(cardId, 0)
            assertEquals(0L, repo.withBackend {
                callDecoding(
                    "CardsService",
                    "GetCard",
                    Proto.builder("anki.cards.CardId").putNum("cid", cardId).build(),
                    "anki.cards.Card",
                ).num("flags")
            })
        } finally {
            repo.close()
        }
    }

    @Test
    fun mediaCheckFindsUnusedFileAndTrashRemovesIt() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "media-check"))
        try {
            repo.seedNotes(count = 1)
            val orphan = File(repo.mediaDir, "orphan-${System.nanoTime()}.png")
            orphan.writeBytes(byteArrayOf(1, 2, 3))

            val first = repo.checkMedia()
            assertTrue("应报告未引用文件：${first.unused}", orphan.name in first.unused)

            repo.trashMediaFiles(listOf(orphan.name))
            val afterTrash = repo.checkMedia()
            assertTrue("移入回收站后文件不应再可读", repo.mediaFile(orphan.name) == null)
            assertTrue("应提示有回收站内容", afterTrash.haveTrash || orphan.name !in afterTrash.unused)

            repo.emptyTrash()
            assertFalse("清空回收站后应无待清空内容", repo.checkMedia().haveTrash)
        } finally {
            repo.close()
        }
    }

    @Test
    fun exportsColpkgAndImportsIntoFreshCollection() = runBlocking {
        val out = File(workDir, "collection.colpkg")
        val seed: Seed
        val repo = AnkiRepository(context, File(workDir, "src-col"))
        try {
            seed = repo.seedNotes(count = 2, media = true)
            repo.exportColpkg(out.absolutePath)
            // 上游 colpkg 导出会 consume 集合并关闭它：必须能立刻再导出、继续取学习队列。
            val second = File(workDir, "collection-2.colpkg")
            repo.exportColpkg(second.absolutePath)
            assertTrue("第二次整库导出也应成功", second.isFile && second.length() > 0)
            val queue = repo.reviewQueue(limit = 1, deckId = seed.deckId)
            assertTrue("整库导出后集合应已重新打开，仍能取到队列", queue.cards.isNotEmpty())
        } finally {
            repo.close()
        }
        assertTrue("应生成 .colpkg", out.isFile && out.length() > 0)
        ZipFile(out).use { zip ->
            assertNotNull("colpkg 应包含 media", zip.getEntry("media"))
            assertTrue(
                "colpkg 应包含集合文件",
                zip.entries().toList().any { it.name.startsWith("collection.anki") },
            )
        }

        // 用 rslib 自己的整库导入验证包可被作为集合导入（等价于 Anki 桌面的 import）。
        val targetRoot = File(workDir, "dst-col")
        targetRoot.mkdirs()
        File(targetRoot, "collection.media").mkdirs()
        val backend = AnkiBackend(targetRoot)
        backend.use {
            it.open()
            it.callDecoding(
                "ImportExportService",
                "ImportCollectionPackage",
                Proto.builder("anki.import_export.ImportCollectionPackageRequest")
                    .putStr("col_path", File(targetRoot, "collection.anki2").absolutePath)
                    .putStr("backup_path", out.absolutePath)
                    .putStr("media_folder", File(targetRoot, "collection.media").absolutePath)
                    .putStr("media_db", File(targetRoot, "collection.media.db2").absolutePath)
                    .build(),
                "anki.generic.Empty",
            )
        }
        val dst = AnkiRepository(context, targetRoot)
        try {
            assertEquals("整库导入后应保留 2 张卡片", 2, dst.cardCount())
            assertNotNull("整库导入后应保留媒体", dst.mediaFile(seed.mediaName!!))
        } finally {
            dst.close()
        }
    }

    @Test
    fun restoreColpkgReplacesCollectionAndKeepsMedia() = runBlocking {
        val out = File(workDir, "restore-source.colpkg")
        val repo = AnkiRepository(context, File(workDir, "restore-src"))
        try {
            val seed = repo.seedNotes(count = 2, media = true)
            repo.exportColpkg(out.absolutePath)
            assertTrue("应生成可恢复的 colpkg", isValidColpkg(out))

            // 导出后再加一张卡，恢复应回到导出时的 2 张。
            repo.seedNotes(count = 1)
            assertEquals(3, repo.cardCount())

            repo.restoreColpkg(out.absolutePath)
            assertEquals("恢复后应回到备份时的卡片数", 2, repo.cardCount())
            assertNotNull("恢复后媒体应仍在", repo.mediaFile(seed.mediaName!!))
            assertTrue("恢复后集合应可继续取队列", repo.reviewQueue(limit = 1).cards.isNotEmpty())
        } finally {
            repo.close()
        }
    }

    @Test
    fun createBackupWritesColpkgToFolder() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "backup-src"))
        try {
            repo.seedNotes(count = 2)
            val dir = File(workDir, "backups").apply { mkdirs() }
            assertTrue("CreateBackup 应生成备份", repo.createBackup(dir.absolutePath, force = true))
            val files = dir.listFiles()
                ?.filter { it.name.startsWith("backup-") && it.name.endsWith(".colpkg") }
                .orEmpty()
            assertEquals("应生成 1 份备份", 1, files.size)
            assertTrue("备份文件不应为空", files.first().length() > 0)
            ZipFile(files.first()).use { zip ->
                assertTrue(
                    "备份应是合法 colpkg",
                    zip.entries().toList().any { it.name.startsWith("collection.anki") },
                )
            }
        } finally {
            repo.close()
        }
    }

    @Test
    fun dailyBackupPolicyPersistsAcrossInstancesAndResetsNextDay() {
        val prefsName = "test_backup_${System.nanoTime()}"
        val dir = File(workDir, "policy-backups")
        val day = LocalDate.of(2026, 11, 19)
        val store = BackupStore(context, prefsName, dir)
        assertTrue("首次应需要备份", store.dueToday(day))
        store.markSuccess(day)
        assertFalse("当日成功后不应重复备份", store.dueToday(day))

        // 新建实例模拟 App 重启：策略状态仍在 SharedPreferences 里。
        val reopened = BackupStore(context, prefsName, dir)
        assertFalse("重启后当日仍不应重复备份", reopened.dueToday(day))
        assertTrue("次日应重新触发", reopened.dueToday(day.plusDays(1)))
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    // ---- T034 ----

    // ---- T043 ----

    @Test
    fun searchCardsSupportsKeywordDeckTagAndSuspendedQueries() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "search"))
        try {
            val seed = repo.seedNotes(count = 3)
            // 给第一条笔记打上 leech 标签，验证 tag: 查询。
            repo.withBackend {
                call(
                    "TagsService",
                    "AddNoteTags",
                    Proto.builder("anki.tags.NoteIdsAndTagsRequest")
                        .addNum("note_ids", seed.noteIds.first())
                        .putStr("tags", "leech important")
                        .build(),
                )
            }
            val suspendedId = seed.cardIds.last()
            repo.suspendCard(suspendedId)
            val deckName = repo.deckRows().first { it.id == seed.deckId }.fullName

            val keyword = repo.searchCards("Question 1", page = 1, pageSize = 10)
            assertEquals(1, keyword.total)
            assertEquals("Question 1", keyword.rows.single().preview)
            assertEquals(seed.cardIds.first(), keyword.rows.single().cardId)

            val byDeck = repo.searchCards("deck:\"$deckName\"", page = 1, pageSize = 10)
            assertEquals("deck: 应匹配该牌组 3 张卡", 3, byDeck.total)

            val byTag = repo.searchCards("tag:leech", page = 1, pageSize = 10)
            assertEquals(1, byTag.total)
            assertEquals(seed.noteIds.first(), byTag.rows.single().noteId)

            val bySuspended = repo.searchCards("is:suspended", page = 1, pageSize = 10)
            assertEquals(1, bySuspended.total)
            assertEquals(suspendedId, bySuspended.rows.single().cardId)
            assertTrue(bySuspended.rows.single().suspended)

            // 分页：总数 3、每页 2 张 → 2 页；越界页夹回最后一页。
            val page1 = repo.searchCards("", page = 1, pageSize = 2)
            assertEquals(3, page1.total)
            assertEquals(2, page1.pageCount)
            assertEquals(2, page1.rows.size)
            val page2 = repo.searchCards("", page = 2, pageSize = 2)
            assertEquals(2, page2.page)
            assertEquals(1, page2.rows.size)
            assertEquals(2, repo.searchCards("", page = 99, pageSize = 2).page)

            // 非法状态语法由后端明确报错，而不是静默返回空。
            val invalid = runCatching { repo.searchCards("is:not_a_real_state", 1, 10) }
            assertTrue("非法查询应报错：$invalid", invalid.isFailure)
        } finally {
            repo.close()
        }
    }

    // ---- T038 ----

    @Test
    fun renderCardExtractsLatexAndMapsFormulaSource() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "latex-extract"))
        try {
            val seed = repo.seedNotes(count = 1, firstField = "[latex]x^2 + y^2[/latex]")
            val cardId = seed.cardIds.single()
            val rendered = repo.renderCard(cardId)
            val expectedName = "latex-" + sha1Hex("x^2 + y^2") + ".png"

            assertTrue(
                "渲染 HTML 应把 [latex] 替换为 <img>：${rendered.questionHtml}",
                rendered.questionHtml.contains(expectedName) && !rendered.questionHtml.contains("[latex]"),
            )
            assertEquals("x^2 + y^2", rendered.latexSources[expectedName])
            // png/svg 互换映射也要登记，供另一种扩展名的引用降级查源码。
            assertEquals("x^2 + y^2", rendered.latexSources[expectedName.removeSuffix(".png") + ".svg"])
        } finally {
            repo.close()
        }
    }

    private fun sha1Hex(text: String): String =
        java.security.MessageDigest.getInstance("SHA-1")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    @Test
    fun deckOptionsReadsDefaultDeckConfig() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "deck-options"))
        try {
            val seed = repo.seedNotes(count = 1)
            val options = repo.deckOptions(seed.deckId, "Default")
            assertEquals(DeckScheduler.SM2, options.scheduler)
            assertEquals(20, options.newPerDay)
            assertEquals(200, options.reviewsPerDay)
            assertEquals(listOf(1f, 10f), options.learnSteps)
            assertEquals(listOf(10f), options.relearnSteps)
            assertEquals(1, options.graduatingGoodDays)
            assertEquals(4, options.graduatingEasyDays)
            assertEquals(36_500, options.maximumIntervalDays)
            assertEquals(8, options.leechThreshold)
            // rslib 当前默认配置的 leech 动作是仅加标签（不是暂停）。
            assertEquals(LeechAction.TAG_ONLY, options.leechAction)
            assertEquals(null, options.error)
        } finally {
            repo.close()
        }
    }

    // ---- T034 ----

    @Test
    fun undoRestoresReviewedCardAndAllowsRatingAgain() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "undo"))
        try {
            val seed = repo.seedNotes(count = 2)
            val queue = repo.reviewQueue(limit = 1, deckId = seed.deckId)
            val card = queue.cards.first()
            val before = repo.cardState(card.cardId)

            repo.answerCard(card, Rating.GOOD, 300)
            assertTrue("评分后应可撤销", repo.hasUndoHistory())
            assertTrue("评分应写复习次数", repo.cardState(card.cardId).reps >= 1)

            repo.undo()
            val restored = repo.cardState(card.cardId)
            assertEquals("队列应回到评分前", before.queue, restored.queue)
            assertEquals("到期应回到评分前", before.due, restored.due)
            assertEquals("间隔应回到评分前", before.interval, restored.interval)
            assertEquals("复习次数应回到评分前", before.reps, restored.reps)

            // 撤销后还能正常评分下一张/同一张。
            val again = repo.reviewQueue(limit = 1, deckId = seed.deckId)
            assertTrue("撤销后队列应仍有卡片", again.cards.isNotEmpty())
            repo.answerCard(again.cards.first(), Rating.GOOD, 200)
            assertTrue(repo.cardState(again.cards.first().cardId).reps >= 1)
        } finally {
            repo.close()
        }
    }

    // ---- T035 ----

    @Test
    fun suspendedCardsAreListedAndRestoredBackToQueue() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "suspended"))
        try {
            val seed = repo.seedNotes(count = 2)
            val targetId = seed.cardIds.first()
            repo.suspendCard(targetId)

            val page = repo.suspendedCards(page = 1, pageSize = 10)
            assertEquals("暂停列表应有 1 张", 1, page.total)
            val row = page.cards.single()
            assertEquals(targetId, row.cardId)
            assertTrue("应带牌组名", row.deckName.isNotBlank())
            assertTrue("应带首字段预览", row.preview.isNotBlank())
            assertTrue("整张卡预览不应含 HTML 标签", !row.preview.contains("<b>"))

            repo.restoreSuspendedCards(listOf(targetId))
            assertEquals("恢复后暂停列表应为空", 0, repo.suspendedCards(1, 10).total)
            assertTrue("恢复后队列应回到非暂停状态", repo.cardState(targetId).queue >= 0)
            val back = repo.reviewQueue(limit = 5, deckId = seed.deckId)
            assertTrue("恢复后应重新进入学习队列", back.cards.any { it.cardId == targetId })
        } finally {
            repo.close()
        }
    }

    // ---- T036 ----

    @Test
    fun buryUsesUserBuriedQueueAndUndoRestores() = runBlocking {
        val repo = AnkiRepository(context, File(workDir, "bury"))
        try {
            val seed = repo.seedNotes(count = 1, twoCardNote = true)
            assertEquals("前置：这条笔记应有 2 张卡", 2, seed.cardIds.size)
            val queue = repo.reviewQueue(limit = 1, deckId = seed.deckId)
            val card = queue.cards.first()

            // 只搁置当前卡：queue = -3（UserBuried），而不是 suspend 的 -1。
            assertTrue(repo.buryCard(card.cardId, card.noteId, burySiblings = false))
            assertEquals("应进入 UserBuried 队列", -3, repo.cardState(card.cardId).queue)
            val afterSingle = repo.reviewQueue(limit = 5, deckId = seed.deckId)
            assertTrue("搁置后本轮队列不应再出现", afterSingle.cards.none { it.cardId == card.cardId })

            repo.undo()
            assertTrue("撤销搁置后应回到可学习队列", repo.cardState(card.cardId).queue >= 0)

            // 搁置同笔记：note_ids 会搁置该笔记全部卡片。
            val all = repo.reviewQueue(limit = 5, deckId = seed.deckId)
            val current = all.cards.first()
            assertTrue(repo.buryCard(current.cardId, current.noteId, burySiblings = true))
            seed.cardIds.forEach { id ->
                assertEquals("同笔记卡片 $id 都应被搁置", -3, repo.cardState(id).queue)
            }
            val afterSiblings = repo.reviewQueue(limit = 5, deckId = seed.deckId)
            assertTrue("同笔记卡片都离开本轮队列", afterSiblings.cards.none { it.cardId in seed.cardIds })

            repo.undo()
            seed.cardIds.forEach { id ->
                assertTrue("撤销后同笔记卡片 $id 应恢复", repo.cardState(id).queue >= 0)
            }
        } finally {
            repo.close()
        }
    }

    private companion object {
        val TINY_PNG: ByteArray = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
            0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
            0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
            0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
            0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
            0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(),
            0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44,
            0xAE.toByte(), 0x42, 0x60, 0x82.toByte(),
        )
    }
}
