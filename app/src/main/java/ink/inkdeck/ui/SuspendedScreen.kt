package ink.inkdeck.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import ink.inkdeck.R
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.SuspendedCard
import ink.inkdeck.data.SuspendedPage
import kotlinx.coroutines.launch

/**
 * 暂停卡片浏览与恢复（T035）。
 *
 * 数据来自 `SearchCards("is:suspended")`，一页固定条数、整页重绘；逐张/批量勾选后
 * 先在页内确认，再调 `RestoreBuriedAndSuspendedCards`。恢复成功重新取当前页。
 */
@Composable
fun SuspendedScreen(
    repository: AnkiRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scale = LocalInkScale.current
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val perPage = remember(scale, screenHeight) {
        val base = when {
            screenHeight >= 1000 -> 6
            screenHeight >= 800 -> 5
            else -> 4
        }
        measuredListCapacity(
            windowHeightDp = screenHeight,
            scale = scale,
            chromeDp = 224f, // 顶栏 + 底部恢复按钮 + 分页条
            cap = (base / scale).toInt().coerceAtLeast(3),
        )
    }

    var page by remember { mutableIntStateOf(1) }
    var data by remember { mutableStateOf<SuspendedPage?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var confirming by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(page, reloadKey) {
        loading = true
        error = null
        runCatching { repository.suspendedCards(page, perPage) }
            .onSuccess {
                data = it
                if (it.page != page) page = it.page
            }
            .onFailure {
                data = null
                error = it.message ?: it::class.simpleName.orEmpty()
            }
        loading = false
    }

    fun restoreSelected() {
        val ids = selected.toList()
        if (ids.isEmpty() || restoring) return
        restoring = true
        restoreError = null
        message = null
        scope.launch {
            runCatching { repository.restoreSuspendedCards(ids) }
                .onSuccess {
                    selected = emptySet()
                    // 成功后退出确认页：否则空选区仍停在“恢复 0 张”的确认界面。
                    confirming = false
                    message = context.getString(R.string.suspended_restored, ids.size)
                    reloadKey++
                }
                .onFailure { restoreError = it.message ?: it::class.simpleName.orEmpty() }
            restoring = false
        }
    }

    val current = data
    DisposableEffect(page, current?.pageCount, confirming, data == null) {
        HardwareKeys.onVolumeDown = {
            if (!confirming && data != null && page < (data?.pageCount ?: 0)) {
                page += 1
            }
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

    val subtitle = if (current != null && current.total > 0) {
        stringResource(R.string.suspended_selected, selected.size, current.total)
    } else {
        null
    }

    InkPageScaffold(
        title = stringResource(R.string.suspended_title),
        subtitle = subtitle,
        onBack = onBack,
        bottomBar = {
            val showBottom = !confirming && current != null && current.cards.isNotEmpty()
            if (showBottom) {
                Column {
                    InkDivider()
                    Spacer(Modifier.height(inkDp(8.dp)))
                    InkOutlineButton(
                        label = if (selected.isEmpty()) {
                            stringResource(R.string.suspended_restore_none)
                        } else {
                            stringResource(R.string.suspended_restore, selected.size)
                        },
                        onClick = { confirming = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = inkDp(20.dp)),
                        enabled = selected.isNotEmpty() && !restoring,
                    )
                    Spacer(Modifier.height(inkDp(10.dp)))
                }
            }
        },
    ) {
        when {
            confirming -> ConfirmRestore(
                count = selected.size,
                restoring = restoring,
                error = restoreError,
                onConfirm = ::restoreSelected,
                onCancel = {
                    confirming = false
                    restoreError = null
                },
            )

            loading && current == null -> {
                Spacer(Modifier.height(inkDp(20.dp)))
                InkText(text = stringResource(R.string.suspended_loading), size = 18.sp)
            }

            error != null -> {
                Spacer(Modifier.height(inkDp(20.dp)))
                InkText(
                    text = stringResource(R.string.suspended_read_failed),
                    size = 20.sp,
                    weight = FontWeight.Medium,
                )
                Spacer(Modifier.height(inkDp(8.dp)))
                InkText(text = error.orEmpty(), size = 14.sp)
                Spacer(Modifier.height(inkDp(16.dp)))
                InkOutlineButton(
                    label = stringResource(R.string.retry),
                    onClick = { reloadKey++ },
                )
            }

            current == null -> {
                Spacer(Modifier.height(inkDp(20.dp)))
                InkText(text = stringResource(R.string.suspended_loading), size = 18.sp)
            }

            current.cards.isEmpty() -> {
                Spacer(Modifier.height(inkDp(24.dp)))
                if (message != null) {
                    InkText(text = message.orEmpty(), size = 14.sp)
                    Spacer(Modifier.height(inkDp(8.dp)))
                }
                InkText(
                    text = stringResource(R.string.suspended_empty_title),
                    size = 22.sp,
                    weight = FontWeight.Bold,
                )
                Spacer(Modifier.height(inkDp(8.dp)))
                InkText(text = stringResource(R.string.suspended_empty_hint), size = 16.sp)
            }

            else -> {
                Spacer(Modifier.height(inkDp(4.dp)))
                if (message != null) {
                    InkText(text = message.orEmpty(), size = 14.sp)
                    Spacer(Modifier.height(inkDp(4.dp)))
                }
                current.cards.forEach { card ->
                    SuspendedRow(
                        card = card,
                        selected = card.cardId in selected,
                        onClick = {
                            selected = if (card.cardId in selected) {
                                selected - card.cardId
                            } else {
                                selected + card.cardId
                            }
                        },
                    )
                }
                Spacer(Modifier.weight(1f))
                PagerBar(
                    page = current.page,
                    pageCount = current.pageCount,
                    onPrev = { page = (current.page - 1).coerceAtLeast(1) },
                    onNext = { page = current.page + 1 },
                )
            }
        }
    }
}

@Composable
private fun SuspendedRow(
    card: SuspendedCard,
    selected: Boolean,
    onClick: () -> Unit,
) {
    InkListRow(onClick = onClick) {
        Box(
            modifier = Modifier.width(inkDp(32.dp)),
            contentAlignment = Alignment.Center,
        ) {
            InkText(text = if (selected) "■" else "□", size = 22.sp)
        }
        Spacer(Modifier.width(inkDp(4.dp)))
        Column(modifier = Modifier.weight(1f)) {
            InkText(
                text = card.deckName,
                size = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(inkDp(2.dp)))
            InkText(
                text = card.preview,
                size = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ConfirmRestore(
    count: Int,
    restoring: Boolean,
    error: String?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(Modifier.height(inkDp(24.dp)))
        InkText(
            text = stringResource(R.string.suspended_confirm_title, count),
            size = 20.sp,
            weight = FontWeight.Bold,
        )
        Spacer(Modifier.height(inkDp(10.dp)))
        InkText(text = stringResource(R.string.suspended_confirm_hint), size = 18.sp)
        Spacer(Modifier.height(inkDp(24.dp)))
        if (restoring) {
            InkText(text = stringResource(R.string.suspended_loading), size = 18.sp)
        } else {
            InkPrimaryButton(
                label = stringResource(R.string.suspended_confirm_yes),
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(inkDp(10.dp)))
            InkOutlineButton(
                label = stringResource(R.string.suspended_confirm_no),
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (error != null) {
            Spacer(Modifier.height(inkDp(12.dp)))
            InkText(
                text = stringResource(R.string.suspended_restore_failed, error),
                size = 14.sp,
            )
        }
    }
}
