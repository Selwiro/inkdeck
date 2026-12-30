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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.DeckNode
import ink.inkdeck.data.DeckOptions
import ink.inkdeck.data.DeckOptionsMapper
import ink.inkdeck.data.LeechAction

/**
 * 牌组选项（只读，T038）：从牌组列表长按进入。
 *
 * 用 `GetDeckConfigsForUpdate` 找配置 id 与 FSRS 开关，再 `GetDeckConfig` 读取上限、
 * 步进、间隔与 leech 设置；页面没有任何保存/修改入口。后端失败时仍展示两页占位符，
 * 顶栏右侧提供「重试」。
 */
@Composable
fun DeckOptionsScreen(
    repository: AnkiRepository,
    deck: DeckNode,
    onBack: () -> Unit,
) {
    var page by remember { mutableIntStateOf(1) }
    var options by remember { mutableStateOf<DeckOptions?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(deck.id, reloadKey) {
        options = null
        options = repository.deckOptions(deck.id, deck.fullName)
    }

    DisposableEffect(page, options == null) {
        HardwareKeys.onVolumeDown = {
            if (options != null && page < 2) page = 2
            true
        }
        HardwareKeys.onVolumeUp = {
            if (page > 1) page = 1
            true
        }
        onDispose {
            HardwareKeys.onVolumeDown = null
            HardwareKeys.onVolumeUp = null
        }
    }

    val current = options
    InkPageScaffold(
        title = stringResource(R.string.deck_options_title),
        subtitle = deck.fullName,
        onBack = onBack,
        trailing = if (current?.error != null) {
            {
                InkTouchText(
                    label = stringResource(R.string.retry),
                    onClick = { reloadKey++ },
                    textSize = 16.sp,
                )
            }
        } else {
            null
        },
        bottomBar = {
            Column {
                InkDivider()
                PagerBar(
                    page = page,
                    pageCount = 2,
                    onPrev = { page = 1 },
                    onNext = { page = 2 },
                    modifier = Modifier.padding(horizontal = inkDp(20.dp)),
                )
                Spacer(Modifier.height(inkDp(4.dp)))
            }
        },
    ) {
        Spacer(Modifier.height(inkDp(12.dp)))
        InkText(text = stringResource(R.string.deck_options_readonly), size = 14.sp)
        if (current?.error != null) {
            Spacer(Modifier.height(inkDp(4.dp)))
            InkText(
                text = stringResource(R.string.deck_options_error) + "：" + current.error,
                size = 14.sp,
                maxLines = 2,
            )
        }
        Spacer(Modifier.height(inkDp(8.dp)))
        when {
            current == null -> InkText(
                text = stringResource(R.string.reading_stats),
                size = 18.sp,
            )

            page == 1 -> LimitsPage(current)
            else -> SchedulingPage(current)
        }
    }
}

@Composable
private fun LimitsPage(options: DeckOptions) {
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_scheduler),
        value = options.scheduler?.label ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_new_per_day),
        value = options.newPerDay?.toString() ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_reviews_per_day),
        value = options.reviewsPerDay?.toString() ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_learn_steps),
        value = stepsText(options.learnSteps),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_relearn_steps),
        value = stepsText(options.relearnSteps),
    )
}

@Composable
private fun SchedulingPage(options: DeckOptions) {
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_graduating_good),
        value = options.graduatingGoodDays?.let {
            stringResource(R.string.deck_options_days_value, it)
        } ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_graduating_easy),
        value = options.graduatingEasyDays?.let {
            stringResource(R.string.deck_options_days_value, it)
        } ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_max_interval),
        value = options.maximumIntervalDays?.let {
            stringResource(R.string.deck_options_days_value, it)
        } ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_leech_threshold),
        value = options.leechThreshold?.toString() ?: placeholder(),
    )
    InkKeyValueRow(
        label = stringResource(R.string.deck_options_leech_action),
        value = when (options.leechAction) {
            LeechAction.SUSPEND -> stringResource(R.string.deck_options_leech_suspend)
            LeechAction.TAG_ONLY -> stringResource(R.string.deck_options_leech_tag_only)
            null -> placeholder()
        },
    )
}

@Composable
private fun stepsText(steps: List<Float>?): String {
    val formatted = DeckOptionsMapper.formatSteps(steps) ?: return placeholder()
    return stringResource(R.string.deck_options_steps_value, formatted)
}

@Composable
private fun placeholder(): String = stringResource(R.string.deck_options_missing)
