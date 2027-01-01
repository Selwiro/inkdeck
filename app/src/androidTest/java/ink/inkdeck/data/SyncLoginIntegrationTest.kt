package ink.inkdeck.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ink.inkdeck.rslib.AnkiBackend
import ink.inkdeck.rslib.Proto
import ink.inkdeck.rslib.addMsg
import ink.inkdeck.rslib.addStr
import ink.inkdeck.rslib.int
import ink.inkdeck.rslib.num
import ink.inkdeck.rslib.putMsg
import ink.inkdeck.rslib.putNum
import ink.inkdeck.rslib.putStr
import ink.inkdeck.rslib.str
import ink.inkdeck.rslib.sub
import ink.inkdeck.rslib.subs
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 真实 AnkiWeb 验证。只有把本地测试账号文件推到 app cache 目录时才会执行；
 * 文件含凭据，不属于仓库/CI；测试结束后删除。正常情况下该用例被跳过。
 */
@RunWith(AndroidJUnit4::class)
class SyncLoginIntegrationTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun logsInAndRoundTripsOneCardBetweenTwoCollections() = runBlocking {
        val file = File(context.cacheDir, "ankiweb-test.env")
        assumeTrue("本地 AnkiWeb 测试账号文件不存在", file.isFile)
        val env = file.readLines()
            .filter { it.contains("=") }
            .associate { it.substringBefore("=") to it.substringAfter("=") }
        val email = env["ANKIWEB_EMAIL"].orEmpty()
        val password = env["ANKIWEB_PASSWORD"].orEmpty()
        val endpoint = env["ANKIWEB_ENDPOINT"].orEmpty()
        try {
            assumeTrue("缺少测试账号字段", email.isNotBlank() && password.isNotBlank())
            Proto.load(context)
            val workDir = File(context.cacheDir, "sync-login-${System.nanoTime()}").apply { mkdirs() }
            val backend = AnkiBackend(
                rootDir = workDir,
                tempDir = File(context.cacheDir, "rslib-sync-tmp").apply { mkdirs() },
            )
            try {
                backend.open()
                val request = Proto.builder("anki.sync.SyncLoginRequest")
                    .putStr("username", email)
                    .putStr("password", password)
                    .putStr("endpoint", endpoint)
                    .build()
                val auth = backend.callDecoding(
                    "SyncService",
                    "SyncLogin",
                    request,
                    "anki.sync.SyncAuth",
                )
                assertTrue("AnkiWeb 登录应返回 hkey", auth.str("hkey").isNotBlank())
                val syncAuth = SyncAuthConfig(
                    hkey = auth.str("hkey"),
                    endpoint = endpoint.ifBlank { null } ?: auth.str("endpoint").ifBlank { null },
                    username = email,
                )

                // A 端：写一张卡并上传（空账号/空远端）。
                val repoA = AnkiRepository(context, File(context.cacheDir, "sync-flow-a-${System.nanoTime()}"))
                try {
                    seedOneCard(repoA)
                    assertEquals(1, repoA.cardCount())
                    syncPreferUpload(repoA, syncAuth, preferUpload = true)
                    assertEquals("上传端应保留 1 张卡", 1, repoA.cardCount())
                } finally {
                    repoA.close()
                }

                // B 端：空库下载，应拿到 A 上传的卡。
                val repoB = AnkiRepository(context, File(context.cacheDir, "sync-flow-b-${System.nanoTime()}"))
                try {
                    syncPreferUpload(repoB, syncAuth, preferUpload = false)
                    assertEquals("下载端应拿到 1 张卡", 1, repoB.cardCount())
                } finally {
                    repoB.close()
                }
            } finally {
                backend.close()
            }
        } finally {
            file.delete()
        }
    }

    private suspend fun syncPreferUpload(
        repo: AnkiRepository,
        auth: SyncAuthConfig,
        preferUpload: Boolean,
    ) {
        val result = repo.syncCollection(auth, syncMedia = false)
        val endpoint = result.newEndpoint?.takeIf { it.isNotBlank() } ?: auth.endpoint
        val effectiveAuth = auth.copy(endpoint = endpoint)
        val upload = when (result.required) {
            SyncRequired.FULL_UPLOAD -> true
            SyncRequired.FULL_DOWNLOAD -> false
            SyncRequired.FULL_SYNC -> preferUpload
            else -> null
        }
        println("SYNC required=${result.required} uploadChoice=$upload")
        if (upload != null) {
            repo.fullUploadOrDownload(effectiveAuth, upload, result.serverMediaUsn)
        } else if (result.required == SyncRequired.NO_CHANGES || result.required == SyncRequired.NORMAL_SYNC) {
            repo.syncMedia(effectiveAuth)
        }
        for (attempt in 0 until 30) {
            if (!repo.mediaSyncStatus().active) break
            delay(500)
        }
    }

    private suspend fun seedOneCard(repo: AnkiRepository) {
        repo.withBackend {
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
                notetype.sub("config")?.int("kind") == 0 && notetype.subs("fields").size == 2
            } ?: entries.first()
            val notetypeId = chosen.num("id")
            val notetype = callDecoding(
                "NotetypesService",
                "GetNotetype",
                Proto.builder("anki.notetypes.NotetypeId").putNum("ntid", notetypeId).build(),
                "anki.notetypes.Notetype",
            )
            val fieldCount = notetype.subs("fields").size.coerceAtLeast(1)
            val noteBuilder = Proto.builder("anki.notes.Note").putNum("notetype_id", notetypeId)
            repeat(fieldCount) { index ->
                noteBuilder.addStr(
                    "fields",
                    when (index) {
                        0 -> "sync roundtrip question"
                        1 -> "sync roundtrip answer"
                        else -> ""
                    },
                )
            }
            val note = noteBuilder.build()
            val request = Proto.builder("anki.notes.AddNotesRequest")
                .addMsg(
                    "requests",
                    Proto.builder("anki.notes.AddNoteRequest")
                        .putMsg("note", note)
                        .putNum("deck_id", deckId)
                        .build(),
                )
                .build()
            callDecoding("NotesService", "AddNotes", request, "anki.notes.AddNotesResponse")
        }
    }
}
