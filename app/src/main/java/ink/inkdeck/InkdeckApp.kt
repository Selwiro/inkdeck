package ink.inkdeck

import android.app.Application
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.BackupStore
import ink.inkdeck.data.RepositoryReviewDataSource
import ink.inkdeck.data.ReviewEngine
import ink.inkdeck.data.ReviewSessionStore
import ink.inkdeck.data.RepositorySyncDataSource
import ink.inkdeck.data.SettingsStore
import ink.inkdeck.data.SyncAuthStore
import ink.inkdeck.data.SyncEngine
import ink.inkdeck.data.SyncHost
import ink.inkdeck.importing.PackageImporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * 进程级单例：一个后端句柄、一个导入器。
 *
 * 后端（rslib）本身是全局状态（一个集合只能开一次），放在 Application 里比
 * 放在 Activity/ViewModel 里安全：转屏、返回都不会重复打开集合。
 */
class InkdeckApp : Application() {

    val repository: AnkiRepository by lazy { AnkiRepository(this) }

    val importer: PackageImporter by lazy { PackageImporter(this, repository) }

    val settings: SettingsStore by lazy { SettingsStore(this) }

    val reviewSession: ReviewSessionStore by lazy { ReviewSessionStore(this) }

    val backupStore: BackupStore by lazy { BackupStore(this) }

    /** 复习写路径的进程级状态机：离开页面/旋转不会取消已发起的写库。 */
    val syncAuthStore: SyncAuthStore by lazy { SyncAuthStore(this) }

    val syncEngine: SyncEngine by lazy {
        SyncEngine(
            data = RepositorySyncDataSource(repository),
            storage = syncAuthStore,
            host = object : SyncHost {
                override suspend fun backupCurrent(): File {
                    val dir = File(filesDir, "safety").apply { mkdirs() }
                    val file = File(dir, "sync-${System.currentTimeMillis()}.colpkg")
                    repository.exportColpkg(file.absolutePath)
                    return file
                }

                override suspend fun restoreBackup(file: File) {
                    repository.restoreColpkg(file.absolutePath)
                }

                override fun onCollectionReplaced() {
                    reviewSession.clear()
                    reviewEngine.reset()
                }
            },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }

    val reviewEngine: ReviewEngine by lazy {
        ReviewEngine(
            data = RepositoryReviewDataSource(repository),
            session = reviewSession,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }
}
