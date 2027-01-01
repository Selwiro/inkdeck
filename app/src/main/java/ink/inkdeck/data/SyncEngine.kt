package ink.inkdeck.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

enum class SyncRequired { NO_CHANGES, NORMAL_SYNC, FULL_SYNC, FULL_DOWNLOAD, FULL_UPLOAD }

data class SyncCollectionResult(
    val required: SyncRequired,
    val serverMediaUsn: Int,
    val serverMessage: String,
    val newEndpoint: String?,
    val hostNumber: Int,
)

data class MediaSyncSnapshot(
    val active: Boolean,
    val checked: String,
    val added: String,
    val removed: String,
)

data class SyncProgressSnapshot(
    val normalStage: String? = null,
    val normalAdded: String? = null,
    val normalRemoved: String? = null,
    val fullTransferred: Int? = null,
    val fullTotal: Int? = null,
)

/** 同步所需的集合/网络能力；AnkiRepository 适配实现，测试可用 fake。 */
interface SyncDataSource {
    suspend fun login(username: String, password: String, endpoint: String?): SyncAuthConfig
    suspend fun syncCollection(auth: SyncAuthConfig, syncMedia: Boolean = true): SyncCollectionResult
    suspend fun fullUploadOrDownload(auth: SyncAuthConfig, upload: Boolean, serverUsn: Int? = null)
    suspend fun mediaSyncStatus(): MediaSyncSnapshot
    suspend fun syncMedia(auth: SyncAuthConfig)
    suspend fun abortSync()
    suspend fun abortMediaSync()
}

/** 全量下载前安全备份与下载后的本地状态重置。 */
interface SyncHost {
    suspend fun backupCurrent(): File
    suspend fun restoreBackup(file: File)
    fun onCollectionReplaced()
}

sealed interface SyncState {
    data object LoggedOut : SyncState
    data object LoggingIn : SyncState
    data object Idle : SyncState
    data object Syncing : SyncState
    data object SyncingMedia : SyncState
    data class FullSyncRequired(
        val required: SyncRequired,
        val serverMediaUsn: Int,
        val serverMessage: String,
    ) : SyncState
    data class Success(val message: String, val collectionReplaced: Boolean = false) : SyncState
    data class Failed(val message: String) : SyncState
}

/**
 * 手动同步状态机。同步保持本地优先：只有用户点“立即同步/确认”才会发起网络请求；
 * 全量下载前先做安全备份，失败时尝试回退。
 */
class SyncEngine(
    private val data: SyncDataSource,
    private val storage: SyncAuthStorage,
    private val host: SyncHost,
    private val scope: CoroutineScope,
    private val pollDelayMs: Long = 500,
) {
    var auth by mutableStateOf(storage.load())
        private set
    var state by mutableStateOf(if (auth == null) SyncState.LoggedOut else SyncState.Idle)
        private set
    var mediaProgress by mutableStateOf<MediaSyncSnapshot?>(null)
        private set
    var serverMessage by mutableStateOf<String?>(null)
        private set

    private var job: Job? = null
    private var pendingFull: SyncState.FullSyncRequired? = null
    private var pollingJob: Job? = null

    fun login(username: String, password: String, endpoint: String? = null) {
        if (job?.isActive == true) return
        if (username.isBlank() || password.isEmpty()) {
            state = SyncState.Failed("请输入 AnkiWeb 邮箱和密码")
            return
        }
        state = SyncState.LoggingIn
        job = scope.launch {
            try {
                val result = data.login(username.trim(), password, endpoint)
                val normalized = result.copy(
                    endpoint = result.endpoint?.takeIf { it.isNotBlank() } ?: endpoint,
                    username = username.trim(),
                )
                storage.save(normalized)
                auth = normalized
                state = SyncState.Idle
            } catch (cancelled: CancellationException) {
                state = SyncState.LoggedOut
                throw cancelled
            } catch (error: Throwable) {
                state = SyncState.Failed(error.message ?: error::class.simpleName.orEmpty())
            }
        }
    }

    fun logout() {
        job?.cancel()
        pollingJob?.cancel()
        storage.clear()
        auth = null
        mediaProgress = null
        pendingFull = null
        serverMessage = null
        state = SyncState.LoggedOut
    }

    fun sync() {
        val currentAuth = auth ?: run {
            state = SyncState.LoggedOut
            return
        }
        if (job?.isActive == true) return
        pendingFull = null
        serverMessage = null
        mediaProgress = null
        state = SyncState.Syncing
        job = scope.launch {
            try {
                // 不使用 SyncCollection 内置的媒体同步：首次同步可能返回账号专属
                // endpoint，内置任务会继续用旧地址；这里先更新 endpoint，再显式同步媒体。
                val result = data.syncCollection(currentAuth, syncMedia = false)
                if (!result.newEndpoint.isNullOrBlank()) updateEndpoint(result.newEndpoint)
                val authForMedia = auth ?: currentAuth
                serverMessage = result.serverMessage.ifBlank { null }
                when (result.required) {
                    SyncRequired.NO_CHANGES, SyncRequired.NORMAL_SYNC -> {
                        data.syncMedia(authForMedia)
                        state = SyncState.SyncingMedia
                        waitForMedia()
                        state = SyncState.Success(
                            if (result.required == SyncRequired.NO_CHANGES) "没有需要同步的更改" else "同步完成",
                        )
                    }
                    else -> {
                        val required = SyncState.FullSyncRequired(
                            required = result.required,
                            serverMediaUsn = result.serverMediaUsn,
                            serverMessage = result.serverMessage,
                        )
                        pendingFull = required
                        state = required
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                state = SyncState.Failed(error.message ?: error::class.simpleName.orEmpty())
            }
        }
    }

    fun confirmFullSync(upload: Boolean) {
        val pending = pendingFull ?: return
        if (pending.required == SyncRequired.FULL_UPLOAD && !upload) return
        if (pending.required == SyncRequired.FULL_DOWNLOAD && upload) return
        val currentAuth = auth ?: return
        if (job?.isActive == true) return
        pendingFull = null
        state = SyncState.Syncing
        job = scope.launch {
            var safety: File? = null
            try {
                if (!upload) safety = host.backupCurrent()
                data.fullUploadOrDownload(currentAuth, upload, pending.serverMediaUsn)
                state = SyncState.SyncingMedia
                waitForMedia()
                if (!upload) {
                    host.onCollectionReplaced()
                    state = SyncState.Success("已从 AnkiWeb 下载全量集合", collectionReplaced = true)
                } else {
                    state = SyncState.Success("已上传本机集合到 AnkiWeb")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (!upload && safety != null) {
                    runCatching { host.restoreBackup(safety) }
                    runCatching { host.onCollectionReplaced() }
                }
                state = SyncState.Failed(error.message ?: error::class.simpleName.orEmpty())
            }
        }
    }

    fun abort() {
        scope.launch {
            runCatching { data.abortSync() }
            runCatching { data.abortMediaSync() }
        }
    }

    fun resetMessage() {
        if (state is SyncState.Success || state is SyncState.Failed) {
            state = if (auth == null) SyncState.LoggedOut else SyncState.Idle
            serverMessage = null
        }
    }

    private suspend fun waitForMedia() {
        val deadline = System.currentTimeMillis() + 10 * 60_000
        var idleChecks = 0
        while (System.currentTimeMillis() < deadline) {
            val status = data.mediaSyncStatus()
            mediaProgress = status
            if (status.active) {
                idleChecks = 0
                state = SyncState.SyncingMedia
                delay(pollDelayMs)
                continue
            }
            if (status.checked.isNotBlank() || status.added.isNotBlank() || status.removed.isNotBlank()) {
                return
            }
            idleChecks++
            if (idleChecks >= 4) return
            delay(pollDelayMs)
        }
        throw IllegalStateException("媒体同步超时")
    }

    private fun updateEndpoint(endpoint: String) {
        val current = auth ?: return
        val updated = current.copy(endpoint = endpoint)
        storage.save(updated)
        auth = updated
    }
}

/** AnkiRepository 的 SyncDataSource 适配器。 */
class RepositorySyncDataSource(private val repository: AnkiRepository) : SyncDataSource {
    override suspend fun login(username: String, password: String, endpoint: String?): SyncAuthConfig =
        repository.syncLogin(username, password, endpoint)

    override suspend fun syncCollection(auth: SyncAuthConfig, syncMedia: Boolean): SyncCollectionResult =
        repository.syncCollection(auth, syncMedia)

    override suspend fun fullUploadOrDownload(auth: SyncAuthConfig, upload: Boolean, serverUsn: Int?) =
        repository.fullUploadOrDownload(auth, upload, serverUsn)

    override suspend fun mediaSyncStatus(): MediaSyncSnapshot = repository.mediaSyncStatus()

    override suspend fun syncMedia(auth: SyncAuthConfig) = repository.syncMedia(auth)

    override suspend fun abortSync() = repository.abortSync()

    override suspend fun abortMediaSync() = repository.abortMediaSync()
}
