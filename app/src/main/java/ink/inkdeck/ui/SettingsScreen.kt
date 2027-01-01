package ink.inkdeck.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.AppLocale
import ink.inkdeck.data.SettingsStore

/**
 * 设置页：两页固定展示（音量键/分页条翻页）。
 *
 * 第 1 页：字号 / 语言 / 对比度；第 2 页：整屏刷新 / 备份与导出 / 关于。
 * 分页是为了 26sp 大字号在 6 寸屏上也能完整显示新增入口（此前单页在 26sp 会把底部挤出屏幕）。
 * 所有设置即时生效并持久化；选中档位是实心墨块，不再靠「●/○」这种小符号。
 */
@Composable
fun SettingsScreen(
    settings: SettingsStore,
    onLanguageChange: () -> Unit,
    onFullRefresh: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenKeyTest: () -> Unit,
    onOpenSync: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    var page by remember { mutableIntStateOf(1) }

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

    InkPageScaffold(
        title = stringResource(R.string.settings_title),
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
        Spacer(Modifier.height(inkDp(16.dp)))
        when (page) {
            1 -> DisplaySettings(
                settings = settings,
                onLanguageChange = onLanguageChange,
            )
            2 -> ControlsSettings(
                settings = settings,
                onFullRefresh = onFullRefresh,
                onOpenKeyTest = onOpenKeyTest,
            )
            else -> MoreSettings(
                onOpenBackup = onOpenBackup,
                onOpenAbout = onOpenAbout,
                onOpenStorage = onOpenStorage,
                onOpenSync = onOpenSync,
            )
        }
    }
}

@Composable
private fun DisplaySettings(
    settings: SettingsStore,
    onLanguageChange: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.settings_font_size))
    Spacer(Modifier.height(inkDp(8.dp)))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsStore.FONT_SIZES.forEach { size ->
            InkChoice(
                label = "$size",
                selected = settings.fontSizeSp == size,
                onClick = { settings.setFontSize(size) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    Spacer(Modifier.height(inkDp(20.dp)))
    InkSectionTitle(stringResource(R.string.settings_language))
    Spacer(Modifier.height(inkDp(8.dp)))
    val languageChoices = listOf(
        AppLocale.SYSTEM to R.string.language_system,
        AppLocale.CHINESE to R.string.language_zh,
        AppLocale.TRADITIONAL_CHINESE to R.string.language_zh_hant,
        AppLocale.ENGLISH to R.string.language_en,
    )
    Column(verticalArrangement = Arrangement.spacedBy(inkDp(8.dp))) {
        languageChoices.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(inkDp(8.dp))) {
                row.forEach { (tag, labelRes) ->
                    InkChoice(
                        label = stringResource(labelRes),
                        selected = settings.languageTag == tag,
                        onClick = {
                            if (settings.languageTag != tag) {
                                settings.changeLanguage(tag)
                                onLanguageChange()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(inkDp(20.dp)))
    InkSectionTitle(stringResource(R.string.settings_contrast))
    Spacer(Modifier.height(inkDp(8.dp)))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val contrastLabels = listOf(
            R.string.contrast_standard,
            R.string.contrast_soft,
            R.string.contrast_softer,
        )
        contrastLabels.forEachIndexed { index, labelRes ->
            InkChoice(
                label = stringResource(labelRes),
                selected = settings.contrast == index,
                onClick = { settings.updateContrast(index) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

internal fun keyProfileLabel(profile: String): Int = when (profile) {
    SettingsStore.KEY_PROFILE_PAGE -> R.string.key_profile_page
    SettingsStore.KEY_PROFILE_BOTH -> R.string.key_profile_both
    else -> R.string.key_profile_volume
}

@Composable
private fun ControlsSettings(
    settings: SettingsStore,
    onFullRefresh: () -> Unit,
    onOpenKeyTest: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.settings_refresh))
    Spacer(Modifier.height(inkDp(8.dp)))
    InkOutlineButton(
        label = stringResource(R.string.settings_refresh_now),
        onClick = onFullRefresh,
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(inkDp(12.dp)))
    InkOutlineButton(
        label = stringResource(
            R.string.settings_audio_autoplay_state,
            stringResource(if (settings.audioAutoplay) R.string.audio_on else R.string.audio_off),
        ),
        onClick = { settings.updateAudioAutoplay(!settings.audioAutoplay) },
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(Modifier.height(inkDp(12.dp)))
    InkOutlineButton(
        label = stringResource(
            R.string.settings_key_profile,
            stringResource(keyProfileLabel(settings.keyProfile)),
        ),
        onClick = { settings.cycleKeyProfile() },
        modifier = Modifier.fillMaxWidth(),
        textSize = 16.sp,
    )
    Spacer(Modifier.height(inkDp(8.dp)))
    InkOutlineButton(
        label = stringResource(R.string.settings_key_test),
        onClick = onOpenKeyTest,
        modifier = Modifier.fillMaxWidth(),
        textSize = 16.sp,
    )
}

@Composable
private fun MoreSettings(
    onOpenBackup: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenSync: () -> Unit,
) {
    InkSectionTitle(stringResource(R.string.settings_more))
    Spacer(Modifier.height(inkDp(8.dp)))
    InkOutlineButton(
        label = stringResource(R.string.settings_sync),
        onClick = onOpenSync,
        modifier = Modifier.fillMaxWidth(),
        textSize = 16.sp,
    )
    Spacer(Modifier.height(inkDp(12.dp)))
    InkOutlineButton(
        label = stringResource(R.string.settings_storage),
        onClick = onOpenStorage,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(inkDp(16.dp)))
    Row(horizontalArrangement = Arrangement.spacedBy(inkDp(8.dp))) {
        InkOutlineButton(
            label = stringResource(R.string.settings_backup),
            onClick = onOpenBackup,
            modifier = Modifier.weight(1f),
            textSize = 16.sp,
        )
        InkOutlineButton(
            label = stringResource(R.string.settings_about),
            onClick = onOpenAbout,
            modifier = Modifier.weight(1f),
            textSize = 16.sp,
        )
    }
    Spacer(Modifier.height(inkDp(20.dp)))
    InkText(
        text = stringResource(R.string.settings_persist_note),
        size = 14.sp,
        weight = FontWeight.Normal,
    )
    Spacer(Modifier.height(inkDp(8.dp)))
}
