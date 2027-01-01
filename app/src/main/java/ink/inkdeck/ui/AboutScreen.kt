package ink.inkdeck.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import ink.inkdeck.BuildConfig
import ink.inkdeck.R
import ink.inkdeck.data.ThirdPartyComponent
import ink.inkdeck.data.ThirdPartyNotices

/**
 * 关于页（T037）：版本、AGPL 说明、可复制的源码/发布地址、第三方组件与字体许可。
 *
 * 内容分 4 页固定展示（不滚动），音量键与分页条翻页，18/22/26sp 都不会把长文挤出一屏。
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    var page by remember { mutableIntStateOf(1) }
    var copiedLabel by remember { mutableStateOf<String?>(null) }
    var copyFailed by remember { mutableStateOf(false) }
    val context = LocalContext.current

    fun copy(label: String, text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val ok = manager != null && runCatching {
            manager.setPrimaryClip(ClipData.newPlainText(label, text))
        }.isSuccess
        copiedLabel = if (ok) label else null
        copyFailed = !ok
    }

    DisposableEffect(page) {
        HardwareKeys.onVolumeDown = {
            if (page < PAGE_COUNT) page += 1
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

    InkPageScaffold(
        title = stringResource(R.string.about_title),
        onBack = onBack,
        bottomBar = {
            Column {
                InkDivider()
                PagerBar(
                    page = page,
                    pageCount = PAGE_COUNT,
                    onPrev = { page = (page - 1).coerceAtLeast(1) },
                    onNext = { page = (page + 1).coerceAtMost(PAGE_COUNT) },
                    modifier = Modifier.padding(horizontal = inkDp(20.dp)),
                )
                Spacer(Modifier.height(inkDp(4.dp)))
            }
        },
    ) {
        Spacer(Modifier.height(inkDp(16.dp)))
        when (page) {
            1 -> VersionAndLicense()
            2 -> SourceAndReleases(
                copiedLabel = copiedLabel,
                copyFailed = copyFailed,
                onCopy = ::copy,
            )
            3 -> ComponentList(
                title = stringResource(R.string.about_deps_title),
                components = ThirdPartyNotices.runtime,
                note = stringResource(R.string.about_deps_note),
            )
            else -> ComponentList(
                title = stringResource(R.string.about_reserved_title),
                components = ThirdPartyNotices.reserved,
                note = stringResource(R.string.about_reserved_note),
            )
        }
    }
}

private const val PAGE_COUNT = 4

@Composable
private fun VersionAndLicense() {
    InkSectionTitle(stringResource(R.string.about_version))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(
        text = stringResource(
            R.string.about_version_value,
            BuildConfig.VERSION_NAME,
            BuildConfig.VERSION_CODE,
        ),
        size = 20.sp,
        weight = FontWeight.Bold,
    )
    Spacer(Modifier.height(inkDp(6.dp)))
    InkText(
        text = stringResource(R.string.about_rslib_tag, BuildConfig.ANKI_TAG),
        size = 16.sp,
    )
    Spacer(Modifier.height(inkDp(24.dp)))
    InkSectionTitle(stringResource(R.string.about_license_title))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(text = stringResource(R.string.about_license_body), size = 18.sp)
    Spacer(Modifier.height(inkDp(16.dp)))
    InkSectionTitle(stringResource(R.string.about_sync_title))
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(text = stringResource(R.string.about_sync_body), size = 16.sp)
}

@Composable
private fun SourceAndReleases(
    copiedLabel: String?,
    copyFailed: Boolean,
    onCopy: (label: String, text: String) -> Unit,
) {
    LinkBlock(
        title = stringResource(R.string.about_source_title),
        url = ThirdPartyNotices.SOURCE_URL,
        copied = copiedLabel == ThirdPartyNotices.SOURCE_URL,
        failed = copyFailed && copiedLabel == null,
        onCopy = onCopy,
    )
    Spacer(Modifier.height(inkDp(20.dp)))
    LinkBlock(
        title = stringResource(R.string.about_release_title),
        url = ThirdPartyNotices.RELEASES_URL,
        copied = copiedLabel == ThirdPartyNotices.RELEASES_URL,
        failed = copyFailed && copiedLabel == null,
        onCopy = onCopy,
    )
}

@Composable
private fun LinkBlock(
    title: String,
    url: String,
    copied: Boolean,
    failed: Boolean,
    onCopy: (label: String, text: String) -> Unit,
) {
    InkSectionTitle(title)
    Spacer(Modifier.height(inkDp(4.dp)))
    InkText(text = url, size = 16.sp)
    Spacer(Modifier.height(inkDp(8.dp)))
    InkOutlineButton(
        label = when {
            copied -> stringResource(R.string.about_copied)
            failed -> stringResource(R.string.about_copy_failed)
            else -> stringResource(R.string.about_copy)
        },
        onClick = { onCopy(url, url) },
        modifier = Modifier.fillMaxWidth(),
        textSize = 18.sp,
    )
}

@Composable
private fun ComponentList(
    title: String,
    components: List<ThirdPartyComponent>,
    note: String,
) {
    InkSectionTitle(title)
    Spacer(Modifier.height(inkDp(8.dp)))
    Column(modifier = Modifier.fillMaxWidth()) {
        components.forEach { component ->
            InkText(
                text = component.name.ifBlank { stringResource(R.string.about_font_component) },
                size = 18.sp,
                weight = FontWeight.Medium,
            )
            Spacer(Modifier.height(inkDp(2.dp)))
            InkText(
                text = component.license.ifBlank { stringResource(R.string.about_font_license_tbd) },
                size = 16.sp,
            )
            if (component.url.isNotBlank()) {
                InkText(
                    text = component.url,
                    size = 14.sp,
                )
            }
            Spacer(Modifier.height(inkDp(6.dp)))
            InkDivider()
            Spacer(Modifier.height(inkDp(10.dp)))
        }
    }
    Spacer(Modifier.height(inkDp(6.dp)))
    InkText(text = note, size = 14.sp)
}
