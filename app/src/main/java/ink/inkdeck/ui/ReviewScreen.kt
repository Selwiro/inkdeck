package ink.inkdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.DeckNode
import ink.inkdeck.data.Rating
import ink.inkdeck.data.ReviewEngine
import ink.inkdeck.data.ReviewUiState
import ink.inkdeck.ui.html.HtmlContent

/**
 * 学习模式：只显示卡片本身，问题面/答案面靠内容区分，不写「问题 / 答案」标题，
 * 也不显示内部卡片编号。
 *
 * 调度完全交给 rslib；写库、undo 栈与小结由进程级 [ReviewEngine] 持有，
 * 页面只渲染状态，离开/旋转不会取消已发起的提交。
 */
@Composable
fun ReviewScreen(
    engine: ReviewEngine,
    repository: AnkiRepository,
    deck: DeckNode,
    audioAutoplay: Boolean,
    onExit: () -> Unit,
    onBrowseCards: () -> Unit,
    onOpenSuspended: () -> Unit,
) {
    val context = LocalContext.current
    val current = engine.state
    val summary = engine.summary
    val canUndo = engine.canUndo
    var brokenNotice by remember { mutableStateOf(false) }
    var atLastPage by remember { mutableStateOf(true) }

    LaunchedEffect(deck.id) {
        engine.start(deck)
    }
    LaunchedEffect((current as? ReviewUiState.Showing)?.card?.cardId) {
        brokenNotice = false
    }
    LaunchedEffect(
        (current as? ReviewUiState.Showing)?.card?.cardId,
        (current as? ReviewUiState.Showing)?.answerShown,
    ) {
        atLastPage = true
    }

    DisposableEffect(Unit) {
        HardwareKeys.onVolumeDown = {
            val state = engine.state
            when {
                state is ReviewUiState.Showing && state.submitting -> Unit
                // 空卡不能靠硬件键静默永久暂停：给提示，由用户明确点按底部按钮。
                state is ReviewUiState.Showing && state.card.broken -> brokenNotice = true
                // 长卡分页时与页面按钮一致：读到末页之前不能翻面/评分。
                state is ReviewUiState.Showing && !atLastPage -> Unit
                state is ReviewUiState.Showing && !state.answerShown -> engine.showAnswer()
                state is ReviewUiState.Showing -> engine.rate(Rating.GOOD)
            }
            true
        }
        HardwareKeys.onVolumeUp = {
            val state = engine.state
            if (state is ReviewUiState.Showing &&
                !state.card.broken &&
                state.answerShown &&
                atLastPage &&
                !state.submitting
            ) {
                engine.rate(Rating.AGAIN)
            }
            true
        }
        onDispose {
            HardwareKeys.onVolumeDown = null
            HardwareKeys.onVolumeUp = null
        }
    }

    val audioCard = (current as? ReviewUiState.Showing)?.takeIf { !it.card.broken }
    LaunchedEffect(audioCard?.card?.cardId, audioCard?.answerShown, audioAutoplay) {
        // 进卡/切到答案面时自动播放本侧音频一次；换卡、换面前先停掉上一段。
        SoundPlayer.stop()
        if (audioAutoplay && audioCard != null) {
            val names = if (audioCard.answerShown) {
                audioCard.card.answerSounds
            } else {
                audioCard.card.questionSounds
            }
            if (names.isNotEmpty()) playSounds(context, repository, names)
        }
    }
    DisposableEffect(Unit) {
        onDispose { SoundPlayer.stop() }
    }

    val counts = (current as? ReviewUiState.Showing)?.counts
    val subtitle = if (counts != null) {
        stringResource(
            R.string.review_remaining,
            counts.newCount,
            counts.learningCount,
            counts.reviewCount,
        )
    } else {
        stringResource(R.string.review_learning)
    }

    InkPageScaffold(
        title = deck.leafName,
        subtitle = subtitle,
        onBack = onExit,
        trailing = {
            InkTouchText(
                label = stringResource(R.string.card_list),
                onClick = onBrowseCards,
                textSize = 16.sp,
            )
        },
        bottomBar = {
            val showing = current as? ReviewUiState.Showing
            val finishedWithSummary =
                current is ReviewUiState.Finished && current.summary.total > 0
            val hasAction = showing != null || finishedWithSummary ||
                current is ReviewUiState.Failed
            // 本轮最后一张评完后会进入 Finished：此时仍要保留撤销入口，
            // 否则刚评完的最后一次操作无法撤回（验收「连续撤销直到无历史」）。
            val showAux = (showing != null && (showing.answerShown || canUndo)) ||
                (finishedWithSummary && canUndo)
            val busy = showing?.submitting == true
            Column {
                if (showing != null && showing.answerShown && !showing.card.broken) {
                    InkDivider()
                    InkTouchText(
                        label = stringResource(
                            if (showing.card.flags == 1) R.string.review_unflag else R.string.review_flag,
                        ),
                        onClick = engine::toggleFlag,
                        modifier = Modifier.fillMaxWidth(),
                        textSize = 16.sp,
                        enabled = !busy,
                    )
                }
                // 操作区（撤销 / 搁置）：不占四档评分主位，放在评分条上方。
                if (showAux) {
                    InkDivider()
                    ReviewAuxRow(
                        answerShown = showing?.answerShown == true,
                        canBury = showing != null && !showing.card.broken,
                        canUndo = canUndo,
                        busy = busy,
                        onUndo = engine::undo,
                        onBury = { engine.bury(siblings = false) },
                        onBurySiblings = { engine.bury(siblings = true) },
                    )
                }
                // 只有业务操作存在时才画这一条顶部分隔线；评分条本身不再画外框。
                if (hasAction) InkDivider()
                when (current) {
                    is ReviewUiState.Showing -> {
                        when {
                            current.card.broken -> InkBarAction(
                                label = stringResource(R.string.review_skip_broken),
                                onClick = engine::skipBroken,
                                enabled = !current.submitting,
                            )
                            !current.answerShown -> InkBarAction(
                                label = stringResource(R.string.review_show_answer),
                                onClick = engine::showAnswer,
                                enabled = !current.submitting && atLastPage,
                            )
                            else -> RatingButtons(
                                labels = current.card.ratingLabels,
                                enabled = !current.submitting && atLastPage,
                                onRate = engine::rate,
                            )
                        }
                    }

                    is ReviewUiState.Finished -> {
                        if (current.summary.total > 0) {
                            // 不再用「再来一轮」清空小结：此刻队列通常是空的，
                            // 旧实现会把刚看完的统计一并清掉。保留小结，让用户自己返回。
                            InkBarAction(
                                label = stringResource(R.string.review_back_to_decks),
                                onClick = onExit,
                            )
                        }
                    }

                    is ReviewUiState.Failed -> InkBarAction(
                        label = stringResource(R.string.retry),
                        onClick = engine::retry,
                    )

                    ReviewUiState.Loading -> Unit
                }
            }
        },
    ) {
        Spacer(Modifier.height(inkDp(24.dp)))
        when (current) {
            ReviewUiState.Loading -> InkText(text = stringResource(R.string.review_loading), size = 18.sp)

            is ReviewUiState.Showing -> {
                if (current.card.broken) {
                    InkText(
                        text = stringResource(R.string.review_broken_title),
                        size = 18.sp,
                        weight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    InkText(
                        text = stringResource(R.string.review_broken_hint),
                        size = 14.sp,
                    )
                    if (brokenNotice) {
                        Spacer(Modifier.height(inkDp(8.dp)))
                        InkText(
                            text = stringResource(R.string.review_broken_hw_hint),
                            size = 14.sp,
                        )
                    }
                    Spacer(Modifier.height(inkDp(12.dp)))
                    InkOutlineButton(
                        label = stringResource(R.string.suspended_entry),
                        onClick = onOpenSuspended,
                        modifier = Modifier.fillMaxWidth(),
                        textSize = 16.sp,
                    )
                } else {
                    val showingAnswer = current.answerShown
                    HtmlContent(
                        html = if (showingAnswer) {
                            current.card.answerHtml
                        } else {
                            current.card.questionHtml
                        },
                        css = current.card.css,
                        repository = repository,
                        bodySizeSp = LocalInkBodySize.current.value,
                        latexSources = current.card.latexSources,
                        onLastPage = { atLastPage = it },
                    )
                }
            }

            is ReviewUiState.Finished -> {
                val empty = current.summary.total == 0
                InkText(
                    text = stringResource(
                        if (empty) R.string.review_none_today else R.string.review_finished,
                    ),
                    size = if (empty) 18.sp else 22.sp,
                    weight = if (empty) FontWeight.Normal else FontWeight.Bold,
                )
                if (!empty) {
                    Spacer(Modifier.height(inkDp(12.dp)))
                    InkText(
                        text = stringResource(
                            R.string.review_summary,
                            current.summary.total,
                            current.summary.again,
                            current.summary.hard,
                            current.summary.good,
                            current.summary.easy,
                        ),
                        size = 18.sp,
                    )
                }
            }

            is ReviewUiState.Failed -> InkText(
                text = if (current.committed) {
                    stringResource(R.string.review_committed_next_failed, current.message)
                } else {
                    stringResource(R.string.review_failed, current.message)
                },
                size = 18.sp,
            )
        }
    }
}

/** 撤销/搁置辅助操作条：48dp 高、等宽分布；无历史时撤销入口置灰且不可点。 */
@Composable
private fun ReviewAuxRow(
    answerShown: Boolean,
    canBury: Boolean,
    canUndo: Boolean,
    busy: Boolean,
    onUndo: () -> Unit,
    onBury: () -> Unit,
    onBurySiblings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(inkDp(48.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InkTouchText(
            label = stringResource(R.string.review_undo),
            onClick = onUndo,
            modifier = Modifier.weight(1f),
            textSize = 16.sp,
            enabled = canUndo && !busy,
            horizontalPadding = 4.dp,
        )
        if (answerShown && canBury) {
            InkTouchText(
                label = stringResource(R.string.review_bury),
                onClick = onBury,
                modifier = Modifier.weight(1f),
                textSize = 16.sp,
                enabled = !busy,
                horizontalPadding = 4.dp,
            )
            InkTouchText(
                label = stringResource(R.string.review_bury_siblings),
                onClick = onBurySiblings,
                modifier = Modifier.weight(1f),
                textSize = 16.sp,
                enabled = !busy,
                horizontalPadding = 4.dp,
            )
        }
    }
}

@Composable
private fun RatingButtons(
    labels: List<String>,
    enabled: Boolean,
    onRate: (Rating) -> Unit,
) {
    val ink = LocalInkColors.current.ink
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(inkDp(64.dp)),
    ) {
        Rating.entries.forEachIndexed { index, rating ->
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .width(maxOf(1f, LocalInkScale.current).dp)
                        .fillMaxHeight()
                        .background(ink),
                )
            }
            // 后端文案形如「<10 分」，按钮里去掉空格避免在小按钮里折行
            val interval = labels.getOrNull(rating.ordinal).orEmpty().replace(" ", "")
            RatingSegment(
                label = stringResource(rating.labelRes),
                interval = interval,
                enabled = enabled,
                onClick = { onRate(rating) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun RatingSegment(
    label: String,
    interval: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val clickModifier = if (enabled) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
    } else {
        Modifier
    }
    val color = if (enabled) null else DISABLED_INK
    Column(
        modifier = modifier.then(clickModifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        InkText(text = label, size = 17.sp, weight = FontWeight.Medium, maxLines = 1, color = color)
        if (interval.isNotBlank()) {
            Spacer(Modifier.height(inkDp(2.dp)))
            InkText(text = interval, size = 14.sp, maxLines = 1, color = color)
        }
    }
}
