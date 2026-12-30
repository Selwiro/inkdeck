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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import ink.inkdeck.data.AnkiRepository
import ink.inkdeck.data.SearchCardRow
import ink.inkdeck.data.SearchPage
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
        (base / scale).toInt().coerceAtLeast(3)
    }

    var input by rememberSaveable { mutableStateOf("") }
    var page by remember { mutableIntStateOf(1) }
    var request by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<SearchPage?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<SearchCardRow?>(null) }

    fun submit() {
        val query = SearchSupport.normalizeQuery(input)
        if (query.isEmpty()) {
            request = null
            data = null
            loading = false
            error = context.getString(R.string.search_need_query)
            return
        }
        error = null
        page = 1
        request = query to 1
        reloadKey++
    }

    fun goToPage(target: Int) {
        val query = request?.first ?: return
        page = target
        request = query to target
    }

    val chosen = selected
    if (chosen != null) {
        BackHandler { selected = null }
        CardDetailScreen(
            repository = repository,
            cardId = chosen.cardId,
            deckName = chosen.deckName.ifBlank { stringResource(R.string.search_title) },
            audioAutoplay = audioAutoplay,
            onBack = { selected = null },
        )
        return
    }

    LaunchedEffect(request?.first, request?.second, reloadKey) {
        val current = request ?: return@LaunchedEffect
        loading = true
        error = null
        runCatching { repository.searchCards(current.first, current.second, perPage) }
            .onSuccess {
                data = it
                page = it.page
            }
            .onFailure {
                data = null
                error = when {
                    it is RslibException && it.kind == RslibException.Kind.SEARCH_ERROR ->
                        context.getString(R.string.search_invalid, it.message.orEmpty())

                    else -> context.getString(
                        R.string.search_failed,
                        it.message ?: it::class.simpleName.orEmpty(),
                    )
                }
            }
        loading = false
    }

    val pageData = data
    val submittedQuery = request?.first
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
            value = input,
            onValueChange = { input = it },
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
                    if (input.isEmpty()) {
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
        Spacer(Modifier.height(inkDp(4.dp)))
        InkText(text = stringResource(R.string.search_hint), size = 14.sp)
        Spacer(Modifier.height(inkDp(8.dp)))
        Row(modifier = Modifier.fillMaxWidth()) {
            InkOutlineButton(
                label = stringResource(R.string.search_preset_suspended),
                onClick = {
                    input = SearchSupport.PRESET_SUSPENDED
                    submit()
                },
                modifier = Modifier.weight(1f),
                textSize = 16.sp,
            )
            Spacer(Modifier.width(8.dp))
            InkOutlineButton(
                label = stringResource(R.string.search_preset_leech),
                onClick = {
                    input = SearchSupport.PRESET_LEECH
                    submit()
                },
                modifier = Modifier.weight(1f),
                textSize = 16.sp,
            )
        }
        Spacer(Modifier.height(inkDp(8.dp)))
        InkPrimaryButton(
            label = stringResource(R.string.search_entry),
            onClick = { submit() },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(inkDp(8.dp)))

        when {
            error != null -> {
                Spacer(Modifier.height(inkDp(8.dp)))
                InkText(
                    text = error.orEmpty(),
                    size = 18.sp,
                    weight = FontWeight.Medium,
                )
            }

            loading && pageData == null -> {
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
                    SearchResultRow(row = row, onClick = { selected = row })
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
