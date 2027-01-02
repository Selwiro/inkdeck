package ink.inkdeck

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ink.inkdeck.R
import ink.inkdeck.data.AppLocale
import ink.inkdeck.data.BackupKind
import ink.inkdeck.data.BackupSummary
import ink.inkdeck.data.DeckNode
import ink.inkdeck.data.ImportResult
import ink.inkdeck.data.SearchCardRow
import ink.inkdeck.data.SearchPage
import ink.inkdeck.data.exportFileName
import ink.inkdeck.data.isColpkgFileName
import ink.inkdeck.data.isValidColpkg
import ink.inkdeck.data.pruneBackups
import ink.inkdeck.importing.ImportFailure
import ink.inkdeck.importing.StagedPackage
import ink.inkdeck.rslib.RslibException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 顶层页面。放在 ViewModel 里，转屏/改字号等配置变更不会把用户踢回首页。 */
enum class Screen {
    DECKS, CARDS, CARD, REVIEW, IMPORT, STATS, SETTINGS,
    BACKUP, SUSPENDED, ABOUT, DECK_OPTIONS, SEARCH, STORAGE, KEY_TEST, SYNC,
}

/** 导入页状态。 */
sealed interface ImportUiState {
    data object Idle : ImportUiState
    data class Copying(val copied: Long, val total: Long) : ImportUiState
    data class ConfirmImport(val staged: StagedPackage) : ImportUiState
    data class ConfirmDuplicate(val staged: StagedPackage) : ImportUiState
    data class Importing(val stage: String, val seconds: Int) : ImportUiState
    /** 取消请求已发出，仍占用导入入口直到旧任务真正结束。 */
    data object Cancelling : ImportUiState
    data class Done(val result: ImportResult, val cards: Int) : ImportUiState
    data class Failed(val message: String) : ImportUiState
}

/** 备份页状态：自动/手动备份与两种导出共用一条后台串行通道。 */
sealed interface BackupUiState {
    data object Idle : BackupUiState
    data object BackingUp : BackupUiState
    data class BackupDone(val name: String) : BackupUiState
    data class Exporting(val kind: BackupKind) : BackupUiState
    data class ExportDone(val kind: BackupKind, val name: String, val cards: Int) : BackupUiState
    data object Restoring : BackupUiState
    data class Restored(val name: String) : BackupUiState
    data class Failed(val message: String, val autoBackup: Boolean = false) : BackupUiState
}

/**
 * 界面级状态：当前页面、牌组、分页位置与导入任务。
 *
 * 之前这些都放在 `remember` 里，转屏或系统字号变化会重建 Activity，直接掉回牌组列表。
 * ViewModel 让导航与导入任务跨配置变更存活；导入协程也放在 viewModelScope，
 * 转屏不会取消复制/入库。
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as InkdeckApp
    private val repository get() = app.repository
    private val importer get() = app.importer

    var screen by mutableStateOf(Screen.DECKS)
        private set

    var deck by mutableStateOf<DeckNode?>(null)
        private set

    /** 只读牌组选项页的目标牌组（不改变学习页的当前牌组）。 */
    var optionsDeck by mutableStateOf<DeckNode?>(null)
        private set

    var cardId by mutableStateOf<Long?>(null)
        private set

    /** 牌组列表页码；从学习页返回时保持。 */
    var deckPage by mutableIntStateOf(1)

    /** 当前牌组卡片列表页码；换牌组时重置。 */
    var cardPage by mutableIntStateOf(1)

    var importState by mutableStateOf<ImportUiState>(ImportUiState.Idle)
        private set

    /** 从文件管理器分享/打开进来的 uri，进入导入页后由界面消费。 */
    var pendingImportUri by mutableStateOf<Uri?>(null)
        private set

    private var importJob: Job? = null
    private var importRequestSeq = 0L
    /** 只有当前请求可以写 importState；旧请求的取消/进度回调一律丢弃。 */
    private var activeImportRequest = 0L

    /** 导入时是否保留包内学习进度与牌组配置；默认只导入卡片，避免覆盖现有节奏。 */
    var preserveScheduling by mutableStateOf(false)
        private set

    fun updatePreserveScheduling(value: Boolean) {
        preserveScheduling = value
    }

    /** 暂停卡片页的返回目标（可能从统计页或搜索页进入）。 */
    private var suspendedReturn by mutableStateOf(Screen.STATS)

    /** 搜索页状态放在 ViewModel：转屏/改字号不会丢查询与当前页结果。 */
    var searchInput by mutableStateOf("")
    var searchRequestQuery by mutableStateOf<String?>(null)
    var searchPage by mutableIntStateOf(1)
    var searchReloadKey by mutableIntStateOf(0)
    var searchData by mutableStateOf<SearchPage?>(null)
    var searchLoading by mutableStateOf(false)
    var searchError by mutableStateOf<String?>(null)
    var searchSelected by mutableStateOf<SearchCardRow?>(null)

    /** 导出范围；默认整个集合，备份页可显式选择最近学习过的牌组。 */
    var exportDeck by mutableStateOf<DeckNode?>(null)
        private set

    fun chooseExportDeck(value: DeckNode?) {
        exportDeck = value
    }

    var backupState by mutableStateOf<BackupUiState>(BackupUiState.Idle)
        private set

    var backupSummary by mutableStateOf(BackupSummary(emptyList(), null))
        private set

    private var backupJob: Job? = null
    private var exportJob: Job? = null
    private var restoreJob: Job? = null

    private fun backupWorkActive(): Boolean =
        backupJob?.isActive == true || exportJob?.isActive == true || restoreJob?.isActive == true

    val importBusy: Boolean
        get() = importState is ImportUiState.Copying ||
            importState is ImportUiState.Importing ||
            importState is ImportUiState.Cancelling

    fun openDeck(value: DeckNode) {
        deck = value
        cardPage = 1
        screen = Screen.REVIEW
    }

    fun openDeckOptions(value: DeckNode) {
        optionsDeck = value
        screen = Screen.DECK_OPTIONS
    }

    fun openSearch() {
        screen = Screen.SEARCH
    }

    fun openCards() {
        if (deck != null) screen = Screen.CARDS
    }

    fun openReview() {
        if (deck != null) screen = Screen.REVIEW
    }

    fun openCard(value: Long) {
        cardId = value
        screen = Screen.CARD
    }

    fun back() {
        screen = when (screen) {
            Screen.CARD -> Screen.CARDS
            Screen.CARDS -> Screen.REVIEW
            Screen.REVIEW -> Screen.DECKS
            Screen.SETTINGS -> Screen.DECKS
            Screen.BACKUP -> Screen.SETTINGS
            Screen.ABOUT -> Screen.SETTINGS
            Screen.SUSPENDED -> suspendedReturn
            Screen.DECK_OPTIONS -> Screen.DECKS
            Screen.SEARCH -> Screen.DECKS
            Screen.STORAGE -> Screen.SETTINGS
            Screen.KEY_TEST -> Screen.SETTINGS
            Screen.SYNC -> Screen.SETTINGS
            // 导入/复制进行中不允许用返回键离开。
            Screen.IMPORT -> if (importBusy) screen else Screen.DECKS
            Screen.STATS -> Screen.DECKS
            Screen.DECKS -> Screen.DECKS
        }
    }

    fun openDecks() {
        screen = Screen.DECKS
    }

    fun openStats() {
        screen = Screen.STATS
    }

    fun openSettings() {
        screen = Screen.SETTINGS
    }

    fun openStorage() {
        screen = Screen.STORAGE
    }

    fun openKeyTest() {
        screen = Screen.KEY_TEST
    }

    fun openSync() {
        screen = Screen.SYNC
    }

    /** 集合内容被导入/同步改变后，旧的检索结果与缓存不再可信。 */
    fun invalidateSearch() {
        searchInput = ""
        searchRequestQuery = null
        searchData = null
        searchError = null
        searchSelected = null
        searchLoading = false
    }

    /** 全量下载/恢复集合后清空页面状态，回牌组首页。 */
    fun resetAfterCollectionChange() {
        deck = null
        cardId = null
        optionsDeck = null
        cardPage = 1
        deckPage = 1
        invalidateSearch()
        screen = Screen.DECKS
    }

    fun openBackup() {
        // 备份页可能整库导出（会关闭并重开后端）或导入等其它写操作；离开复习前清空
        // 本地撤销栈，避免回来时与后端 undo 栈顶部不是同一次操作。
        app.reviewSession.clearUndo()
        exportDeck = null
        screen = Screen.BACKUP
        refreshBackupSummary()
        ensureDailyBackup()
    }

    fun openSuspended() {
        // 暂停卡片页会调用 Restore… 写操作，同样清空本地撤销历史。
        app.reviewSession.clearUndo()
        if (screen != Screen.SUSPENDED) suspendedReturn = screen
        screen = Screen.SUSPENDED
    }

    fun openAbout() {
        screen = Screen.ABOUT
    }

    fun refreshBackupSummary() {
        backupSummary = app.backupStore.summary()
    }

    /**
     * 每日自动备份：App 每次启动/回到前台调用。今天已成功过就直接跳过；
     * 失败不记成功日期，下次回前台重试，且永远不阻塞复习（后台协程）。
     */
    fun ensureDailyBackup() {
        if (!app.backupStore.dueToday()) {
            refreshBackupSummary()
            return
        }
        if (backupWorkActive()) return
        backupJob = viewModelScope.launch {
            backupState = BackupUiState.BackingUp
            val store = app.backupStore
            try {
                val ok = withContext(Dispatchers.IO) {
                    store.backupDir.mkdirs()
                    repository.createBackup(store.backupDir.absolutePath, force = true).also {
                        pruneBackups(store.backupDir)
                    }
                }
                if (ok) store.markSuccess()
                refreshBackupSummary()
                backupState = if (ok) {
                    BackupUiState.BackupDone(store.summary().latest?.name.orEmpty())
                } else {
                    BackupUiState.Failed("backend skipped backup", autoBackup = true)
                }
            } catch (cancelled: CancellationException) {
                backupState = BackupUiState.Idle
                throw cancelled
            } catch (error: Exception) {
                refreshBackupSummary()
                backupState = BackupUiState.Failed(
                    error.message ?: error::class.simpleName.orEmpty(),
                    autoBackup = true,
                )
            }
        }
    }

    /** 手动立即备份（同样保留最近 5 份）。 */
    fun backupNow() {
        if (backupWorkActive()) return
        backupJob = viewModelScope.launch {
            backupState = BackupUiState.BackingUp
            val store = app.backupStore
            try {
                val ok = withContext(Dispatchers.IO) {
                    store.backupDir.mkdirs()
                    repository.createBackup(store.backupDir.absolutePath, force = true).also {
                        pruneBackups(store.backupDir)
                    }
                }
                refreshBackupSummary()
                backupState = if (ok) {
                    store.markSuccess()
                    BackupUiState.BackupDone(store.summary().latest?.name.orEmpty())
                } else {
                    BackupUiState.Failed("backend skipped backup")
                }
            } catch (cancelled: CancellationException) {
                backupState = BackupUiState.Idle
                throw cancelled
            } catch (error: Exception) {
                backupState = BackupUiState.Failed(error.message ?: error::class.simpleName.orEmpty())
            }
        }
    }

    /**
     * 导出到用户通过 SAF 选定的 uri。先导出到私有 cache 临时文件，再整文件拷贝；
     * 后端调用与文件拷贝都不在主线程。用户可离开备份页去复习，Job 在 ViewModel 上继续。
     */
    fun startExport(kind: BackupKind, uri: Uri) {
        if (backupWorkActive()) return
        exportJob = viewModelScope.launch {
            backupState = BackupUiState.Exporting(kind)
            val name = exportFileName(kind)
            val tempDir = File(app.cacheDir, "exports").apply { mkdirs() }
            val temp = File(tempDir, name)
            try {
                val cards = when (kind) {
                    BackupKind.APKG -> repository.exportApkg(temp.absolutePath, exportDeck?.id)
                    BackupKind.COLPKG -> {
                        repository.exportColpkg(temp.absolutePath)
                        0
                    }
                }
                withContext(Dispatchers.IO) {
                    val output = runCatching {
                        app.contentResolver.openOutputStream(uri, "wt")
                    }.getOrNull() ?: app.contentResolver.openOutputStream(uri)
                        ?: error("cannot open output")
                    output.use { target ->
                        temp.inputStream().use { source -> source.copyTo(target) }
                    }
                }
                backupState = BackupUiState.ExportDone(kind, name, cards)
            } catch (cancelled: CancellationException) {
                backupState = BackupUiState.Idle
                throw cancelled
            } catch (error: Exception) {
                backupState = BackupUiState.Failed(error.message ?: error::class.simpleName.orEmpty())
            } finally {
                temp.delete()
            }
        }
    }

    /** 从本机备份文件恢复整库；恢复前自动导出一份当前库（含媒体）作为安全备份。 */
    fun restoreFromFile(file: File) {
        if (backupWorkActive()) return
        restoreJob = viewModelScope.launch {
            backupState = BackupUiState.Restoring
            try {
                withContext(Dispatchers.IO) { restoreInternal(file) }
                backupState = BackupUiState.Restored(file.name)
            } catch (cancelled: CancellationException) {
                backupState = BackupUiState.Idle
                throw cancelled
            } catch (error: Exception) {
                backupState = BackupUiState.Failed(error.message ?: error::class.simpleName.orEmpty())
            }
        }
    }

    /** 从 SAF 选中的外部 .colpkg 恢复；先复制到私有 cache 再走同一恢复流程。 */
    fun restoreFromUri(uri: Uri) {
        if (backupWorkActive()) return
        restoreJob = viewModelScope.launch {
            backupState = BackupUiState.Restoring
            val displayName = queryDisplayName(uri)
            if (!isColpkgFileName(displayName)) {
                backupState = BackupUiState.Failed(
                    AppLocale.wrap(getApplication()).getString(R.string.restore_not_colpkg),
                )
                return@launch
            }
            val temp = File(app.cacheDir, "restore-${UUID.randomUUID()}.colpkg")
            try {
                withContext(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("cannot open restore file")
                    input.use { source ->
                        temp.outputStream().use { sink -> source.copyTo(sink) }
                    }
                    restoreInternal(temp)
                }
                backupState = BackupUiState.Restored(displayName ?: "backup.colpkg")
            } catch (cancelled: CancellationException) {
                backupState = BackupUiState.Idle
                throw cancelled
            } catch (error: Exception) {
                backupState = BackupUiState.Failed(error.message ?: error::class.simpleName.orEmpty())
            } finally {
                temp.delete()
            }
        }
    }

    /** SAF 选择结果的可读文件名；拿不到时回退到 uri 末段，仍拿不到则返回 null。 */
    private fun queryDisplayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private suspend fun restoreInternal(file: File) {
        if (!isValidColpkg(file)) {
            error(AppLocale.wrap(getApplication()).getString(R.string.restore_invalid_package))
        }
        val safetyDir = File(app.filesDir, "safety").apply { mkdirs() }
        val safety = File(safetyDir, "safety-${System.currentTimeMillis()}.colpkg")
        // 先导出当前库（含媒体）；失败则不动当前集合。
        repository.exportColpkg(safety.absolutePath)
        try {
            repository.restoreColpkg(file.absolutePath)
        } catch (error: Exception) {
            // 上游先写临时集合并原子替换，失败时旧集合通常仍在；这里再做一次回退兜底。
            runCatching { repository.restoreColpkg(safety.absolutePath) }
            throw error
        }
        pruneSafety(safetyDir)
        app.reviewSession.clear()
        app.reviewEngine.reset()
        withContext(Dispatchers.Main.immediate) {
            deck = null
            cardId = null
            optionsDeck = null
            cardPage = 1
            deckPage = 1
            invalidateSearch()
            refreshBackupSummary()
            screen = Screen.DECKS
        }
    }

    private fun pruneSafety(dir: File) {
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("safety-") && it.name.endsWith(".colpkg") }
            ?.sortedByDescending { it.name }
            ?.drop(2)
            ?.forEach { it.delete() }
    }

    fun openImport(uri: Uri? = null) {
        // 导入是写操作（可能改变后端 undo 栈），清空本地撤销历史。
        app.reviewSession.clearUndo()
        if (uri != null) pendingImportUri = uri
        screen = Screen.IMPORT
    }

    /** 取走一次待导入 uri（界面在进入导入页后调用）。 */
    fun takePendingImportUri(): Uri? = pendingImportUri.also { pendingImportUri = null }

    fun startImport(uri: Uri) {
        if (importBusy ||
            importState is ImportUiState.ConfirmDuplicate ||
            importState is ImportUiState.ConfirmImport
        ) return
        val requestId = ++importRequestSeq
        activeImportRequest = requestId
        importState = ImportUiState.Copying(0, 0)
        importJob = viewModelScope.launch {
            try {
                val staged = importer.stage(uri) { copied, total ->
                    withContext(Dispatchers.Main.immediate) {
                        if (requestId == activeImportRequest) {
                            importState = ImportUiState.Copying(copied, total)
                        }
                    }
                }
                if (requestId != activeImportRequest) return@launch
                if (staged.alreadyImported) {
                    importState = ImportUiState.ConfirmDuplicate(staged)
                } else {
                    importState = ImportUiState.ConfirmImport(staged)
                }
            } catch (cancelled: CancellationException) {
                if (requestId == activeImportRequest) {
                    importState = ImportUiState.Idle
                    activeImportRequest = 0
                }
                throw cancelled
            } catch (error: ImportFailure) {
                if (requestId == activeImportRequest) {
                    importState = ImportUiState.Failed(error.message.orEmpty())
                    activeImportRequest = 0
                }
            } catch (error: SecurityException) {
                if (requestId == activeImportRequest) {
                    importState = ImportUiState.Failed(
                        AppLocale.wrap(getApplication()).getString(
                            R.string.import_err_permission,
                            error.message ?: error::class.simpleName.orEmpty(),
                        ),
                    )
                    activeImportRequest = 0
                }
            } catch (error: Exception) {
                if (requestId == activeImportRequest) {
                    importState = ImportUiState.Failed(
                        AppLocale.wrap(getApplication()).getString(
                            R.string.import_err_copy_failed_detail,
                            error.message ?: error::class.simpleName.orEmpty(),
                        ),
                    )
                    activeImportRequest = 0
                }
            }
        }
    }

    fun confirmImport() {
        if (importBusy) return
        val staged = when (val state = importState) {
            is ImportUiState.ConfirmDuplicate -> state.staged
            is ImportUiState.ConfirmImport -> state.staged
            else -> return
        }
        val requestId = activeImportRequest.takeIf { it != 0L } ?: return
        // 先切到 Importing，避免连点两次各起一个导入协程。
        importState = ImportUiState.Importing("", 0)
        importJob = viewModelScope.launch {
            performImport(requestId, staged)
        }
    }

    fun discardImport() {
        val staged = when (val state = importState) {
            is ImportUiState.ConfirmDuplicate -> state.staged
            is ImportUiState.ConfirmImport -> state.staged
            else -> return
        }
        importer.discard(staged)
        activeImportRequest = 0
        importState = ImportUiState.Idle
    }

    fun cancelCopy() {
        if (importState !is ImportUiState.Copying) return
        importState = ImportUiState.Cancelling
        importJob?.cancel()
    }

    fun cancelImport() {
        if (importState !is ImportUiState.Importing) return
        importState = ImportUiState.Cancelling
        // 只请求后端中断；实际的状态变化等 import() 抛 Interrupted 后统一处理。
        viewModelScope.launch { importer.cancel() }
    }

    fun resetImport() {
        if (importBusy) return
        importJob?.cancel()
        importJob = null
        activeImportRequest = 0
        importState = ImportUiState.Idle
    }

    private suspend fun performImport(requestId: Long, staged: StagedPackage) {
        if (requestId != activeImportRequest) return
        importState = ImportUiState.Importing("", 0)
        val ticker = viewModelScope.launch {
            var seconds = 0
            while (true) {
                delay(1000)
                seconds++
                if (requestId == activeImportRequest) {
                    val current = importState
                    if (current is ImportUiState.Importing) {
                        importState = current.copy(seconds = seconds)
                    }
                }
            }
        }
        try {
            val result = importer.import(staged, preserveScheduling, { stage ->
                withContext(Dispatchers.Main.immediate) {
                    if (requestId == activeImportRequest) {
                        val current = importState
                        if (current is ImportUiState.Importing) {
                            importState = current.copy(stage = stage)
                        }
                    }
                }
            })
            val cards = runCatching { repository.cardCount() }.getOrDefault(0)
            if (requestId == activeImportRequest) {
                invalidateSearch()
                importState = ImportUiState.Done(result, cards)
                activeImportRequest = 0
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: ImportFailure) {
            if (requestId == activeImportRequest) {
                importState = ImportUiState.Failed(error.message.orEmpty())
                activeImportRequest = 0
            }
        } catch (error: RslibException) {
            if (requestId == activeImportRequest) {
                importState = ImportUiState.Failed(userMessage(error))
                activeImportRequest = 0
            }
        } catch (error: Exception) {
            if (requestId == activeImportRequest) {
                importState = ImportUiState.Failed(
                    AppLocale.wrap(getApplication()).getString(
                        R.string.import_err_import_failed_detail,
                        error.message ?: error::class.simpleName.orEmpty(),
                    ),
                )
                activeImportRequest = 0
            }
        } finally {
            ticker.cancel()
        }
    }

    override fun onCleared() {
        activeImportRequest = 0
        importJob?.cancel()
        super.onCleared()
    }

    private fun userMessage(error: RslibException): String {
        val context = AppLocale.wrap(getApplication())
        return when (error.kind) {
            RslibException.Kind.IO_ERROR, RslibException.Kind.OS_ERROR ->
                context.getString(R.string.import_err_io_detail, error.message)

            RslibException.Kind.DB_ERROR ->
                context.getString(R.string.import_err_db_detail, error.message)

            RslibException.Kind.INVALID_INPUT ->
                context.getString(R.string.import_err_invalid_detail, error.message)

            RslibException.Kind.IMPORT_ERROR ->
                context.getString(R.string.import_err_rejected_detail, error.message)

            else -> context.getString(R.string.import_err_import_failed_detail, error.message)
        }
    }
}
