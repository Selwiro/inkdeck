package ink.inkdeck.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.MediaCheckResult
import ink.inkdeck.data.StorageStats
import ink.inkdeck.data.StorageStatsReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 媒体与空间管理（T057）：体积、媒体检查、未引用文件清理。 */
@Composable
fun StorageScreen(
    repository: AnkiRepository,
    backupsDir: File,
    safetyDir: File,
    cacheDir: File,
    blocked: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableIntStateOf(1) }
    var stats by remember { mutableStateOf<StorageStats?>(null) }
    var check by remember { mutableStateOf<MediaCheckResult?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadKey) {
        loading = true
        error = null
        runCatching {
            withContext(Dispatchers.IO) {
                val ankiDir = repository.collectionFile.parentFile ?: File(cacheDir, "missing")
                StorageStatsReader.read(ankiDir, backupsDir, safetyDir, cacheDir) to repository.checkMedia()
            }
        }.onSuccess {
            stats = it.first
            check = it.second
        }.onFailure {
            error = it.message ?: it::class.simpleName.orEmpty()
        }
        loading = false
    }

    DisposableEffect(page, confirming) {
        HardwareKeys.onVolumeDown = {
            if (!confirming && page < 3) page += 1
            true
        }
        HardwareKeys.onVolumeUp = {
            if (!confirming && page > 1) page -= 1
            true
        }
        onDispose {
            HardwareKeys.onVolumeDown = null
            HardwareKeys.onVolumeUp = null
        }
    }

    fun cleanUnused() {
        val names = check?.unused.orEmpty()
        if (blocked || busy || names.isEmpty()) return
        busy = true
        message = null
        scope.launch {
            runCatching { repository.trashMediaFiles(names) }
                .onSuccess {
                    message = context.getString(R.string.storage_clean_done, names.size)
                    confirming = false
                    reloadKey++
                }
                .onFailure { error = it.message ?: it::class.simpleName.orEmpty() }
            busy = false
        }
    }

    fun emptyTrash() {
        if (blocked || busy) return
        busy = true
        message = null
        scope.launch {
            runCatching { repository.emptyTrash() }
                .onSuccess {
                    message = context.getString(R.string.storage_trash_emptied)
                    reloadKey++
                }
                .onFailure { error = it.message ?: it::class.simpleName.orEmpty() }
            busy = false
        }
    }

    InkPageScaffold(
        title = stringResource(R.string.storage_title),
        onBack = onBack,
        bottomBar = {
            Column {
                InkDivider()
                PagerBar(
                    page = page,
                    pageCount = 3,
                    onPrev = { if (!confirming) page = (page - 1).coerceAtLeast(1) },
                    onNext = { if (!confirming) page = (page + 1).coerceAtMost(3) },
                    modifier = Modifier.padding(horizontal = inkDp(20.dp)),
                )
                Spacer(Modifier.height(inkDp(4.dp)))
            }
        },
    ) {
        Spacer(Modifier.height(inkDp(12.dp)))
        if (confirming) {
            ConfirmClean(
                count = check?.unused?.size ?: 0,
                busy = busy,
                blocked = blocked,
                onConfirm = ::cleanUnused,
                onCancel = { confirming = false },
            )
            return@InkPageScaffold
        }
        if (message != null) {
            InkText(text = message.orEmpty(), size = 16.sp, weight = FontWeight.Medium)
            Spacer(Modifier.height(inkDp(6.dp)))
        }
        when (page) {
            1 -> OverviewPage(
                stats = stats,
                check = check,
                loading = loading,
                error = error,
                blocked = blocked,
                busy = busy,
                onReload = { reloadKey++ },
                onClean = { confirming = true },
                onEmptyTrash = ::emptyTrash,
                onOpenUnused = { page = 2 },
                onOpenMissing = { page = 3 },
            )
            2 -> FileListPage(
                title = stringResource(R.string.storage_list_unused),
                names = check?.unused.orEmpty(),
                emptyText = stringResource(R.string.storage_no_unused),
            )
            else -> FileListPage(
                title = stringResource(R.string.storage_list_missing),
                names = check?.missing.orEmpty(),
                emptyText = stringResource(R.string.storage_no_missing),
            )
        }
    }
}

@Composable
private fun OverviewPage(
    stats: StorageStats?,
    check: MediaCheckResult?,
    loading: Boolean,
    error: String?,
    blocked: Boolean,
    busy: Boolean,
    onReload: () -> Unit,
    onClean: () -> Unit,
    onEmptyTrash: () -> Unit,
    onOpenUnused: () -> Unit,
    onOpenMissing: () -> Unit,
) {
    if (error != null) {
        InkText(text = stringResource(R.string.storage_error, error), size = 16.sp)
        Spacer(Modifier.height(inkDp(8.dp)))
    }
    InkSectionTitle(stringResource(R.string.storage_section_sizes))
    Spacer(Modifier.height(inkDp(4.dp)))
    if (stats == null) {
        InkText(text = stringResource(R.string.reading_stats), size = 16.sp)
    } else {
        InkKeyValueRow(stringResource(R.string.storage_collection), formatBytes(stats.collectionBytes))
        InkKeyValueRow(stringResource(R.string.storage_media), formatBytes(stats.mediaBytes))
        InkKeyValueRow(stringResource(R.string.storage_backups), formatBytes(stats.backupBytes))
        InkKeyValueRow(stringResource(R.string.storage_safety), formatBytes(stats.safetyBytes))
        InkKeyValueRow(stringResource(R.string.storage_cache), formatBytes(stats.cacheBytes))
    }
    Spacer(Modifier.height(inkDp(8.dp)))
    InkSectionTitle(stringResource(R.string.storage_section_media))
    Spacer(Modifier.height(inkDp(4.dp)))
    if (loading) {
        InkText(text = stringResource(R.string.storage_checking), size = 16.sp)
    } else if (check != null) {
        InkKeyValueRow(
            stringResource(R.string.storage_unused),
            stringResource(R.string.storage_count, check.unused.size),
        )
        InkKeyValueRow(
            stringResource(R.string.storage_missing),
            stringResource(R.string.storage_count, check.missing.size),
        )
        if (blocked) {
            InkText(text = stringResource(R.string.storage_blocked), size = 14.sp)
            Spacer(Modifier.height(inkDp(4.dp)))
        }
        if (busy) {
            InkText(text = stringResource(R.string.storage_working), size = 16.sp)
        } else {
            InkOutlineButton(
                label = stringResource(R.string.storage_recheck),
                onClick = onReload,
                modifier = Modifier.fillMaxWidth(),
                textSize = 16.sp,
            )
            Spacer(Modifier.height(inkDp(4.dp)))
            InkOutlineButton(
                label = stringResource(R.string.storage_clean, check.unused.size),
                onClick = onClean,
                modifier = Modifier.fillMaxWidth(),
                textSize = 16.sp,
                enabled = check.unused.isNotEmpty() && !blocked,
            )
            Spacer(Modifier.height(inkDp(4.dp)))
            InkOutlineButton(
                label = stringResource(R.string.storage_empty_trash),
                onClick = onEmptyTrash,
                modifier = Modifier.fillMaxWidth(),
                textSize = 16.sp,
                enabled = check.haveTrash && !blocked,
            )
        }
        Spacer(Modifier.height(inkDp(4.dp)))
        InkOutlineButton(
            label = stringResource(R.string.storage_open_unused, check.unused.size),
            onClick = onOpenUnused,
            modifier = Modifier.fillMaxWidth(),
            textSize = 16.sp,
        )
        Spacer(Modifier.height(inkDp(4.dp)))
        InkOutlineButton(
            label = stringResource(R.string.storage_open_missing, check.missing.size),
            onClick = onOpenMissing,
            modifier = Modifier.fillMaxWidth(),
            textSize = 16.sp,
        )
    }
}

@Composable
private fun FileListPage(title: String, names: List<String>, emptyText: String) {
    InkSectionTitle(stringResource(R.string.storage_list_count, title, names.size))
    Spacer(Modifier.height(inkDp(6.dp)))
    if (names.isEmpty()) {
        InkText(text = emptyText, size = 16.sp)
        return
    }
    names.take(20).forEach { name ->
        InkText(text = name, size = 16.sp, maxLines = 1)
        Spacer(Modifier.height(inkDp(2.dp)))
    }
    if (names.size > 20) {
        Spacer(Modifier.height(inkDp(6.dp)))
        InkText(text = stringResource(R.string.storage_more_files, names.size - 20), size = 14.sp)
    }
}

@Composable
private fun ConfirmClean(
    count: Int,
    busy: Boolean,
    blocked: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.storage_clean_confirm_title))
    Spacer(Modifier.height(inkDp(8.dp)))
    InkText(text = stringResource(R.string.storage_clean_confirm_body, count), size = 18.sp)
    Spacer(Modifier.height(inkDp(8.dp)))
    if (blocked) {
        InkText(text = stringResource(R.string.storage_blocked), size = 16.sp)
    } else if (busy) {
        InkText(text = stringResource(R.string.storage_working), size = 18.sp)
    } else {
        InkPrimaryButton(
            label = stringResource(R.string.storage_clean_confirm_yes),
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(inkDp(8.dp)))
        InkOutlineButton(
            label = stringResource(R.string.storage_clean_confirm_no),
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
