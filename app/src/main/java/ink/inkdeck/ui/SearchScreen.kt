package ink.inkdeck.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.MainViewModel
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.SearchCardRow
import ink.inkdeck.data.SearchSupport
import ink.inkdeck.rslib.RslibException

/**
 * 检索页（T043）：关键字与 rslib 搜索语法（deck: / tag: / is:suspended 等）。
 *
 * 数据层按页向 `SearchService.SearchCards` 取数并只映射当前页；界面不保留全量结果。
 * 点结果在页面内打开整卡浏览（T039 公式降级同样生效）；暂停查询提供进入 T035
 * 恢复流程的入口；合法但无结果显示空状态，非法语法明确报错。
 */
@Composable
fun SearchScreen(
    viewModel: MainViewModel,
    repository: AnkiRepository,
    audioAutoplay: Boolean,
    onOpenSuspended: () -> Unit,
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
            chromeDp = 430f, // 顶栏 + 搜索输入/预设/按钮 + 分页条
            cap = (base / scale).toInt().coerceAtLeast(3),
        )
    }

    fun submit() {
        val query = SearchSupport.normalizeQuery(viewModel.searchInput)
        if (query.isEmpty()) {
            viewModel.searchRequestQuery = null
            viewModel.searchData = null
            viewModel.searchLoading = false
            viewModel.searchError = context.getString(R.string.search_need_query)
            return
        }
        viewModel.searchError = null
        viewModel.searchPage = 1
        viewModel.searchRequestQuery = query
        viewModel.searchReloadKey++
    }

    fun goToPage(target: Int) {
        if (viewModel.searchRequestQuery == null) return
        viewModel.searchPage = target
    }

    val chosen = viewModel.searchSelected
    if (chosen != null) {
        BackHandler { viewModel.searchSelected = null }
        CardDetailScreen(
            repository = repository,
            cardId = chosen.cardId,
            deckName = chosen.deckName.ifBlank { stringResource(R.string.search_title) },
            audioAutoplay = audioAutoplay,
            onBack = { viewModel.searchSelected = null },
        )
        return
    }

    LaunchedEffect(viewModel.searchRequestQuery, viewModel.searchPage, viewModel.searchReloadKey, perPage) {
        val query = viewModel.searchRequestQuery ?: return@LaunchedEffect
        viewModel.searchLoading = true
        viewModel.searchError = null
        runCatching { repository.searchCards(query, viewModel.searchPage, perPage) }
            .onSuccess {
                viewModel.searchData = it
                viewModel.searchPage = it.page
            }
            .onFailure {
                viewModel.searchData = null
                viewModel.searchError = when {
                    it is RslibException && it.kind == RslibException.Kind.SEARCH_ERROR ->
                        context.getString(R.string.search_invalid, it.message.orEmpty())

                    else -> context.getString(
                        R.string.search_failed,
                        it.message ?: it::class.simpleName.orEmpty(),
                    )
                }
            }
        viewModel.searchLoading = false
    }

    val pageData = viewModel.searchData
    val submittedQuery = viewModel.searchRequestQuery
    val showRestoreShortcut = submittedQuery?.let(SearchSupport::isSuspendedQuery) == true

    DisposableEffect(pageData?.page, pageData?.pageCount) {
        HardwareKeys.onVolumeDown = {
            if (pageData != null && pageData.page < pageData.pageCount) {
                goToPage(pageData.page + 1)
            }
            true
        }
        HardwareKeys.onVolumeUp = {
            if (pageData != null && pageData.page > 1) {
                goToPage(pageData.page - 1)
            }
            true
        }
        onDispose {
            HardwareKeys.onVolumeDown = null
            HardwareKeys.onVolumeUp = null
        }
    }

    InkPageScaffold(
        title = stringResource(R.string.search_title),
        subtitle = pageData?.let { stringResource(R.string.search_total, it.total) },
        onBack = onBack,
        bottomBar = {
            if (showRestoreShortcut) {
                Column {
                    InkDivider()
                    Spacer(Modifier.height(inkDp(8.dp)))
                    InkOutlineButton(
                        label = stringResource(R.string.suspended_entry),
                        onClick = onOpenSuspended,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = inkDp(20.dp)),
                        textSize = 16.sp,
                    )
                    Spacer(Modifier.height(inkDp(8.dp)))
                }
            }
        },
    ) {
        Spacer(Modifier.height(inkDp(12.dp)))
        val ink = LocalInkColors.current.ink
        BasicTextField(
            value = viewModel.searchInput,
            onValueChange = { viewModel.searchInput = it },
            singleLine = true,
            textStyle = TextStyle(
                color = ink,
                fontSize = LocalInkBodySize.current,
            ),
            cursorBrush = SolidColor(ink),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = inkDp(48.dp))
                .border(width = maxOf(1f, scale).dp, color = ink)
                .padding(horizontal = inkDp(12.dp), vertical = inkDp(10.dp)),
            decorationBox = { innerTextField ->
                Box {
                    if (viewModel.searchInput.isEmpty()) {
                        InkText(
                            text = stringResource(R.string.search_placeholder),
                            size = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (screenHeight >= 600) {
            Spacer(Modifier.height(inkDp(4.dp)))
            InkText(text = stringResource(R.string.search_hint), size = 14.sp)
            Spacer(Modifier.height(inkDp(8.dp)))
            Row(modifier = Modifier.fillMaxWidth()) {
                InkOutlineButton(
                    label = stringResource(R.string.search_preset_suspended),
                    onClick = {
                        viewModel.searchInput = SearchSupport.PRESET_SUSPENDED
                        submit()
                    },
                    modifier = Modifier.weight(1f),
                    textSize = 16.sp,
                )
                Spacer(Modifier.width(8.dp))
                InkOutlineButton(
                    label = stringResource(R.string.search_preset_leech),
                    onClick = {
                        viewModel.searchInput = SearchSupport.PRESET_LEECH
                        submit()
                    },
                    modifier = Modifier.weight(1f),
                    textSize = 16.sp,
                )
            }
            Spacer(Modifier.height(inkDp(8.dp)))
            InkOutlineButton(
                label = stringResource(R.string.search_preset_flagged),
                onClick = {
                    viewModel.searchInput = SearchSupport.PRESET_FLAGGED
                    submit()
                },
                modifier = Modifier.fillMaxWidth(),
                textSize = 16.sp,
            )
            Spacer(Modifier.height(inkDp(8.dp)))
        } else {
            Spacer(Modifier.height(inkDp(4.dp)))
        }
        Spacer(Modifier.height(inkDp(8.dp)))
        InkPrimaryButton(
            label = stringResource(R.string.search_entry),
            onClick = { submit() },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(inkDp(8.dp)))

        when {
            viewModel.searchError != null -> {
                Spacer(Modifier.height(inkDp(8.dp)))
                InkText(
                    text = viewModel.searchError.orEmpty(),
                    size = 18.sp,
                    weight = FontWeight.Medium,
                )
            }

            viewModel.searchLoading && pageData == null -> {
                Spacer(Modifier.height(inkDp(8.dp)))
                InkText(text = stringResource(R.string.search_loading), size = 18.sp)
            }

            pageData == null -> Unit

            pageData.rows.isEmpty() -> {
                Spacer(Modifier.height(inkDp(16.dp)))
                InkText(
                    text = stringResource(R.string.search_empty_title),
                    size = 22.sp,
                    weight = FontWeight.Bold,
                )
                Spacer(Modifier.height(inkDp(8.dp)))
                InkText(text = stringResource(R.string.search_empty_hint), size = 16.sp)
            }

            else -> {
                pageData.rows.forEach { row ->
                    SearchResultRow(row = row, onClick = { viewModel.searchSelected = row })
                }
                Spacer(Modifier.weight(1f))
                PagerBar(
                    page = pageData.page,
                    pageCount = pageData.pageCount,
                    onPrev = { goToPage(pageData.page - 1) },
                    onNext = { goToPage(pageData.page + 1) },
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(row: SearchCardRow, onClick: () -> Unit) {
    InkListRow(onClick = onClick) {
        Column(modifier = Modifier.weight(1f)) {
            val deckLabel = if (row.suspended) {
                row.deckName + " · " + stringResource(R.string.search_suspended_tag)
            } else {
                row.deckName
            }
            InkText(
                text = deckLabel,
                size = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(inkDp(2.dp)))
            InkText(
                text = row.preview,
                size = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
