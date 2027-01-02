package ink.inkdeck.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import ink.inkdeck.BackupUiState
import ink.inkdeck.MainViewModel
import ink.inkdeck.R
import ink.inkdeck.data.BackupFile
import ink.inkdeck.data.BackupKind
import ink.inkdeck.data.BackupStore
import ink.inkdeck.data.DeckNode
import ink.inkdeck.data.exportFileName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.io.File

/**
 * 备份、导出与恢复页（T033/T050）：三页固定展示，音量键/分页条翻页。
 *
 * 第 1 页「每日自动备份」：最近时间 + 路径 + 保留份数 + 立即备份；
 * 第 2 页「导出」：整个集合或选定牌组的 .apkg（含调度与媒体）与整库 .colpkg（含媒体）；
 * 第 3 页「恢复」：本机备份或外部 .colpkg，恢复前自动做安全备份。
 * 所有任务在 ViewModel 后台协程里串行执行，可返回继续复习，失败只在本页提示。
 */
@Composable
fun BackupScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
) {
    val state = viewModel.backupState
    val summary = viewModel.backupSummary
    val deck = viewModel.deck
    var page by remember { mutableIntStateOf(1) }
    var pendingRestore by remember { mutableStateOf<File?>(null) }
    val timeFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }

    val apkgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) viewModel.startExport(BackupKind.APKG, uri)
    }
    val colpkgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) viewModel.startExport(BackupKind.COLPKG, uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.restoreFromUri(uri)
    }

    DisposableEffect(page) {
        HardwareKeys.onVolumeDown = {
            if (page < 3) page += 1
            true
        }
        HardwareKeys.onVolumeUp = {
            if (page > 1) page -= 1
            true
        }
        onDispose {
            HardwareKeys.onVolumeDown = null
            HardwareKeys.onVolumeUp = null
        }
    }

    val running = state is BackupUiState.BackingUp ||
        state is BackupUiState.Exporting ||
        state is BackupUiState.Restoring

    InkPageScaffold(
        title = stringResource(R.string.backup_title),
        onBack = onBack,
        bottomBar = {
            Column {
                InkDivider()
                PagerBar(
                    page = page,
                    pageCount = 3,
                    onPrev = { page = (page - 1).coerceAtLeast(1) },
                    onNext = { page = (page + 1).coerceAtMost(3) },
                    modifier = Modifier.padding(horizontal = inkDp(20.dp)),
                )
                Spacer(Modifier.height(inkDp(4.dp)))
            }
        },
    ) {
        Spacer(Modifier.height(inkDp(12.dp)))
        when (page) {
            1 -> AutoBackupPage(
                state = state,
                latestTime = summary.latest?.let { timeFormat.format(Date(it.modifiedAt)) },
                latestPath = summary.latest?.path,
                kept = summary.files.size.coerceAtMost(BackupStore.MAX_BACKUPS),
                running = running,
                onBackupNow = viewModel::backupNow,
            )
            2 -> ExportPage(
                state = state,
                deck = deck,
                viewModel = viewModel,
                running = running,
                onExportApkg = { apkgLauncher.launch(exportFileName(BackupKind.APKG)) },
                onExportColpkg = { colpkgLauncher.launch(exportFileName(BackupKind.COLPKG)) },
            )
            else -> RestorePage(
                state = state,
                backups = summary.files,
                pending = pendingRestore,
                running = running,
                onPick = { pendingRestore = it },
                onPickFile = { restoreLauncher.launch(arrayOf("*/*")) },
                onConfirm = {
                    pendingRestore?.let(viewModel::restoreFromFile)
                    pendingRestore = null
                },
                onCancel = { pendingRestore = null },
            )
        }
    }
}

@Composable
private fun RestorePage(
    state: BackupUiState,
    backups: List<BackupFile>,
    pending: File?,
    running: Boolean,
    onPick: (File?) -> Unit,
    onPickFile: () -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.backup_restore_title))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(text = stringResource(R.string.backup_restore_note), size = 14.sp)
    Spacer(Modifier.height(inkDp(8.dp)))
    if (pending != null) {
        InkText(
            text = stringResource(R.string.backup_restore_confirm_title),
            size = 20.sp,
            weight = FontWeight.Bold,
        )
        Spacer(Modifier.height(inkDp(6.dp)))
        InkText(
            text = stringResource(R.string.backup_restore_confirm_body, pending.name),
            size = 16.sp,
        )
        Spacer(Modifier.height(inkDp(12.dp)))
        if (running) {
            InkText(text = stringResource(R.string.backup_restoring), size = 18.sp)
        } else {
            InkPrimaryButton(
                label = stringResource(R.string.backup_restore_confirm),
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(inkDp(8.dp)))
            InkOutlineButton(
                label = stringResource(R.string.backup_restore_cancel),
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        return
    }
    if (running) {
        InkText(text = stringResource(R.string.backup_restoring), size = 18.sp)
    } else {
        InkOutlineButton(
            label = stringResource(R.string.backup_restore_pick),
            onClick = onPickFile,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(inkDp(8.dp)))
    if (backups.isEmpty()) {
        InkText(text = stringResource(R.string.backup_restore_none), size = 16.sp)
    } else {
        backups.take(3).forEach { file ->
            InkListRow(onClick = { if (!running) onPick(File(file.path)) }) {
                Column(modifier = Modifier.weight(1f)) {
                    InkText(text = file.name, size = 16.sp, maxLines = 1)
                    InkText(
                        text = formatBackupSize(file.sizeBytes),
                        size = 14.sp,
                    )
                }
            }
        }
        if (backups.size > 3) {
            InkText(text = stringResource(R.string.backup_restore_recent_note), size = 14.sp)
        }
    }
    Spacer(Modifier.height(inkDp(8.dp)))
    when (state) {
        is BackupUiState.Restored -> InkText(
            text = stringResource(R.string.backup_restored, state.name),
            size = 14.sp,
        )
        is BackupUiState.Failed -> InkText(
            text = stringResource(R.string.restore_failed, state.message),
            size = 14.sp,
        )
        else -> Unit
    }
}

@Composable
private fun AutoBackupPage(
    state: BackupUiState,
    latestTime: String?,
    latestPath: String?,
    kept: Int,
    running: Boolean,
    onBackupNow: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.backup_section_auto))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(text = stringResource(R.string.backup_auto_note), size = 14.sp)
    Spacer(Modifier.height(inkDp(8.dp)))
    if (latestTime == null || latestPath == null) {
        InkText(
            text = stringResource(R.string.backup_none),
            size = 18.sp,
            weight = FontWeight.Medium,
        )
    } else {
        InkText(text = latestTime, size = 18.sp, weight = FontWeight.Medium)
        Spacer(Modifier.height(inkDp(2.dp)))
        InkText(text = stringResource(R.string.backup_path, latestPath), size = 14.sp)
    }
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(
        text = stringResource(R.string.backup_keep, kept, BackupStore.MAX_BACKUPS),
        size = 14.sp,
    )
    Spacer(Modifier.height(inkDp(10.dp)))
    if (state is BackupUiState.BackingUp) {
        InkText(text = stringResource(R.string.backup_running), size = 18.sp)
    } else {
        InkOutlineButton(
            label = stringResource(R.string.backup_now),
            onClick = onBackupNow,
            modifier = Modifier.fillMaxWidth(),
            textSize = 18.sp,
            enabled = !running,
        )
    }
    Spacer(Modifier.height(inkDp(12.dp)))
    when (state) {
        is BackupUiState.BackupDone -> InkText(
            text = stringResource(R.string.backup_done, state.name),
            size = 14.sp,
        )

        is BackupUiState.Failed -> if (state.autoBackup) {
            InkText(text = stringResource(R.string.backup_auto_failed), size = 14.sp)
        } else {
            InkText(
                text = stringResource(R.string.export_failed, state.message),
                size = 14.sp,
            )
        }

        else -> InkText(text = stringResource(R.string.backup_idle_hint), size = 14.sp)
    }
}

@Composable
private fun ExportPage(
    state: BackupUiState,
    deck: DeckNode?,
    viewModel: MainViewModel,
    running: Boolean,
    onExportApkg: () -> Unit,
    onExportColpkg: () -> Unit,
) {
    val scopeDeck = viewModel.exportDeck
    InkSectionTitle(stringResource(R.string.export_scope_title))
    Spacer(Modifier.height(inkDp(4.dp)))
    Row(modifier = Modifier.fillMaxWidth()) {
        InkChoice(
            label = stringResource(R.string.export_scope_whole),
            selected = scopeDeck == null,
            onClick = { viewModel.chooseExportDeck(null) },
            modifier = Modifier.weight(1f),
        )
        if (deck != null) {
            Spacer(Modifier.width(8.dp))
            InkChoice(
                label = stringResource(R.string.export_scope_deck, deck.leafName),
                selected = scopeDeck?.id == deck.id,
                onClick = { viewModel.chooseExportDeck(deck) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    Spacer(Modifier.height(inkDp(8.dp)))
    InkSectionTitle(stringResource(R.string.export_apkg_title))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(
        text = if (scopeDeck != null) {
            stringResource(R.string.export_apkg_scope_deck, scopeDeck.fullName)
        } else {
            stringResource(R.string.export_apkg_scope_all)
        },
        size = 14.sp,
    )
    Spacer(Modifier.height(inkDp(8.dp)))
    val apkgExporting = (state as? BackupUiState.Exporting)?.kind == BackupKind.APKG
    if (apkgExporting) {
        InkText(text = stringResource(R.string.export_running_apkg), size = 18.sp)
    } else {
        InkOutlineButton(
            label = stringResource(R.string.export_apkg_button),
            onClick = onExportApkg,
            modifier = Modifier.fillMaxWidth(),
            textSize = 18.sp,
            enabled = !running,
        )
    }

    Spacer(Modifier.height(inkDp(20.dp)))
    InkSectionTitle(stringResource(R.string.export_colpkg_title))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(text = stringResource(R.string.export_colpkg_note), size = 14.sp)
    Spacer(Modifier.height(inkDp(8.dp)))
    val colpkgExporting = (state as? BackupUiState.Exporting)?.kind == BackupKind.COLPKG
    if (colpkgExporting) {
        InkText(text = stringResource(R.string.export_running_colpkg), size = 18.sp)
    } else {
        InkOutlineButton(
            label = stringResource(R.string.export_colpkg_button),
            onClick = onExportColpkg,
            modifier = Modifier.fillMaxWidth(),
            textSize = 18.sp,
            enabled = !running,
        )
    }

    Spacer(Modifier.height(inkDp(12.dp)))
    when (state) {
        is BackupUiState.ExportDone -> InkText(
            text = if (state.kind == BackupKind.APKG) {
                stringResource(R.string.export_done_apkg, state.cards, state.name)
            } else {
                stringResource(R.string.export_done_colpkg, state.name)
            },
            size = 14.sp,
        )

        is BackupUiState.Failed -> if (state.autoBackup) {
            InkText(text = stringResource(R.string.backup_auto_failed), size = 14.sp)
        } else {
            InkText(
                text = stringResource(R.string.export_failed, state.message),
                size = 14.sp,
            )
        }

        else -> InkText(text = stringResource(R.string.backup_idle_hint), size = 14.sp)
    }
}


private fun formatBackupSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
