package ink.inkdeck.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ink.inkdeck.rslib.Proto
import ink.inkdeck.rslib.addMsg
import ink.inkdeck.rslib.addStr
import ink.inkdeck.rslib.int
import ink.inkdeck.rslib.num
import ink.inkdeck.rslib.putMsg
import ink.inkdeck.rslib.putNum
import ink.inkdeck.rslib.sub
import ink.inkdeck.rslib.subs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T066：1000 卡基准。结果通过 println 输出，记录到 docs/eink/performance.md。
 * 只测功能路径的首/次调用耗时，不是严格的 JMH 微基准；真机数据仍需 InkPad X。
 */
@RunWith(AndroidJUnit4::class)
class PerformanceBenchmarkTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun benchmarkBrowsingSearchPrefetchAndMediaCheck() = runBlocking {
        Proto.load(context)
        val workDir = File(context.cacheDir, "perf-${System.nanoTime()}").apply { mkdirs() }
        val count = InstrumentationRegistry.getArguments().getString("count")?.toIntOrNull() ?: 1000
        val repo = AnkiRepository(context, File(workDir, "col"))
        try {
            val deckId = seed(repo, count)
            val deckName = repo.deckRows().first { it.totalInDeck >= count }.fullName
            assertEquals(count, repo.cardCount())
            fun heapMb(): Long {
                val runtime = Runtime.getRuntime()
                return (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024
            }
            println("PERF heap_before_search_mb=${heapMb()}")

            measure("cardsPage_first_20") { repo.cardsPage(deckName, 1, 20) }
            measure("cardsPage_cached_page_2") { repo.cardsPage(deckName, 2, 20) }
            measure("search_first_20") { repo.searchCards("", 1, 20) }
            measure("search_cached_page_2") { repo.searchCards("", 2, 20) }
            measure("prefetch_next_after_queue") {
                repo.reviewQueue(limit = 1, deckId = deckId)
                repo.prefetchNextCard()
            }
            measure("check_media_1000_cards") { repo.checkMedia() }
            println("PERF heap_after_search_mb=${heapMb()}")

            val page = repo.cardsPage(deckName, 1, 20)
            assertEquals(count, page.total)
            assertEquals(20, page.cards.size)
            val search = repo.searchCards("", 1, 20)
            assertEquals(count, search.total)
            assertTrue(search.rows.isNotEmpty())
            println("PERF note=AVD API34 arm64; cards=$count; timings include Proto/JSON IPC and Compose-free repository calls")
        } finally {
            repo.close()
            workDir.deleteRecursively()
        }
    }

    private suspend fun measure(label: String, block: suspend () -> Unit) {
        val started = System.nanoTime()
        block()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        println("PERF $label=${elapsedMs}ms")
    }

    private suspend fun seed(repo: AnkiRepository, count: Int): Long = repo.withBackend {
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
        val chosen = entries.firstOrNull { entry ->
            val notetype = callDecoding(
                "NotetypesService",
                "GetNotetype",
                Proto.builder("anki.notetypes.NotetypeId").putNum("ntid", entry.num("id")).build(),
                "anki.notetypes.Notetype",
            )
            notetype.sub("config")?.int("kind") == 0 && notetype.subs("fields").size >= 2
        } ?: error("no basic notetype")
        val notetypeId = chosen.num("id")
        var added = 0
        while (added < count) {
            val batch = minOf(50, count - added)
            val request = Proto.builder("anki.notes.AddNotesRequest")
            repeat(batch) { index ->
                val note = Proto.builder("anki.notes.Note")
                    .putNum("notetype_id", notetypeId)
                    .addStr("fields", "性能基准问题 ${added + index}")
                    .addStr("fields", "答案 ${added + index}")
                    .build()
                request.addMsg(
                    "requests",
                    Proto.builder("anki.notes.AddNoteRequest")
                        .putMsg("note", note)
                        .putNum("deck_id", deckId)
                        .build(),
                )
            }
            callDecoding("NotesService", "AddNotes", request.build(), "anki.notes.AddNotesResponse")
            added += batch
        }
        deckId
    }
}
