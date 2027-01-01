package ink.inkdeck.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ink.inkdeck.rslib.AnkiBackend
import ink.inkdeck.rslib.Proto
import ink.inkdeck.rslib.putStr
import ink.inkdeck.rslib.str
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 真实 AnkiWeb 登录连通性测试。只有把本地测试账号文件推到 app cache 目录时才会执行；
 * 文件含凭据，不属于仓库/CI；测试结束后删除。正常情况下该用例被跳过。
 */
@RunWith(AndroidJUnit4::class)
class SyncLoginIntegrationTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun logsInAndSyncsWithLocalTestAccountFile() = runBlocking {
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
                val repo = AnkiRepository(context, File(context.cacheDir, "sync-flow-${System.nanoTime()}"))
                try {
                    val result = repo.syncCollection(syncAuth, syncMedia = true)
                    when (result.required) {
                        SyncRequired.FULL_UPLOAD, SyncRequired.FULL_SYNC ->
                            repo.fullUploadOrDownload(syncAuth, upload = true, result.serverMediaUsn)
                        SyncRequired.FULL_DOWNLOAD ->
                            repo.fullUploadOrDownload(syncAuth, upload = false, result.serverMediaUsn)
                        else -> Unit
                    }
                    // 媒体同步在后台执行；最多等 10 秒，错误会在状态调用时抛出。
                    for (attempt in 0 until 20) {
                        if (!repo.mediaSyncStatus().active) break
                        kotlinx.coroutines.delay(500)
                    }
                } finally {
                    repo.close()
                }
            } finally {
                backend.close()
            }
        } finally {
            file.delete()
        }
    }
}
