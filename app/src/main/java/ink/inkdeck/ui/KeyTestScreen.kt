package ink.inkdeck.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.inkdeck.R
import ink.inkdeck.data.SettingsStore

/** 按键测试页：直接显示最近按下的物理键，不执行翻页/评分动作。 */
@Composable
fun KeyTestScreen(
    settings: SettingsStore,
    onBack: () -> Unit,
) {
    var lastKey by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        HardwareKeys.onRawKey = { code ->
            lastKey = KeyEvent.keyCodeToString(code)
            true
        }
        onDispose { HardwareKeys.onRawKey = null }
    }

    InkPageScaffold(
        title = stringResource(R.string.key_test_title),
        onBack = onBack,
    ) {
        Spacer(Modifier.height(inkDp(16.dp)))
        InkSectionTitle(stringResource(R.string.key_test_profile))
        Spacer(Modifier.height(inkDp(4.dp)))
        InkText(
            text = stringResource(keyProfileLabel(settings.keyProfile)),
            size = 20.sp,
        )
        Spacer(Modifier.height(inkDp(12.dp)))
        InkOutlineButton(
            label = stringResource(R.string.key_test_change_profile),
            onClick = { settings.cycleKeyProfile() },
            modifier = Modifier.fillMaxWidth(),
            textSize = 16.sp,
        )
        Spacer(Modifier.height(inkDp(20.dp)))
        InkSectionTitle(stringResource(R.string.key_test_hint))
        Spacer(Modifier.height(inkDp(4.dp)))
        InkText(
            text = stringResource(R.string.key_test_hint_body),
            size = 14.sp,
        )
        Spacer(Modifier.height(inkDp(16.dp)))
        InkText(
            text = lastKey?.let { stringResource(R.string.key_test_last, it) }
                ?: stringResource(R.string.key_test_none),
            size = 18.sp,
        )
    }
}
